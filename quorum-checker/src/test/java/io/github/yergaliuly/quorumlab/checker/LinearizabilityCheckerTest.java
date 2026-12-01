package io.github.yergaliuly.quorumlab.checker;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class LinearizabilityCheckerTest {
    static final UUID A=new UUID(0,1),B=new UUID(0,2);
    static Bytes value(int v) { return Bytes.copyOf(new byte[]{(byte)v}); }
    static KvResult ok(long revision) { return KvResult.of(KvResult.Code.OK,revision); }
    static KvResult read(int value,long revision) { return new KvResult(KvResult.Code.OK,Optional.of(value(value)),revision); }
    static HistoryOperation op(long id,long start,long end,KvCommand command,KvResult result) { return HistoryOperation.completed(id,start,end,command,result); }
    static LinearizabilityChecker.Result check(HistoryOperation... operations) { return new LinearizabilityChecker(10,100000).check(List.of(operations)); }
    @Test void sequentialWriteThenReadIsLinearizable() {
        var result=check(op(1,1,2,KvCommand.put(A,1,"x",value(7)),ok(8)),op(2,3,4,KvCommand.get("x"),read(7,8)));
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,result.verdict()); assertEquals(List.of(1L,2L),result.order());
    }
    @Test void staleReadAfterCompletedWriteIsViolation() {
        assertEquals(LinearizabilityChecker.Verdict.VIOLATION,check(op(1,1,2,KvCommand.put(A,1,"x",value(7)),ok(8)),
                op(2,3,4,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0))).verdict());
    }
    @Test void overlappingReadMayObserveBeforeOrAfterWrite() {
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,check(op(1,1,4,KvCommand.put(A,1,"x",value(7)),ok(8)),
                op(2,2,3,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0))).verdict());
    }
    @Test void unknownWriteMayTakeEffectOrBeOmitted() {
        var unknown=HistoryOperation.pending(1,1,KvCommand.put(A,1,"x",value(7)));
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,check(unknown,op(2,3,4,KvCommand.get("x"),read(7,42))).verdict());
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,check(unknown,op(2,3,4,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0))).verdict());
    }
    @Test void retryUsesCachedResultAndDoesNotOverwriteAnotherClientsValue() {
        var put=KvCommand.put(A,1,"x",value(7));
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,check(op(1,1,2,put,ok(2)),op(2,3,4,KvCommand.put(B,1,"x",value(9)),ok(3)),
                op(3,5,6,put,ok(2)),op(4,7,8,KvCommand.get("x"),read(9,3))).verdict());
        assertEquals(LinearizabilityChecker.Verdict.VIOLATION,check(op(1,1,2,put,ok(2)),op(2,3,4,put,ok(3))).verdict());
    }
    @Test void tombstoneAndCasMismatchRemainObservable() {
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,check(op(1,1,2,KvCommand.put(A,1,"x",value(7)),ok(1)),
                op(2,3,4,KvCommand.delete(A,2,"x"),ok(3)),op(3,5,6,KvCommand.cas(A,3,"x",0,value(7)),KvResult.of(KvResult.Code.CAS_MISMATCH,3)),
                op(4,7,8,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,3))).verdict());
    }
    @Test void revisionsCannotDecreaseOrBeReusedAcrossDifferentMutations() {
        assertEquals(LinearizabilityChecker.Verdict.VIOLATION,check(op(1,1,2,KvCommand.put(A,1,"x",value(1)),ok(9)),
                op(2,3,4,KvCommand.put(A,2,"y",value(2)),ok(8))).verdict());
    }
    @Test void exhaustedSearchIsInconclusiveNeverSuccessOrViolation() {
        var result=new LinearizabilityChecker(3,1).check(List.of(op(1,1,2,KvCommand.put(A,1,"x",value(1)),ok(1))));
        assertEquals(LinearizabilityChecker.Verdict.INCONCLUSIVE,result.verdict());
        var large=new ArrayList<HistoryOperation>(); for(int i=0;i<19;i++)large.add(HistoryOperation.pending(i,i,KvCommand.get("x")));
        assertEquals(LinearizabilityChecker.Verdict.INCONCLUSIVE,new LinearizabilityChecker(3,10).check(large).verdict());
    }
    @Test void rejectsBrokenIntervalsAndDuplicateOperationIds() {
        assertThrows(IllegalArgumentException.class,()->op(1,3,2,KvCommand.get("x"),read(1,1)));
        var one=op(1,1,2,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0));
        assertThrows(IllegalArgumentException.class,()->check(one,one));
    }
}
