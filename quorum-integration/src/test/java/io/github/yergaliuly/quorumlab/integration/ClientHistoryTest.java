package io.github.yergaliuly.quorumlab.integration;

import io.github.yergaliuly.quorumlab.checker.*;
import io.github.yergaliuly.quorumlab.integration.lab.ClientHistory;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientHistoryTest {
    @Test void overlappingCallsAndUnknownTimeoutKeepActualObservationOrder() throws Exception {
        var history=new ClientHistory(20);var get=KvCommand.get("x");
        long slow=history.begin(get),fast=history.begin(get);
        var missing=KvResult.of(KvResult.Code.KEY_NOT_FOUND,0);history.complete(fast,missing);
        assertThrows(IOException.class,()->history.attempt(get,ignored->{throw new IOException("deadline");}));
        history.complete(slow,missing);
        var captured=ExternalHistoryCodec.decode(ExternalHistoryCodec.encode(history.snapshot()));
        assertEquals(1,captured.operations().get(0).invokedAt());assertEquals(5,captured.operations().get(0).completedAt().orElseThrow());
        assertEquals(2,captured.operations().get(1).invokedAt());assertEquals(3,captured.operations().get(1).completedAt().orElseThrow());
        assertEquals(4,captured.operations().get(2).invokedAt());assertTrue(captured.operations().get(2).completedAt().isEmpty());
        history.begin(get);assertEquals(3,captured.operations().size(),"Saved history is immutable");
        assertThrows(IllegalStateException.class,()->history.complete(fast,missing));
    }
}
