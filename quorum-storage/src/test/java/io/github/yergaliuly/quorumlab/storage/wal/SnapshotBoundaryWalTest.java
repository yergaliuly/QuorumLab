package io.github.yergaliuly.quorumlab.storage.wal;

import io.github.yergaliuly.quorumlab.core.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class SnapshotBoundaryWalTest {
    @TempDir Path directory;
    final LogPosition base=new LogPosition(10,3);
    @Test void replaysGlobalSuffixWithManifestSuppliedBoundary() throws Exception {
        try(var wal=FileWal.create(directory,base)) {
            wal.persist(List.of(new WalRecord.SetHardState(5,Optional.empty()),new WalRecord.AppendEntry(11,5,WalRecord.EntryType.COMMAND,new byte[]{7}),new WalRecord.SetCommitIndex(11)));
            assertEquals(base,wal.state().base());
        }
        try(var wal=FileWal.open(directory,base)) {
            assertEquals(11,wal.state().hardState().commitIndex());assertEquals(11,wal.state().entries().getFirst().index());
            var state=wal.state().toRaftState(new SnapshotMetadata(base,34,"0".repeat(64)));
            assertEquals(3,state.termAt(10));assertEquals(5,state.termAt(11));
            assertThrows(IllegalArgumentException.class,()->wal.persist(List.of(new WalRecord.TruncateSuffix(10))));
        }
        assertThrows(WalRecoveryException.class,()->FileWal.open(directory),"Missing manifest cannot silently shift the log");
    }
    @Test void rejectsWrongBaseAndKeepsUncommittedSuffixRepair() throws Exception {
        try(var wal=FileWal.create(directory,base)) {
            wal.persist(List.of(new WalRecord.SetHardState(5,Optional.empty()),new WalRecord.AppendEntry(11,4,WalRecord.EntryType.NO_OP,new byte[0]),new WalRecord.SetCommitIndex(10)));
            wal.persist(List.of(new WalRecord.TruncateSuffix(11),new WalRecord.AppendEntry(11,5,WalRecord.EntryType.NO_OP,new byte[0]),new WalRecord.SetCommitIndex(11)));
        }
        assertThrows(WalRecoveryException.class,()->FileWal.open(directory,new LogPosition(9,3)));
        try(var wal=FileWal.open(directory,base)) { assertEquals(5,wal.state().entries().getFirst().term()); }
    }
}
