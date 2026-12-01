package io.github.yergaliuly.quorumlab.integration;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.storage.wal.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.LINUX)
class KvWalRecoveryTest {
    static final UUID CLIENT=new UUID(0,1);
    @TempDir Path temporary;
    static WalRecord.AppendEntry entry(long index,KvCommand command) {
        return new WalRecord.AppendEntry(index,1,WalRecord.EntryType.COMMAND,CommandCodec.encode(command));
    }
    static KvStateMachine recover(FileWal wal) {
        var state=new KvStateMachine(10); var recovered=wal.state().toRaftState();
        for(var entry:recovered.log())if(entry.index()<=recovered.hardState().commitIndex())state.apply(entry);
        return state;
    }
    @Test void successfulCasAndCachedResponseSurviveWalReopenBeforeClientReceivesReply() throws Exception {
        var value=Bytes.copyOf(new byte[]{7}); var put=KvCommand.put(CLIENT,1,"x",value);
        var cas=KvCommand.cas(CLIENT,2,"x",1,Bytes.copyOf(new byte[]{9}));
        Path directory=Files.createDirectory(temporary.resolve("node")); KvResult original;
        try(var wal=FileWal.create(directory)) {
            wal.persist(List.of(new WalRecord.SetHardState(1,Optional.empty()),entry(1,put),entry(2,cas),new WalRecord.SetCommitIndex(2)));
            var state=recover(wal); original=state.image().sessions().get(CLIENT).result(); assertEquals(2,original.revision());
            // State was applied, but its client reply is deliberately discarded.
        }
        try(var wal=FileWal.open(directory)) {
            var state=recover(wal); wal.persist(List.of(entry(3,cas),new WalRecord.SetCommitIndex(3)));
            assertEquals(original,state.apply(wal.state().toRaftState().log().getLast()).orElseThrow());
            assertEquals(2,state.image().cells().get("x").revision());
            assertEquals(Bytes.copyOf(new byte[]{9}),state.image().cells().get("x").value());
        }
    }
    @Test void recoverySkipsUncommittedSuffixAndPreservesTombstone() throws Exception {
        Path directory=Files.createDirectory(temporary.resolve("node"));
        try(var wal=FileWal.create(directory)) {
            wal.persist(List.of(new WalRecord.SetHardState(1,Optional.empty()),entry(1,KvCommand.put(CLIENT,1,"x",Bytes.empty())),
                    entry(2,KvCommand.delete(CLIENT,2,"x")),entry(3,KvCommand.put(CLIENT,3,"x",Bytes.copyOf(new byte[]{9}))),new WalRecord.SetCommitIndex(2)));
        }
        try(var wal=FileWal.open(directory)) {
            var state=recover(wal); assertEquals(2,state.lastApplied()); assertTrue(state.image().cells().get("x").deleted());
            assertEquals(2,state.image().cells().get("x").revision()); assertEquals(2,state.image().sessions().get(CLIENT).sequence());
        }
    }
}
