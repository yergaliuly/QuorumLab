package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.storage.wal.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class SnapshotStoreTest {
    @TempDir Path directory;
    final NodeId voter=new NodeId("a");
    final KvCommand put=KvCommand.put(new UUID(0,1),1,"k",Bytes.copyOf(new byte[]{7}));
    final LogPosition boundary=new LogPosition(2,2);
    Path root(String name)throws IOException{return Files.createDirectory(directory.resolve(name));}
    KvImage fixture(SnapshotStore store)throws IOException {
        store.wal().persist(List.of(new WalRecord.SetHardState(3,Optional.of(voter)),new WalRecord.AppendEntry(1,1,WalRecord.EntryType.NO_OP,new byte[0]),
                new WalRecord.AppendEntry(2,2,WalRecord.EntryType.COMMAND,CommandCodec.encode(put)),new WalRecord.AppendEntry(3,3,WalRecord.EntryType.COMMAND,CommandCodec.encode(KvCommand.get("k"))),new WalRecord.SetCommitIndex(2)));
        var kv=new KvStateMachine(10);kv.apply(store.state().entryAt(1));kv.apply(store.state().entryAt(2));return kv.image();
    }
    @Test void compactsCommittedPrefixAndPreservesSuffixTermVoteAndSessions()throws Exception {
        var root=root("node");SnapshotMetadata snapshot;KvImage image;
        try(var store=SnapshotStore.open(root)) {
            image=fixture(store);snapshot=store.save(boundary,image);
            assertEquals(boundary,store.state().base());assertEquals(3,store.state().lastLogIndex());assertEquals(2,store.state().hardState().commitIndex());
            assertEquals(Optional.of(voter),store.state().hardState().votedFor());assertEquals(1,store.wal().state().entries().size());
            assertFalse(Files.exists(root.resolve("wal")),"Old physical WAL removed only after manifest publication");
            assertEquals(snapshot,SnapshotFormat.read(new java.io.ByteArrayInputStream(store.readChunk(snapshot,0))).metadata());
        }
        try(var store=SnapshotStore.open(root)) {
            assertEquals(Optional.of(snapshot),store.state().snapshot());assertEquals(image,store.image());
            var kv=new KvStateMachine(10,store.image());
            assertEquals(KvResult.of(KvResult.Code.OK,2),kv.apply(new LogEntry(3,3,LogEntry.Type.COMMAND,CommandCodec.encode(put))).orElseThrow());
        }
    }
    @Test void adoptsLegacyWalButNeverRecreatesMissingManifestAfterInitialization()throws Exception {
        var root=root("legacy");var walDirectory=Files.createDirectory(root.resolve("wal"));
        try(var wal=FileWal.create(walDirectory)){wal.persist(List.of(new WalRecord.SetHardState(4,Optional.empty())));}
        try(var store=SnapshotStore.open(root)){assertEquals(4,store.state().hardState().currentTerm());assertEquals(KvImage.empty(),store.image());}
        Files.delete(root.resolve("state.manifest"));assertThrows(IOException.class,()->SnapshotStore.open(root));
    }
    @Test void rootLockSurvivesRotationAndFailedSecondOpener()throws Exception {
        var root=root("locked");
        try(var store=SnapshotStore.open(root)) {
            assertThrows(IOException.class,()->SnapshotStore.open(root));store.save(boundary,fixture(store));
            assertThrows(IOException.class,()->SnapshotStore.open(root));
        }
        try(var reopened=SnapshotStore.open(root)){assertEquals(2,reopened.state().base().index());}
    }
    @Test void corruptedActiveManifestOrSnapshotFailsClosedAndReleasesLock()throws Exception {
        var root=root("corrupt");SnapshotMetadata metadata;
        try(var store=SnapshotStore.open(root)){metadata=store.save(boundary,fixture(store));}
        var manifest=root.resolve("state.manifest");var good=Files.readAllBytes(manifest);var bad=good.clone();bad[0]^=1;Files.write(manifest,bad);
        assertThrows(IOException.class,()->SnapshotStore.open(root));Files.write(manifest,good);
        try(var healthy=SnapshotStore.open(root)){assertEquals(2,healthy.state().base().index());}
        var file=root.resolve("snapshot-"+metadata.sha256()+".bin");bad=Files.readAllBytes(file);bad[bad.length-1]^=1;Files.write(file,bad);
        assertThrows(IOException.class,()->SnapshotStore.open(root));
    }
    @Test void stagingIsIdempotentBoundedAndDoesNotPublishBeforeInstall()throws Exception {
        var sourceRoot=root("source");SnapshotMetadata metadata;byte[] bytes;KvImage image;
        try(var source=SnapshotStore.open(sourceRoot)){image=fixture(source);metadata=source.save(boundary,image);bytes=source.readChunk(metadata,0);}
        var targetRoot=root("target");
        try(var target=SnapshotStore.open(targetRoot)) {
            target.wal().persist(List.of(new WalRecord.SetHardState(5,Optional.of(voter))));
            var first=Arrays.copyOf(bytes,17);
            assertEquals(new SnapshotStore.StageResult(true,17,false),target.stage(metadata,0,first));
            assertEquals(new SnapshotStore.StageResult(true,17,false),target.stage(metadata,0,first));
            assertEquals(new SnapshotStore.StageResult(false,17,false),target.stage(metadata,19,new byte[]{1}));
            assertThrows(IllegalArgumentException.class,()->target.stage(metadata,0,new byte[SnapshotMetadata.MAX_CHUNK_BYTES+1]));
            assertEquals(new SnapshotStore.StageResult(true,bytes.length,true),target.stage(metadata,17,Arrays.copyOfRange(bytes,17,bytes.length)));
            assertEquals(0,target.state().hardState().commitIndex(),"Staging acknowledgement is not installation");
            assertThrows(IllegalArgumentException.class,()->target.installStaged(metadata,new HardState(5,Optional.empty(),2),List.of()),"Cannot revoke a durable same-term vote");
            target.installStaged(metadata,new HardState(5,Optional.of(voter),2),List.of(new LogEntry(3,3,LogEntry.Type.NO_OP,new byte[0])));
            assertEquals(image,target.image());assertEquals(3,target.state().lastLogIndex());assertEquals(2,target.state().base().index());
        }
        try(var target=SnapshotStore.open(targetRoot)){assertEquals(image,target.image());assertEquals(Optional.of(voter),target.state().hardState().votedFor());}
    }
    @Test void incompleteOrUnpublishedTransferRestartsAtZeroAndMalformedBytesDoNotPoisonStore()throws Exception {
        var sourceRoot=root("source");SnapshotMetadata metadata;byte[] bytes;
        try(var source=SnapshotStore.open(sourceRoot)){metadata=source.save(boundary,fixture(source));bytes=source.readChunk(metadata,0);}
        var targetRoot=root("target");
        try(var target=SnapshotStore.open(targetRoot)){target.wal().persist(List.of(new WalRecord.SetHardState(5,Optional.empty())));target.stage(metadata,0,Arrays.copyOf(bytes,17));}
        try(var target=SnapshotStore.open(targetRoot)) {
            assertEquals(new SnapshotStore.StageResult(false,0,false),target.stage(metadata,17,Arrays.copyOfRange(bytes,17,bytes.length)));
            var bad=bytes.clone();bad[bad.length-1]^=1;assertEquals(new SnapshotStore.StageResult(false,0,false),target.stage(metadata,0,bad));
            assertEquals(new SnapshotStore.StageResult(true,bytes.length,true),target.stage(metadata,0,bytes));
        }
        try(var target=SnapshotStore.open(targetRoot)){assertEquals(0,target.state().hardState().commitIndex());assertEquals(KvImage.empty(),target.image());}
    }
    @Test void localCheckpointMustBeCommittedAndMatchItsTermWithoutPoisoningValidStore()throws Exception {
        var root=root("validation");
        try(var store=SnapshotStore.open(root)) {
            var image=fixture(store);
            assertThrows(IllegalArgumentException.class,()->store.save(new LogPosition(2,3),image));
            var kv=new KvStateMachine(10,image);kv.apply(store.state().entryAt(3));
            assertThrows(IllegalArgumentException.class,()->store.save(new LogPosition(3,3),kv.image()));
            assertEquals(boundary,store.save(boundary,image).lastIncluded());
        }
    }
    @Test void localCheckpointDoesNotDeleteAnUnrelatedInProgressTransfer()throws Exception {
        var sourceRoot=root("source");SnapshotMetadata metadata;byte[] bytes;
        try(var source=SnapshotStore.open(sourceRoot)){metadata=source.save(boundary,fixture(source));bytes=source.readChunk(metadata,0);}
        try(var target=SnapshotStore.open(root("target"))) {
            fixture(target);var kv=new KvStateMachine(10);kv.apply(target.state().entryAt(1));
            target.stage(metadata,0,Arrays.copyOf(bytes,17));target.save(new LogPosition(1,1),kv.image());
            assertEquals(new SnapshotStore.StageResult(true,bytes.length,true),target.stage(metadata,17,Arrays.copyOfRange(bytes,17,bytes.length)));
        }
    }
}
