package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.yergaliuly.quorumlab.simulator.KvSimulationTest.*;

class VirtualDiskSimulationTest {
    static void until(RaftSimulation sim,BooleanSupplier condition) {
        for(int i=0;i<3000 && !condition.getAsBoolean();i++)sim.step();assertTrue(condition.getAsBoolean(),()->String.join("\n",sim.trace().subList(Math.max(0,sim.trace().size()-15),sim.trace().size())));
    }
    @ParameterizedTest @EnumSource(value=DiskPhase.class,names={"QUEUED","BUFFERED","FORCED","PUBLISHED"})
    void crashAtEachWalPhaseKeepsOnlyPublishedBatch(DiskPhase phase) {
        var sim=stable(42);var leader=leader(sim);sim.raft().isolate(leader);
        var before=sim.raft().durableLog(leader);var command=KvCommand.put(CLIENT,1,"x",value(7));
        var ticket=sim.submit(leader,command);assertTrue(ticket.position().isPresent());
        until(sim.raft(),()->sim.raft().diskPhase(leader)==phase);sim.raft().crash(leader,false);sim.raft().restart(leader);
        assertEquals(before.size()+(phase==DiskPhase.PUBLISHED?1:0),sim.raft().durableLog(leader).size());
        assertTrue(sim.image(leader).cells().isEmpty(),"Published uncommitted bytes still must not be applied");
    }
    @ParameterizedTest @EnumSource(value=DiskFault.class,mode=EnumSource.Mode.EXCLUDE,names="NONE")
    void failedDiskOutcomeNeverReleasesSuccessAndRecoveryPreservesPublishedOutcome(DiskFault fault) {
        var sim=stable(42);var leader=leader(sim);sim.raft().isolate(leader);var before=sim.raft().durableLog(leader);
        sim.raft().diskFault(leader,fault);var ticket=sim.submit(leader,KvCommand.put(CLIENT,1,"x",value(7)));
        until(sim.raft(),()->sim.raft().status(leader).role()==RaftNode.Role.FAILED);
        assertInstanceOf(io.github.yergaliuly.quorumlab.client.ClientReply.Retry.class,sim.await(ticket,0,false));
        sim.raft().restart(leader);assertEquals(before.size()+(fault==DiskFault.PUBLISH_FAILURE_AFTER?1:0),sim.raft().durableLog(leader).size());
        assertTrue(sim.image(leader).cells().isEmpty());
    }
    @Test void delayedForcePreventsDurableProgressAndAcknowledgement() {
        var sim=stable(42);var leader=leader(sim);sim.raft().isolate(leader);long before=sim.raft().durableLog(leader).size();
        sim.raft().diskDelays(leader,0,10_000,0);var ticket=sim.submit(leader,KvCommand.put(CLIENT,1,"x",value(7)));
        until(sim.raft(),()->sim.raft().diskPhase(leader)==DiskPhase.BUFFERED);long bufferedAt=sim.raft().nowNanos();
        sim.raft().runSteps(50);assertTrue(sim.raft().nowNanos()-bufferedAt<10_000);
        assertEquals(before,sim.raft().durableLog(leader).size());assertTrue(sim.raft().status(leader).pendingPersist().isPresent());
        assertInstanceOf(io.github.yergaliuly.quorumlab.client.ClientReply.Retry.class,sim.await(ticket,0,false));
    }
    @ParameterizedTest @EnumSource(value=DiskPhase.class,names={"BUFFERED","FORCED","PUBLISHED"})
    void snapshotCandidateIsNotRecoveryStateUntilManifestPublication(DiskPhase phase) {
        var sim=stable(42);var leader=leader(sim);var put=KvCommand.put(CLIENT,1,"x",value(7));var result=completed(sim.execute(leader,put,1000,false));sim.raft().runSteps(100);
        sim.raft().injectEvent(leader,new RaftEvent.RequestSnapshot(),0);until(sim.raft(),()->sim.raft().diskPhase(leader)==phase);
        sim.raft().crash(leader,false);sim.raft().restart(leader);assertEquals(phase==DiskPhase.PUBLISHED,sim.raft().snapshot(leader).isPresent());
        sim.raft().runSteps(800);assertEquals(result,completed(sim.execute(leader(sim),put,1000,false)));checkHistory(sim);
    }
    @Test void publishedInstallRestoresApplicationBeforeCoreAcknowledgement() {
        var sim=stable(42);var leader=leader(sim);var lagging=NODES.stream().filter(n->!n.equals(leader)).findFirst().orElseThrow();sim.raft().crash(lagging,false);
        completed(sim.execute(leader,KvCommand.put(CLIENT,1,"x",value(7)),1000,false));sim.raft().runSteps(100);
        sim.raft().injectEvent(leader,new RaftEvent.RequestSnapshot(),0);sim.raft().runSteps(200);sim.raft().restart(lagging);
        until(sim.raft(),()->sim.raft().diskPhase(lagging)==DiskPhase.RESTORING);
        assertTrue(sim.raft().snapshot(lagging).isPresent());assertTrue(sim.image(lagging).cells().isEmpty());
        sim.raft().crash(lagging,false);sim.raft().restart(lagging);sim.raft().runSteps(800);
        assertEquals(value(7),sim.image(lagging).cells().get("x").value());assertEquals(sim.image(leader),sim.image(lagging));checkHistory(sim);
    }
}
