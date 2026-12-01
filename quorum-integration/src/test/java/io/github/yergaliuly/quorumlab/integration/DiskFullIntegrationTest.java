package io.github.yergaliuly.quorumlab.integration;

import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.integration.lab.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** tmpfs deliberately tests actual ENOSPC handling, not persistence across power loss. */
@Tag("docker") @Timeout(180)
class DiskFullIntegrationTest {
    @Test void realEnospcFailsClosedAndHealthyMajorityContinues() throws Exception {
        try(var cluster=ProxiedCluster.start("enospc",true)) {
            var history=new ClientHistory(1000);
            try {
                var before=KvCommand.put(UUID.randomUUID(),1,"saved",Bytes.copyOf(new byte[]{7}));
                history.commit(before,cluster::commit);int failed=cluster.leader();
                String diagnostic=cluster.fillDataFilesystem(failed);
                assertTrue(diagnostic.contains("No space left on device"),diagnostic);
                assertInstanceOf(ClientReply.Retry.class,history.attempt(KvCommand.put(UUID.randomUUID(),1,"must-not-ack",Bytes.copyOf(new byte[65536])),c->cluster.send(failed,c)));
                cluster.await("failed WAL diagnostic",()->cluster.status(failed).path("role").asText().equals("FAILED") && cluster.status(failed).path("walFailures").asLong()>0);
                assertTrue(cluster.status(failed).path("failure").asText().contains("Persistence outcome unknown"));
                assertEquals(before.value(),history.commit(KvCommand.get("saved"),c->cluster.commit(c,failed)).value().orElseThrow());
                assertEquals(KvResult.Code.OK,history.commit(KvCommand.put(UUID.randomUUID(),1,"majority",Bytes.empty()),c->cluster.commit(c,failed)).code());
                cluster.checkHistory("enospc",history);
            } finally {cluster.saveHistory("observed",history);}
        }
    }
}
