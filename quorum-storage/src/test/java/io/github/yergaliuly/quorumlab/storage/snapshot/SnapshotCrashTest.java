package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.storage.wal.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class SnapshotCrashTest {
    @TempDir Path temporary;
    final UUID client=new UUID(0,1);
    final KvCommand cas=KvCommand.cas(client,2,"key",1,Bytes.copyOf(new byte[]{8}));
    final LogPosition boundary=new LogPosition(3,2);
    Path initialized()throws Exception {
        var root=Files.createDirectory(temporary.resolve("node"));
        try(var store=SnapshotStore.open(root)) {
            store.wal().persist(List.of(new WalRecord.SetHardState(3,Optional.of(new NodeId("a"))),
                    command(1,KvCommand.put(client,1,"key",Bytes.copyOf(new byte[]{7}))),command(2,cas),command(3,KvCommand.delete(new UUID(0,2),1,"key")),
                    new WalRecord.AppendEntry(4,3,WalRecord.EntryType.NO_OP,new byte[0]),new WalRecord.SetCommitIndex(3)));
        }
        return root;
    }
    WalRecord.AppendEntry command(long index,KvCommand command){return new WalRecord.AppendEntry(index,2,WalRecord.EntryType.COMMAND,CommandCodec.encode(command));}
    KvImage applied(SnapshotStore store) {
        var kv=new KvStateMachine(10,store.image());for(var entry:store.state().log())if(entry.index()<=store.state().hardState().commitIndex())kv.apply(entry);return kv.image();
    }
    void verifyImage(SnapshotStore store) {
        assertEquals(3,store.state().hardState().currentTerm());assertEquals(3,store.state().hardState().commitIndex());
        assertEquals(Optional.of(new NodeId("a")),store.state().hardState().votedFor());assertEquals(4,store.state().lastLogIndex());
        var kv=new KvStateMachine(10,applied(store));assertTrue(kv.image().cells().get("key").deleted());
        assertEquals(3,kv.image().cells().get("key").revision());
        assertEquals(KvResult.of(KvResult.Code.OK,2),kv.apply(new LogEntry(4,3,LogEntry.Type.COMMAND,CommandCodec.encode(cas))).orElseThrow());
        assertTrue(kv.image().cells().get("key").deleted(),"Retry returns cached CAS result without reviving the deleted key");
    }
    @ParameterizedTest @EnumSource(SnapshotStore.Phase.class)
    void processHaltDuringLocalCheckpointRecoversOldOrNewPair(SnapshotStore.Phase phase)throws Exception {
        var root=initialized();assertEquals(73,child(root,phase.name(),"save"));
        try(var store=SnapshotStore.open(root)) {
            boolean published=phase.ordinal()>=SnapshotStore.Phase.MANIFEST_RENAMED.ordinal();
            assertEquals(published?3:0,store.state().base().index());verifyImage(store);
            if(!published)store.save(boundary,applied(store));
        }
        try(var store=SnapshotStore.open(root)){assertEquals(3,store.state().base().index());verifyImage(store);}
    }
    @ParameterizedTest @EnumSource(value=SnapshotStore.Phase.class,names={"SNAPSHOT_WRITTEN","SNAPSHOT_FORCED"},mode=EnumSource.Mode.EXCLUDE)
    void processHaltDuringInstallCannotExposeHalfInstalledImage(SnapshotStore.Phase phase)throws Exception {
        var source=initialized();byte[] bytes;
        try(var store=SnapshotStore.open(source)){var metadata=store.save(boundary,applied(store));bytes=store.readChunk(metadata,0);}
        Files.write(temporary.resolve("transfer.bin"),bytes);
        var root=Files.createDirectory(temporary.resolve("target"));
        try(var store=SnapshotStore.open(root)){store.wal().persist(List.of(new WalRecord.SetHardState(3,Optional.of(new NodeId("a")))));}
        assertEquals(73,child(root,phase.name(),"install"));
        try(var store=SnapshotStore.open(root)) {
            boolean published=phase.ordinal()>=SnapshotStore.Phase.MANIFEST_RENAMED.ordinal();
            assertEquals(published?3:0,store.state().base().index());
            if(published)verifyImage(store);else {
                assertEquals(KvImage.empty(),store.image());assertEquals(0,store.state().hardState().commitIndex());
                var metadata=SnapshotFormat.read(new ByteArrayInputStream(bytes)).metadata();
                assertEquals(new SnapshotStore.StageResult(false,0,false),store.stage(metadata,1,Arrays.copyOfRange(bytes,1,bytes.length)));
            }
        }
    }
    @ParameterizedTest @EnumSource(SnapshotStore.Phase.class)
    void ioFailureMakesOutcomeUnknownUntilReopen(SnapshotStore.Phase phase)throws Exception {
        var root=initialized();
        try(var store=SnapshotStore.open(root,hit->{if(hit==phase)throw new IOException("Injected storage failure");})) {
            var image=applied(store);assertThrows(IOException.class,()->store.save(boundary,image));
            assertThrows(IllegalStateException.class,store::state);assertThrows(IllegalStateException.class,store::wal);
        }
        try(var store=SnapshotStore.open(root)){verifyImage(store);}
    }
    @Test void failedSameJvmOpenerCannotReleaseCrossProcessLockAcrossRotation()throws Exception {
        var root=initialized();
        try(var store=SnapshotStore.open(root)) {
            assertThrows(IOException.class,()->SnapshotStore.open(root));assertEquals(74,child(root,"probeLock","save"));
            store.save(boundary,applied(store));assertThrows(IOException.class,()->SnapshotStore.open(root));assertEquals(74,child(root,"probeLock","save"));
        }
        assertEquals(75,child(root,"probeLock","save"));
    }
    int child(Path root,String phase,String operation)throws Exception {
        var classpath=new LinkedHashSet<String>();
        for(var type:List.of(SnapshotCrashProcess.class,SnapshotStore.class,RaftState.class,KvImage.class))classpath.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        var output=temporary.resolve("child-"+UUID.randomUUID()+".log");
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",String.join(System.getProperty("path.separator"),classpath),SnapshotCrashProcess.class.getName(),root.toString(),phase,operation)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        boolean exited=process.waitFor(15,TimeUnit.SECONDS);if(!exited)process.destroyForcibly();assertTrue(exited,"Child timeout");
        int code=process.exitValue();assertTrue(Set.of(73,74,75).contains(code),()->"Child failed: "+read(output));return code;
    }
    String read(Path path){try{return Files.readString(path);}catch(IOException failure){return failure.toString();}}
}
