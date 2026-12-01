package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.yergaliuly.quorumlab.simulator.KvSimulationTest.*;

class SnapshotSimulationTest {
    void checkpoint(KvSimulation sim,NodeId node) {
        sim.raft().runSteps(100);sim.raft().injectEvent(node,new RaftEvent.RequestSnapshot(),0);sim.raft().runSteps(200);
        assertTrue(sim.raft().snapshot(node).isPresent());
    }
    @Test void snapshotCatchesUpCrashedFollowerAndRestoresDedupAfterAllNodesRestart() {
        var sim=stable(42);var leader=leader(sim);var lagging=NODES.stream().filter(id->!id.equals(leader)).findFirst().orElseThrow();
        sim.raft().crash(lagging,false);var put=KvCommand.put(CLIENT,1,"x",value(7));var result=completed(sim.execute(leader,put,1000,false));
        completed(sim.execute(leader,KvCommand.put(OTHER,1,"large",Bytes.copyOf(new byte[65536])),1000,false));
        completed(sim.execute(leader,KvCommand.delete(OTHER,2,"x"),1000,false));
        checkpoint(sim,leader);long base=sim.raft().snapshot(leader).orElseThrow().lastIncluded().index();
        assertTrue(sim.raft().durableLog(leader).stream().allMatch(e->e.index()>base));
        sim.raft().restart(lagging);sim.raft().runSteps(1200);
        assertTrue(sim.raft().snapshot(lagging).isPresent());assertEquals(sim.image(leader),sim.image(lagging));
        for(var id:NODES)sim.raft().crash(id,false);for(var id:NODES)sim.raft().restart(id);sim.raft().runSteps(800);
        var next=leader(sim);assertEquals(result,completed(sim.execute(next,put,1000,false)));assertTrue(sim.image(next).cells().get("x").deleted());
        checkHistory(sim);
    }
    @Test void stagedTransferIsLostOnFollowerRestartAndRetryStartsOver() {
        var sim=stable(17);var leader=leader(sim);var lagging=NODES.stream().filter(id->!id.equals(leader)).findFirst().orElseThrow();sim.raft().crash(lagging,false);
        completed(sim.execute(leader,KvCommand.put(CLIENT,1,"large",Bytes.copyOf(new byte[65536])),1000,false));checkpoint(sim,leader);
        sim.raft().restart(lagging);
        for(int i=0;i<2000 && sim.raft().stagedBytes(lagging)==0;i++)sim.raft().step();
        assertTrue(sim.raft().stagedBytes(lagging)>0);assertTrue(sim.raft().snapshot(lagging).isEmpty());
        sim.raft().crash(lagging,false);sim.raft().restart(lagging);assertEquals(0,sim.raft().stagedBytes(lagging));sim.raft().runSteps(1800);
        assertEquals(sim.image(leader),sim.image(lagging));assertTrue(sim.raft().snapshot(lagging).isPresent());checkHistory(sim);
    }
    @Test void uncertainSnapshotPublicationRecoversEitherDurableRepresentation() {
        for(boolean afterWrite:List.of(false,true)) {
            var sim=stable(42);var leader=leader(sim);var put=KvCommand.put(CLIENT,1,"x",value(7));var result=completed(sim.execute(leader,put,1000,false));sim.raft().runSteps(200);
            sim.raft().failNextPersist(leader,afterWrite);sim.raft().injectEvent(leader,new RaftEvent.RequestSnapshot(),0);sim.raft().runSteps(100);
            assertEquals(RaftNode.Role.FAILED,sim.raft().status(leader).role());assertEquals(afterWrite,sim.raft().snapshot(leader).isPresent());
            sim.raft().restart(leader);sim.raft().runSteps(800);assertEquals(result,completed(sim.execute(leader(sim),put,1000,false)));checkHistory(sim);
        }
    }
}
