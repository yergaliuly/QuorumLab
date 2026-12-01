package io.github.yergaliuly.quorumlab.integration;

import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.integration.lab.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Six directed TCP proxies, three separate JVMs, real WALs and an independent history checker. */
@Tag("docker") @Timeout(240)
class NetworkFaultIntegrationTest {
    @Test void lostCasResponseAndLeaderCrashStillReturnOriginalCachedSuccess() throws Exception {
        try(var cluster=ProxiedCluster.start("lost-cas-response",false)) {
            var history=new ClientHistory(1000);var id=UUID.randomUUID();
            try {
                var first=history.commit(KvCommand.put(id,1,"cas",bytes(7)),cluster::commit);
                var cas=KvCommand.cas(id,2,"cas",first.revision(),bytes(8));int leader=cluster.leader();
                String blocked=cluster.blockClientResponses(leader);
                assertThrows(java.io.IOException.class,()->history.attempt(cas,c->cluster.sendEndpoint(blocked,c)),"Lost response is unknown, not a failed operation");
                var visible=history.commit(KvCommand.get("cas"),cluster::commit);
                assertEquals(bytes(8),visible.value().orElseThrow(),"Request reached durable quorum despite missing client reply");
                cluster.kill(leader);
                var retried=history.commit(cas,c->cluster.commit(c,leader));
                assertEquals(KvResult.Code.OK,retried.code(),"Re-evaluating CAS would incorrectly return CAS_MISMATCH");
                assertEquals(visible.revision(),retried.revision(),"Retry must reuse original revision");
                cluster.checkHistory("lost-response-retry",history);
            } finally {cluster.saveHistory("observed",history);}
        }
    }

    @Test void minorityCannotConfirmReadsOrWritesAndOldSuffixIsRepaired() throws Exception {
        try (var cluster=ProxiedCluster.start("partition",false)) {
            var history=new ClientHistory(1000);var client=UUID.randomUUID();
            try {
                var first=history.commit(KvCommand.put(client,1,"shared",bytes(42)),cluster::commit);
                int old=cluster.leader();cluster.isolate(old);
                var minority=KvCommand.put(UUID.randomUUID(),1,"shared",bytes(99));
                assertInstanceOf(ClientReply.Retry.class,history.attempt(minority,c->cluster.send(old,c)));
                assertInstanceOf(ClientReply.Retry.class,history.attempt(KvCommand.get("shared"),c->cluster.send(old,c)));
                int replacement=cluster.leader(old);assertNotEquals(old,replacement);
                var changed=history.commit(KvCommand.put(client,2,"shared",bytes(43)),c->cluster.commit(c,old));
                assertTrue(changed.revision()>first.revision());
                cluster.heal();cluster.await("old suffix repaired",()->cluster.status(old).path("lastApplied").asLong()>=changed.revision());
                assertEquals(bytes(43),history.commit(KvCommand.get("shared"),cluster::commit).value().orElseThrow());

                // Overlapping real clients share the key; the checker must find a legal global order.
                try(var workers=Executors.newFixedThreadPool(3)) {
                    var start=new CountDownLatch(1);var futures=new ArrayList<Future<?>>();
                    for(int i=0;i<3;i++) { final int value=i;
                        futures.add(workers.submit(()->{start.await();history.commit(KvCommand.put(UUID.randomUUID(),1,"shared",bytes(value)),cluster::commit);history.commit(KvCommand.get("shared"),cluster::commit);return null;}));
                    }
                    start.countDown();for(var future:futures)future.get(30,TimeUnit.SECONDS);
                }
                cluster.checkHistory("partition-and-concurrent-clients",history);
            } finally { cluster.saveHistory("observed",history); }
        }
    }

    @Test void directedLossAndDelayRecoverThenLaggingNodeInstallsSnapshotAndAllRestart() throws Exception {
        try(var cluster=ProxiedCluster.start("loss-snapshot",false)) {
            var history=new ClientHistory(1000);var id=UUID.randomUUID();
            try {
                int leader=cluster.leader(),lagging=(leader+1)%3;
                long failures=cluster.status(leader).path("rpcFailed").asLong();
                cluster.latency(leader,lagging,120);
                assertEquals(120,cluster.proxy(leader,lagging).path("toxics").get(0).path("attributes").path("latency").asInt());
                history.commit(KvCommand.put(id,1,"counter",bytes(1)),cluster::commit);
                cluster.heal();cluster.packetLoss(leader,lagging,1.0);
                assertEquals(1.0,cluster.proxy(leader,lagging).path("toxics").get(0).path("attributes").path("loss_rate").asDouble());
                cluster.await("TCP loss reaches RPC failure",()->cluster.status(leader).path("rpcFailed").asLong()>failures);
                cluster.heal();cluster.kill(lagging);
                KvCommand last=null;KvResult lastResult=null;
                for(int i=2;i<=18;i++) {
                    last=KvCommand.put(id,i,"counter",bytes(i));lastResult=history.commit(last,c->cluster.commit(c,lagging));
                }
                final long revision=lastResult.revision();int current=cluster.leader(lagging);
                cluster.await("leader compacted missing log",()->cluster.status(current).path("snapshotIndex").asLong()>2);
                cluster.restart(lagging);
                cluster.await("lagging node installed durable snapshot",()->cluster.status(lagging).path("snapshotInstalledCount").asLong()>0 && cluster.status(lagging).path("lastApplied").asLong()>=revision);
                assertEquals(bytes(18),history.commit(KvCommand.get("counter"),cluster::commit).value().orElseThrow());
                for(int i=0;i<3;i++)cluster.kill(i);
                for(int i=0;i<3;i++)cluster.restart(i);
                assertEquals(lastResult,history.commit(last,cluster::commit),"Same cached response survives all-node restart");
                assertEquals(bytes(18),history.commit(KvCommand.get("counter"),cluster::commit).value().orElseThrow());
                cluster.checkHistory("loss-snapshot-restart",history);
            } finally { cluster.saveHistory("observed",history); }
        }
    }
    private static Bytes bytes(int value){return Bytes.copyOf(new byte[]{(byte)value});}
}
