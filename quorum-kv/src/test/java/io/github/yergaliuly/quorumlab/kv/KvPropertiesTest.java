package io.github.yergaliuly.quorumlab.kv;

import static org.junit.jupiter.api.Assertions.*;
import io.github.yergaliuly.quorumlab.core.LogEntry;
import net.jqwik.api.*;
import java.util.*;

class KvPropertiesTest {
    private static final UUID CLIENT=new UUID(1,1);
    @Provide Arbitrary<List<Integer>> scripts() { return Arbitraries.integers().between(0,10000).list().ofMinSize(1).ofMaxSize(80); }

    @Property(tries=500,seed="20261201")
    void generatedMutationsMatchIndependentMapAndReplay(@ForAll("scripts") List<Integer> script) {
        var machine=new KvStateMachine(2); var reference=new HashMap<String,ReferenceCell>();
        var log=new ArrayList<LogEntry>(); long seq=0; KvCommand lastCommand=null; KvResult lastResult=null;
        for(int choice:script) {
            long index=log.size()+1L; String key="k"+(choice%5);
            if(choice%11==0) {
                var noop=new LogEntry(index,1,LogEntry.Type.NO_OP,new byte[0]); log.add(noop); assertTrue(machine.apply(noop).isEmpty()); continue;
            }
            KvCommand command; KvResult expected; var old=reference.get(key); long oldRevision=old==null?0:old.revision();
            if(choice%7==0 && lastCommand!=null) { command=lastCommand; expected=lastResult; }
            else if(choice%4==0) {
                command=KvCommand.get(key);
                expected=old==null || old.deleted()?KvResult.of(KvResult.Code.KEY_NOT_FOUND,oldRevision)
                        :new KvResult(KvResult.Code.OK,Optional.of(old.value()),oldRevision);
            } else {
                var value=Bytes.copyOf(new byte[]{(byte)choice}); seq++;
                if(choice%4==1)command=KvCommand.put(CLIENT,seq,key,value);
                else if(choice%4==2)command=KvCommand.delete(CLIENT,seq,key);
                else command=KvCommand.cas(CLIENT,seq,key,((choice/4)%2==0)?oldRevision:(choice/10)%index,value);
                boolean deletion=command.operation()==KvCommand.Operation.DELETE;
                if(command.operation()==KvCommand.Operation.CAS && command.expectedRevision()!=oldRevision) {
                    expected=KvResult.of(KvResult.Code.CAS_MISMATCH,oldRevision);
                } else if(deletion && (old==null || old.deleted()))expected=KvResult.of(KvResult.Code.KEY_NOT_FOUND,oldRevision);
                else {
                    reference.put(key,new ReferenceCell(deletion?Bytes.empty():value,index,deletion)); expected=KvResult.of(KvResult.Code.OK,index);
                }
                lastCommand=command; lastResult=expected;
            }
            assertEquals(command,CommandCodec.decode(CommandCodec.encode(command)));
            var entry=new LogEntry(index,1,LogEntry.Type.COMMAND,CommandCodec.encode(command)); log.add(entry);
            assertEquals(expected,machine.apply(entry).orElseThrow(),"index="+index+" command="+command);
        }
        var replay=new KvStateMachine(2); for(var entry:log)replay.apply(entry);
        assertEquals(machine.image(),replay.image());
        assertEquals(reference.size(),machine.image().cells().size());
        reference.forEach((key,cell)->assertEquals(new KvImage.Cell(cell.value(),cell.revision(),cell.deleted()),machine.image().cells().get(key)));
    }
    private record ReferenceCell(Bytes value,long revision,boolean deleted) { }
}
