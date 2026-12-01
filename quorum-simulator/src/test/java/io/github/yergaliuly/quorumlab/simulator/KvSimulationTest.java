package io.github.yergaliuly.quorumlab.simulator;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.checker.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class KvSimulationTest {
    static final NodeId A=new NodeId("a"),B=new NodeId("b"),C=new NodeId("c");
    static final List<NodeId> NODES=List.of(A,B,C);
    static final UUID CLIENT=new UUID(1,1), OTHER=new UUID(1,2);
    static Bytes value(int v) { return Bytes.copyOf(new byte[]{(byte)v}); }
    static KvSimulation stable(long seed) { var sim=new KvSimulation(NODES,seed,new RaftSimulation.Timing(100,200,20,5,10,5),20); sim.raft().runSteps(500); return sim; }
    static NodeId leader(KvSimulation sim) { assertEquals(1,sim.raft().leaders().size()); return sim.raft().leaders().getFirst(); }
    static KvResult completed(ClientReply result) { return assertInstanceOf(ClientReply.Completed.class,result).result(); }
    static void checkHistory(KvSimulation sim) {
        var result=new LinearizabilityChecker(20,200000).check(sim.history());
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,result.verdict(),sim.history().toString());
    }
    @Test void putThenGetRunsThroughQuorumAndMatchesHistory() {
        var sim=stable(42); var leader=leader(sim);
        var put=completed(sim.execute(leader,KvCommand.put(CLIENT,1,"x",value(7)),1000,false));
        var get=completed(sim.execute(leader,KvCommand.get("x"),1000,false));
        assertEquals(put.revision(),get.revision()); assertEquals(value(7),get.value().orElseThrow()); checkHistory(sim);
    }
    @Test void localAdmissionAndLocalWriteDoNotProduceClientSuccess() {
        var sim=stable(42); var leader=leader(sim); sim.raft().isolate(leader);
        var ticket=sim.submit(leader,KvCommand.put(CLIENT,1,"x",value(7)));
        var response=sim.await(ticket,200,false); assertEquals(ClientReply.Reason.OUTCOME_UNKNOWN,assertInstanceOf(ClientReply.Retry.class,response).reason());
        assertTrue(sim.image(leader).cells().isEmpty()); checkHistory(sim);
    }
    @Test void isolatedLeaderCannotServeLocalKvGet() {
        var sim=stable(42); var old=leader(sim); completed(sim.execute(old,KvCommand.put(CLIENT,1,"x",value(7)),1000,false));
        sim.raft().isolate(old);
        assertEquals(ClientReply.Reason.OUTCOME_UNKNOWN,assertInstanceOf(ClientReply.Retry.class,sim.execute(old,KvCommand.get("x"),200,false)).reason());
        checkHistory(sim);
    }
    @Test void failedLeaderAndClientRetryPreserveOriginalMutationResult() {
        var sim=stable(9); var old=leader(sim); var command=KvCommand.put(CLIENT,1,"x",value(7));
        var reply=sim.execute(old,command,1000,true); assertInstanceOf(ClientReply.Retry.class,reply);
        long revision=sim.image(old).cells().get("x").revision(); sim.raft().crash(old,false); sim.raft().runSteps(600);
        var newer=leader(sim); var retried=completed(sim.execute(newer,command,1000,false)); assertEquals(revision,retried.revision());
        assertEquals(value(7),completed(sim.execute(newer,KvCommand.get("x"),1000,false)).value().orElseThrow()); checkHistory(sim);
    }
    @Test void lostCasMismatchResponseDoesNotExecuteCasAgain() {
        var sim=stable(21); var leader=leader(sim); var command=KvCommand.cas(CLIENT,1,"x",99,value(7));
        assertInstanceOf(ClientReply.Retry.class,sim.execute(leader,command,1000,true));
        completed(sim.execute(leader,KvCommand.put(OTHER,1,"x",value(9)),1000,false));
        var response=completed(sim.execute(leader,command,1000,false)); assertEquals(KvResult.Code.CAS_MISMATCH,response.code()); assertEquals(0,response.revision());
        checkHistory(sim);
    }
    @Test void restartAllReplaysValuesTombstonesAndDedup() {
        var sim=stable(42); var old=leader(sim); var put=KvCommand.put(CLIENT,1,"x",value(7));
        var saved=completed(sim.execute(old,put,1000,false)); sim.raft().runSteps(200);
        for(var id:NODES)sim.raft().crash(id,false);
        for(var id:NODES)sim.raft().restart(id);
        sim.raft().runSteps(700); var newer=leader(sim);
        assertEquals(saved,completed(sim.execute(newer,put,1000,false)));
        assertEquals(value(7),completed(sim.execute(newer,KvCommand.get("x"),1000,false)).value().orElseThrow()); checkHistory(sim);
    }
    @Test void differentClientsCanHaveOverlappingOperations() {
        var sim=stable(42); var leader=leader(sim);
        var first=sim.submit(leader,KvCommand.put(CLIENT,1,"x",value(1)));
        for(int i=0;i<100 && sim.raft().status(leader).pendingPersist().isPresent();i++)sim.raft().step();
        var second=sim.submit(leader,KvCommand.put(OTHER,1,"x",value(2)));
        completed(sim.await(second,1000,false)); completed(sim.await(first,1000,false));
        assertEquals(value(2),completed(sim.execute(leader,KvCommand.get("x"),1000,false)).value().orElseThrow()); checkHistory(sim);
    }
    @Test void sdkRotatesToLeaderAndRetriesAfterLostResponseWithSameId() {
        var sim=stable(3); NodeId leader=leader(sim); var calls=new ArrayList<Bytes>();
        var client=new KvClient(CLIENT,NODES.stream().map(NodeId::value).toList(),(endpoint,bytes)-> {
            calls.add(bytes); return sim.execute(new NodeId(endpoint),CommandCodec.decode(bytes.toArray()),1000,calls.size()==1 && endpoint.equals(leader.value()));
        });
        completed(client.put("x",value(7),8)); assertEquals(2,client.nextSequence());
        assertTrue(calls.stream().allMatch(calls.getFirst()::equals)); checkHistory(sim);
    }
    @Test void concurrentCasHasOneWinnerAndOneCachedMismatch() {
        var sim=stable(42); var leader=leader(sim);
        long revision=completed(sim.execute(leader,KvCommand.put(CLIENT,1,"x",value(1)),1000,false)).revision();
        var first=sim.submit(leader,KvCommand.cas(CLIENT,2,"x",revision,value(2)));
        for(int i=0;i<100 && sim.raft().status(leader).pendingPersist().isPresent();i++)sim.raft().step();
        var secondCommand=KvCommand.cas(OTHER,1,"x",revision,value(3)); var second=sim.submit(leader,secondCommand);
        var winner=completed(sim.await(first,1000,false)); var loser=completed(sim.await(second,1000,false));
        assertEquals(KvResult.Code.OK,winner.code()); assertEquals(KvResult.Code.CAS_MISMATCH,loser.code());
        assertEquals(winner.revision(),loser.revision()); assertEquals(loser,completed(sim.execute(leader,secondCommand,1000,false))); checkHistory(sim);
    }
    @Test void twoUnavailableVotersCannotYieldSuccessfulMutationOrRead() {
        var sim=stable(42); var leader=leader(sim);
        for(var id:NODES)if(!id.equals(leader))sim.raft().crash(id,false);
        assertInstanceOf(ClientReply.Retry.class,sim.execute(leader,KvCommand.put(CLIENT,1,"x",value(1)),100,false));
        assertInstanceOf(ClientReply.Retry.class,sim.execute(leader,KvCommand.get("x"),100,false)); checkHistory(sim);
    }
    @Test void seededShortKvHistoriesPassIndependentCheckerAcrossFailover() {
        for(int seed=0;seed<30;seed++) {
            var sim=stable(seed); var current=leader(sim);
            completed(sim.execute(current,KvCommand.put(CLIENT,1,"x",value(seed)),1000,false));
            completed(sim.execute(current,KvCommand.get("x"),1000,false));
            sim.raft().isolate(current); sim.raft().crash(current,false); sim.raft().runSteps(500); current=leader(sim);
            completed(sim.execute(current,KvCommand.put(CLIENT,2,"x",value(seed+1)),1000,false));
            completed(sim.execute(current,KvCommand.get("x"),1000,false)); checkHistory(sim);
        }
    }
}
