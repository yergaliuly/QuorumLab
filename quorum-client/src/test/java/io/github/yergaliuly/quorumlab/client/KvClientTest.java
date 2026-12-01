package io.github.yergaliuly.quorumlab.client;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class KvClientTest {
    static final UUID ID=new UUID(0,1);
    static final List<String> ENDPOINTS=List.of("a","b","c");
    static Bytes value() { return Bytes.copyOf(new byte[]{1}); }
    static ClientReply retry(ClientReply.Reason reason,String hint) { return new ClientReply.Retry(reason,Optional.ofNullable(hint)); }
    static ClientReply done(long revision) { return new ClientReply.Completed(KvResult.of(KvResult.Code.OK,revision)); }

    @Test void retryAfterLostReplyUsesSameBytesAndSequenceAndHonorsLeaderHint() {
        var payloads=new ArrayList<Bytes>(); var endpoints=new ArrayList<String>();
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)-> {
            endpoints.add(endpoint); payloads.add(command);
            return payloads.size()==1?retry(ClientReply.Reason.OUTCOME_UNKNOWN,"b"):done(8);
        });
        assertEquals(done(8),client.put("x",value(),3));
        assertEquals(List.of("a","b"),endpoints); assertEquals(payloads.get(0),payloads.get(1)); assertEquals(2,client.nextSequence());
        assertTrue(client.pending().isEmpty());
    }
    @Test void exhaustedBudgetPreservesPendingAndBlocksNewMutationUntilExplicitRetry() {
        var replies=new ArrayDeque<ClientReply>(List.of(retry(ClientReply.Reason.OUTCOME_UNKNOWN,null),done(4),done(5)));
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->replies.remove());
        assertInstanceOf(ClientReply.Retry.class,client.put("x",value(),1));
        var pending=client.pending().orElseThrow(); assertEquals(1,client.nextSequence());
        assertThrows(IllegalStateException.class,()->client.put("x",value(),1));
        assertThrows(IllegalStateException.class,()->client.get("x",1));
        assertEquals(done(4),client.retry(1)); assertEquals(1,pending.request().orElseThrow().sequence());
        assertEquals(done(5),client.put("x",value(),1)); assertEquals(3,client.nextSequence());
    }
    @Test void terminalMismatchAndMissingDeleteConsumeSequenceButGetDoesNot() {
        var replies=new ArrayDeque<ClientReply>(List.of(new ClientReply.Completed(KvResult.of(KvResult.Code.CAS_MISMATCH,9)),
                new ClientReply.Completed(KvResult.of(KvResult.Code.KEY_NOT_FOUND,0)),new ClientReply.Completed(KvResult.of(KvResult.Code.KEY_NOT_FOUND,0))));
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->replies.remove());
        client.cas("x",1,value(),1); assertEquals(2,client.nextSequence());
        client.delete("missing",1); assertEquals(3,client.nextSequence());
        client.get("missing",1); assertEquals(3,client.nextSequence());
    }
    @Test void protocolErrorDoesNotGuessNextSequenceAndKeepsRequestInspectable() {
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->new ClientReply.Completed(KvResult.of(KvResult.Code.OUT_OF_ORDER,0)));
        client.put("x",value(),1); assertEquals(1,client.nextSequence()); assertTrue(client.pending().isPresent());
        assertThrows(IllegalStateException.class,()->client.delete("x",1));
    }
    @Test void unknownHintRotatesOnlyAcrossConfiguredEndpoints() {
        var contacted=new ArrayList<String>();
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->{ contacted.add(endpoint); return retry(ClientReply.Reason.NOT_LEADER,"https://untrusted.invalid"); });
        client.get("x",4); assertEquals(List.of("a","b","c","a"),contacted);
    }
    @Test void transportExceptionIsUnknownOutcomeAndLeavesMutationPending() {
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->{ throw new java.io.IOException("connection reset"); });
        assertEquals(retry(ClientReply.Reason.OUTCOME_UNKNOWN,null),client.put("x",value(),1));
        assertTrue(client.pending().isPresent());
    }
    @Test void validatesBudgetAndPayloadBeforeCreatingPendingOperation() {
        var client=new KvClient(ID,ENDPOINTS,(endpoint,command)->fail("Must not call transport"));
        assertThrows(IllegalArgumentException.class,()->client.put("x",value(),0));
        assertThrows(IllegalArgumentException.class,()->client.put("",value(),1));
        assertTrue(client.pending().isEmpty()); assertEquals(1,client.nextSequence());
        assertThrows(IllegalArgumentException.class,()->new KvClient(ID,List.of(),(e,c)->done(1)));
    }
    @Test void reentrantTransportCannotStartAnotherRequest() {
        var holder=new KvClient[1];
        holder[0]=new KvClient(ID,ENDPOINTS,(endpoint,command)-> {
            assertThrows(IllegalStateException.class,()->holder[0].get("x",1));
            return done(1);
        });
        assertEquals(done(1),holder[0].put("x",value(),1));
    }
}
