package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NetworkFaultTest {
    static final NodeId A=new NodeId("a"),B=new NodeId("b"),C=new NodeId("c");
    static final List<NodeId> NODES=List.of(A,B,C);
    static RaftSimulation simulation(){return new RaftSimulation(NODES,42,new RaftSimulation.Timing(100,200,20,5,10,5));}
    @Test void completeDropPreventsAnyElectionAndRecordsDecisions() {
        var sim=simulation();for(var a:NODES)for(var b:NODES)if(!a.equals(b))sim.network(a,b,new NetworkProfile(10_000,0,1,1));
        sim.runSteps(300);assertTrue(sim.leaders().isEmpty());
        assertTrue(sim.traceEntries().stream().anyMatch(e->e.kind().equals("network-drop")));
        assertFalse(sim.traceEntries().stream().anyMatch(e->e.kind().equals("network-send")));
    }
    @Test void duplicatesHaveSameImmutablePayloadAndSeededDelaysReorder() {
        var first=simulation();var second=simulation();
        for(var sim:List.of(first,second)) {
            for(var a:NODES)for(var b:NODES)if(!a.equals(b))sim.network(a,b,new NetworkProfile(0,10_000,1,50));
            sim.runSteps(500);assertFalse(sim.leadersByTerm().isEmpty());
            assertTrue(sim.traceEntries().stream().anyMatch(e->e.kind().equals("network-duplicate")));
            var sends=sim.traceEntries().stream().filter(e->e.kind().equals("network-send") || e.kind().equals("network-duplicate")).toList();
            for(int i=0;i<sends.size();i+=2) {
                var a=CanonicalTrace.tree(sends.get(i).payload());var b=CanonicalTrace.tree(sends.get(i+1).payload());
                assertEquals(a.get("message"),b.get("message"));
            }
            var deliveries=sim.traceEntries().stream().filter(e->e.kind().equals("delivery")).toList();
            assertTrue(java.util.stream.IntStream.range(1,deliveries.size()).anyMatch(i->deliveries.get(i).order()<deliveries.get(i-1).order()),"A later scheduled event must overtake an earlier one");
        }
        assertEquals(first.traceEntries(),second.traceEntries());
    }
    @Test void directedPartitionDoesNotDisableReverseLink() {
        var sim=simulation();sim.setLink(A,B,false);sim.injectRpc(A,B,new RaftRpc.VoteResponse(0,false),0);sim.injectRpc(B,A,new RaftRpc.VoteResponse(0,false),0);
        sim.runSteps(2);
        assertTrue(sim.traceEntries().stream().anyMatch(e->e.kind().equals("partition-drop") && e.node().equals("b")));
        assertTrue(sim.traceEntries().stream().anyMatch(e->e.kind().equals("input") && e.node().equals("a")));
    }
    @Test void pauseBuffersFifoAndResumePreservesStateUntilDelivery() {
        var sim=simulation();var before=sim.status(A);sim.pause(A);
        sim.injectRpc(B,A,new RaftRpc.VoteResponse(0,false),0);sim.injectRpc(C,A,new RaftRpc.VoteResponse(0,false),0);
        sim.runSteps(100);assertEquals(before,sim.status(A));assertTrue(sim.paused(A));
        var buffered=sim.traceEntries().stream().filter(e->e.kind().equals("pause-buffer") && e.node().equals("a")).map(TraceEntry::payload).toList();
        assertTrue(buffered.size()>=3);sim.resume(A);assertFalse(sim.paused(A));sim.runSteps(buffered.size());
        var resumed=sim.traceEntries().stream().filter(e->e.kind().equals("pause-release") && e.node().equals("a")).map(TraceEntry::payload).toList();
        assertEquals(buffered,resumed);
    }
    @Test void crashDiscardsPausedMailboxAndStaleCompletions() {
        var sim=simulation();sim.pause(A);sim.injectEvent(A,new RaftEvent.PersistCompleted(new OperationId(sim.incarnation(A),999)),0);sim.runSteps(100);
        assertTrue(sim.traceEntries().stream().anyMatch(e->e.kind().equals("pause-buffer")));
        sim.crash(A,false);sim.restart(A);assertFalse(sim.paused(A));sim.runSteps(400);
        assertFalse(sim.traceEntries().stream().anyMatch(e->e.kind().equals("pause-release")));
        assertNotEquals(RaftNode.Role.FAILED,sim.status(A).role());
    }
    @Test void validatesProfilesAndRejectsProposalsWhilePaused() {
        assertThrows(IllegalArgumentException.class,()->new NetworkProfile(-1,0,0,0));
        assertThrows(IllegalArgumentException.class,()->new NetworkProfile(0,10001,0,0));
        assertThrows(IllegalArgumentException.class,()->new NetworkProfile(0,0,5,4));
        var sim=simulation();sim.runSteps(300);var leader=sim.leaders().getFirst();sim.pause(leader);
        assertTrue(sim.propose(leader,new byte[]{1}).isEmpty());
    }
}
