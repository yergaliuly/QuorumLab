package io.github.yergaliuly.quorumlab.checker;

import io.github.yergaliuly.quorumlab.kv.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExternalHistoryCodecTest {
    static final UUID CLIENT=new UUID(1,2);
    static final KvCommand PUT=KvCommand.put(CLIENT,1,"ключ",Bytes.copyOf(new byte[]{0,1,(byte)255}));
    static ExternalHistory history(){return new ExternalHistory(1,20,List.of(HistoryOperation.pending(1,1,PUT),
            HistoryOperation.completed(2,2,3,KvCommand.get("ключ"),new KvResult(KvResult.Code.OK,Optional.of(PUT.value()),7))));}
    static String json(){return new String(ExternalHistoryCodec.encode(history()),StandardCharsets.UTF_8);}
    @Test void preservesUnknownIntervalsAndFullBytesWithoutJavaClassNames() {
        var decoded=ExternalHistoryCodec.decode(ExternalHistoryCodec.encode(history()));assertEquals(history(),decoded);
        assertTrue(decoded.operations().getFirst().completedAt().isEmpty());assertTrue(decoded.operations().getFirst().result().isEmpty());
        assertTrue(json().contains("AAH/"));assertFalse(json().contains("_type"));
        assertArrayEquals(ExternalHistoryCodec.encode(decoded),ExternalHistoryCodec.encode(history()));
    }
    @Test void duplicateIdsAndAmbiguousLogicalEventPositionsAreRejected() {
        var operation=HistoryOperation.pending(1,1,PUT);
        assertThrows(IllegalArgumentException.class,()->new ExternalHistory(1,20,List.of(operation,operation)));
        assertThrows(IllegalArgumentException.class,()->new ExternalHistory(1,20,List.of(operation,HistoryOperation.pending(2,1,PUT))));
        assertThrows(IllegalArgumentException.class,()->new ExternalHistory(1,20,List.of(HistoryOperation.completed(1,1,1,PUT,KvResult.of(KvResult.Code.OK,2)))));
        assertThrows(IllegalArgumentException.class,()->new ExternalHistory(1,20,List.of(HistoryOperation.pending(1,Long.MAX_VALUE,PUT))));
    }
    @Test void malformedUnknownAndTrailingFieldsCannotAcquireDefaults() {
        for(String invalid:List.of("{}","null",json()+" {}",json().replace("\"schema\":1","\"schema\":2"),
                json().replace("\"schema\":1","\"schema\":1,\"schema\":1"),json().replace("\"call\":1","\"call\":1.5"),
                json().replace("\"return\":null","\"return\":4"),json().replace("\"result\":null","\"result\":{}"),
                json().replace("\"maxSessions\":20","\"maxSessions\":20,\"extra\":true"))) {
            assertThrows(IllegalArgumentException.class,()->ExternalHistoryCodec.decode(invalid.getBytes(StandardCharsets.UTF_8)),invalid);
        }
    }
    @Test void keyValueAndRequestValidationMatchesPublicContract() {
        for(String invalid:List.of(json().replace("AAH/","bad!"),json().replace("\"sequence\":1","\"sequence\":0"),
                json().replace(CLIENT.toString(),"1-2-3-4-5"),json().replace("\"key\":\"ключ\"","\"key\":\"\""))) {
            assertThrows(IllegalArgumentException.class,()->ExternalHistoryCodec.decode(invalid.getBytes(StandardCharsets.UTF_8)));
        }
    }
    @Test void zeroByteValueAndAbsentValueStayDistinct() {
        var command=KvCommand.put(CLIENT,1,"x",Bytes.empty());
        var operations=List.of(HistoryOperation.completed(1,1,2,command,KvResult.of(KvResult.Code.OK,2)),
                HistoryOperation.completed(2,3,4,KvCommand.get("x"),new KvResult(KvResult.Code.OK,Optional.of(Bytes.empty()),2)));
        var value=new ExternalHistory(1,20,operations);assertEquals(value,ExternalHistoryCodec.decode(ExternalHistoryCodec.encode(value)));
        assertFalse(value.operations().getFirst().result().orElseThrow().value().isPresent());assertTrue(value.operations().getLast().result().orElseThrow().value().isPresent());
    }
    @Test void resultSemanticViolationRemainsCheckableRatherThanRewritten() {
        var value=new ExternalHistory(1,20,List.of(HistoryOperation.completed(1,1,2,PUT,KvResult.of(KvResult.Code.OK,2)),
                HistoryOperation.completed(2,3,4,KvCommand.get("ключ"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0))));
        var decoded=ExternalHistoryCodec.decode(ExternalHistoryCodec.encode(value));
        assertEquals(LinearizabilityChecker.Verdict.VIOLATION,new LinearizabilityChecker(20,10000).check(decoded.operations()).verdict());
    }
}
