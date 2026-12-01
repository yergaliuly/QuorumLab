package io.github.yergaliuly.quorumlab.kv;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.core.LogEntry;
import java.util.*;
import org.junit.jupiter.api.Test;

class KvStateMachineTest {
    static final UUID A=new UUID(0,1), B=new UUID(0,2);
    static Bytes bytes(int value) { return Bytes.copyOf(new byte[]{(byte)value}); }
    static KvResult apply(KvStateMachine state,KvCommand command) {
        return state.apply(new LogEntry(state.lastApplied()+1,1,LogEntry.Type.COMMAND,CommandCodec.encode(command))).orElseThrow();
    }
    @Test void putGetAndSameValuePutHaveLogIndexRevisions() {
        var state=new KvStateMachine(3);
        assertEquals(KvResult.Code.KEY_NOT_FOUND,apply(state,KvCommand.get("x")).code());
        assertEquals(2,apply(state,KvCommand.put(A,1,"x",bytes(7))).revision());
        var read=apply(state,KvCommand.get("x")); assertEquals(bytes(7),read.value().orElseThrow()); assertEquals(2,read.revision());
        assertEquals(4,apply(state,KvCommand.put(A,2,"x",bytes(7))).revision());
    }
    @Test void deletionRetainsRevisionAndPreventsAba() {
        var state=new KvStateMachine(3); apply(state,KvCommand.put(A,1,"x",bytes(7)));
        assertEquals(2,apply(state,KvCommand.delete(A,2,"x")).revision());
        var missing=apply(state,KvCommand.get("x")); assertEquals(KvResult.Code.KEY_NOT_FOUND,missing.code()); assertEquals(2,missing.revision());
        assertEquals(KvResult.Code.CAS_MISMATCH,apply(state,KvCommand.cas(A,3,"x",0,bytes(7))).code());
        assertEquals(5,apply(state,KvCommand.cas(A,4,"x",2,bytes(7))).revision());
        assertEquals(KvResult.Code.CAS_MISMATCH,apply(state,KvCommand.cas(A,5,"x",1,bytes(9))).code());
        assertEquals(bytes(7),apply(state,KvCommand.get("x")).value().orElseThrow());
    }
    @Test void casCanCreateNeverSeenKeyAtRevisionZero() {
        var state=new KvStateMachine(1); assertEquals(1,apply(state,KvCommand.cas(A,1,"x",0,bytes(1))).revision());
    }
    @Test void missingDeleteConsumesSequenceWithoutCreatingTombstone() {
        var state=new KvStateMachine(1); var command=KvCommand.delete(A,1,"x");
        var first=apply(state,command); assertEquals(KvResult.Code.KEY_NOT_FOUND,first.code()); assertEquals(0,first.revision());
        assertTrue(state.image().cells().isEmpty()); assertEquals(first,apply(state,command));
        assertEquals(3,apply(state,KvCommand.put(A,2,"x",bytes(2))).revision());
    }
    @Test void duplicateReturnsOriginalResultEvenAfterOtherClientsChangeKey() {
        var state=new KvStateMachine(3); var command=KvCommand.put(A,1,"x",bytes(1)); var saved=apply(state,command);
        apply(state,KvCommand.put(B,1,"x",bytes(2)));
        assertEquals(saved,apply(state,command)); assertEquals(bytes(2),apply(state,KvCommand.get("x")).value().orElseThrow());
        assertEquals(1,state.image().sessions().get(A).sequence());
    }
    @Test void failedCasIsCachedAndCannotSucceedOnRetry() {
        var state=new KvStateMachine(3); apply(state,KvCommand.put(B,1,"x",bytes(1)));
        var command=KvCommand.cas(A,1,"x",3,bytes(9)); var mismatch=apply(state,command);
        assertEquals(KvResult.Code.CAS_MISMATCH,mismatch.code());
        apply(state,KvCommand.put(B,2,"x",bytes(2))); assertEquals(mismatch,apply(state,command));
        assertEquals(bytes(2),apply(state,KvCommand.get("x")).value().orElseThrow());
    }
    @Test void conflictStaleAndGapDoNotConsumeSequence() {
        var state=new KvStateMachine(3);
        assertEquals(KvResult.Code.OUT_OF_ORDER,apply(state,KvCommand.put(A,2,"x",bytes(1))).code());
        assertTrue(state.image().sessions().isEmpty());
        apply(state,KvCommand.put(A,1,"x",bytes(1)));
        assertEquals(KvResult.Code.REQUEST_CONFLICT,apply(state,KvCommand.put(A,1,"x",bytes(2))).code());
        assertEquals(KvResult.Code.OUT_OF_ORDER,apply(state,KvCommand.put(A,3,"x",bytes(2))).code());
        assertEquals(5,apply(state,KvCommand.put(A,2,"x",bytes(2))).revision());
        assertEquals(KvResult.Code.STALE_SEQUENCE,apply(state,KvCommand.put(A,1,"x",bytes(1))).code());
        assertEquals(2,state.image().sessions().get(A).sequence());
    }
    @Test void sessionLimitIsDeterministicAndExistingSessionsStillWork() {
        var state=new KvStateMachine(1); apply(state,KvCommand.put(A,1,"x",bytes(1)));
        assertEquals(KvResult.Code.SESSION_LIMIT,apply(state,KvCommand.put(B,1,"x",bytes(2))).code());
        assertEquals(3,apply(state,KvCommand.put(A,2,"x",bytes(3))).revision());
        assertEquals(bytes(3),apply(state,KvCommand.get("x")).value().orElseThrow());
        assertEquals(1,state.image().sessions().size());
    }
    @Test void noopAdvancesAppliedAndGapsOrDuplicatesAreRejected() {
        var state=new KvStateMachine(1); var noop=new LogEntry(1,1,LogEntry.Type.NO_OP,new byte[0]);
        assertTrue(state.apply(noop).isEmpty()); assertEquals(1,state.lastApplied());
        assertThrows(IllegalArgumentException.class,()->state.apply(noop));
        assertThrows(IllegalArgumentException.class,()->state.apply(new LogEntry(3,1,LogEntry.Type.NO_OP,new byte[0])));
        assertEquals(1,state.lastApplied());
    }
    @Test void imageRestoreRetainsTombstonesAndCachedResults() {
        var original=new KvStateMachine(3); apply(original,KvCommand.put(A,1,"x",bytes(1)));
        var deleted=KvCommand.delete(A,2,"x"); var result=apply(original,deleted);
        var image=original.image(); var restored=new KvStateMachine(3,image);
        assertEquals(image,restored.image()); assertEquals(result,apply(restored,deleted));
        assertEquals(2,apply(restored,KvCommand.get("x")).revision());
        assertThrows(UnsupportedOperationException.class,()->image.cells().clear());
        assertThrows(UnsupportedOperationException.class,()->image.sessions().clear());
        assertEquals(2,original.lastApplied());
    }
    @Test void corruptCommandDoesNotAdvanceState() {
        var state=new KvStateMachine(1);
        assertThrows(IllegalArgumentException.class,()->state.apply(new LogEntry(1,1,LogEntry.Type.COMMAND,new byte[]{1,2})));
        assertEquals(0,state.lastApplied()); assertTrue(state.image().cells().isEmpty());
    }
    @Test void restoreRejectsImpossibleCachedMutationResultAndFutureRevisions() {
        Bytes hash=CommandCodec.hash(KvCommand.put(A,1,"x",bytes(1)));
        assertThrows(IllegalArgumentException.class,()->new KvImage.Session(1,hash,KvResult.of(KvResult.Code.OK,0)));
        assertThrows(IllegalArgumentException.class,()->new KvImage.Session(1,hash,new KvResult(KvResult.Code.OK,Optional.of(bytes(1)),1)));
        assertThrows(IllegalArgumentException.class,()->new KvImage(1,Map.of("x",new KvImage.Cell(bytes(1),2,false)),Map.of()));
        assertThrows(IllegalArgumentException.class,()->new KvImage(1,Map.of(),Map.of(A,new KvImage.Session(2,hash,KvResult.of(KvResult.Code.KEY_NOT_FOUND,0)))));
    }
}
