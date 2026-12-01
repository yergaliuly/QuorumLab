package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.storage.wal.WalRecord;
import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class NodeDataTest {
    @TempDir Path directory;
    NodeConfig config() { return NodeConfig.from(NodeConfigTest.properties(directory.resolve("node"))); }
    @Test void locksStorePersistsBootCounterAndRecoversWal() throws Exception {
        try(var first=NodeData.open(config())) {
            assertEquals(1,first.incarnation());
            assertThrows(IOException.class,()->NodeData.open(config()));
            first.wal().persist(List.of(new WalRecord.SetHardState(3,Optional.empty())));
        }
        try(var second=NodeData.open(config())) { assertEquals(2,second.incarnation()); assertEquals(3,second.wal().state().hardState().currentTerm()); }
    }
    @Test void rejectsIdentityChangesAndCorruptionWithoutUnlockLeak() throws Exception {
        try(var ignored=NodeData.open(config())) {}
        var p=NodeConfigTest.properties(directory.resolve("node")); p.setProperty("clusterId","different");
        assertThrows(IOException.class,()->NodeData.open(NodeConfig.from(p)));
        p.setProperty("clusterId","lab");p.setProperty("nodeId","n2");
        assertThrows(IOException.class,()->NodeData.open(NodeConfig.from(p)));
        p.setProperty("nodeId","n1");p.setProperty("maxSessions","7");
        assertThrows(IOException.class,()->NodeData.open(NodeConfig.from(p)),"Replay semantics cannot change on restart");
        try(var valid=NodeData.open(config())) { assertEquals(2,valid.incarnation()); }
        var path=directory.resolve("node/identity");var bytes=Files.readAllBytes(path); bytes[10]^=1; Files.write(path,bytes);
        assertThrows(IOException.class,()->NodeData.open(config()));
    }
    @Test void missingIdentityNeverAdoptsExistingRaftHistory() throws Exception {
        try(var data=NodeData.open(config())) { data.wal().persist(List.of(new WalRecord.SetHardState(1,Optional.empty()))); }
        Files.delete(directory.resolve("node/identity")); assertThrows(IOException.class,()->NodeData.open(config()));
    }
    @Test void identityAndIncarnationSurvivePhysicalWalGenerationReplacement()throws Exception {
        try(var data=NodeData.open(config())) {
            data.wal().persist(List.of(new WalRecord.SetHardState(1,Optional.empty()),new WalRecord.AppendEntry(1,1,WalRecord.EntryType.NO_OP,new byte[0]),new WalRecord.SetCommitIndex(1)));
            var kv=new KvStateMachine(100);kv.apply(data.store().state().entryAt(1));data.store().save(new LogPosition(1,1),kv.image());
        }
        assertFalse(Files.exists(directory.resolve("node/wal")));
        var p=NodeConfigTest.properties(directory.resolve("node"));p.setProperty("snapshotEntries","12");
        try(var data=NodeData.open(NodeConfig.from(p))) {assertEquals(2,data.incarnation());assertEquals(1,data.store().state().base().index());assertEquals(1,data.store().image().lastApplied());}
    }
}
