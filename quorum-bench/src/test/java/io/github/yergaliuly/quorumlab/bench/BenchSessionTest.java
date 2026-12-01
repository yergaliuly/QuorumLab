package io.github.yergaliuly.quorumlab.bench;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.integration.lab.ClientHistory;
import io.github.yergaliuly.quorumlab.kv.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BenchSessionTest {
    @Test void retriesSameBytesThenAdvancesSessionOnceAndRecordsOneLogicalInvocation() throws Exception {
        var attempts=new ArrayList<Bytes>();var history=new ClientHistory(1000);
        ClientTransport transport=(endpoint,bytes)->{attempts.add(bytes);if(attempts.size()==1)return new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty());return new ClientReply.Completed(KvResult.of(KvResult.Code.OK,attempts.size()));};
        var session=new BenchSession(new UUID(1,2),0,List.of("http://127.0.0.1:1"),transport,history,Duration.ofMillis(1));
        var first=session.execute(false,"k",Bytes.empty(),"MEASURE",Duration.ofSeconds(1));
        assertEquals(2,first.attempts());assertEquals("OK",first.outcome());assertEquals(attempts.get(0),attempts.get(1));
        session.execute(false,"k",Bytes.empty(),"MEASURE",Duration.ofSeconds(1));
        assertEquals(2,CommandCodec.decode(attempts.get(2).toArray()).request().orElseThrow().sequence());
        assertEquals(2,history.snapshot().operations().size());assertTrue(history.snapshot().operations().stream().allMatch(o->o.result().isPresent()));
    }
    @Test void exhaustedBudgetLeavesOpenHistoryAndCannotStartNextMutation() throws Exception {
        var history=new ClientHistory(1000);
        var session=new BenchSession(new UUID(1,2),0,List.of("http://127.0.0.1:1"),(endpoint,bytes)->new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty()),history,Duration.ofMillis(1));
        var unknown=session.execute(false,"k",Bytes.empty(),"MEASURE",Duration.ofMillis(30));
        assertEquals("UNKNOWN",unknown.outcome());assertTrue(unknown.attempts()>0);assertTrue(history.snapshot().operations().get(0).completedAt().isEmpty());
        assertThrows(IllegalStateException.class,()->session.execute(false,"new",Bytes.empty(),"MEASURE",Duration.ofMillis(30)));
    }
}
