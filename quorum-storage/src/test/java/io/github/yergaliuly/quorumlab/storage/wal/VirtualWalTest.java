package io.github.yergaliuly.quorumlab.storage.wal;

import io.github.yergaliuly.quorumlab.core.*;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VirtualWalTest {
    final OperationId id=new OperationId(1,1);
    final NodeId voter=new NodeId("a");
    Effect.PersistBatch batch(){return new Effect.PersistBatch(id,new HardState(2,Optional.of(voter),1),0,List.of(new LogEntry(1,2,LogEntry.Type.COMMAND,new byte[]{7})));}
    RaftState expected(){return new RaftState(batch().state(),batch().entries());}
    @Test void bufferedBytesDisappearOnCrash()throws Exception {
        var disk=new VirtualWal(RaftState.initial());long before=disk.checkpointBytes();disk.begin(batch());disk.write(id,Integer.MAX_VALUE);
        assertTrue(disk.bufferedBytes()>before);assertEquals(before,disk.forcedBytes());assertEquals(RaftState.initial(),disk.state());
        assertEquals(RaftState.initial(),disk.recover());assertEquals(before,disk.bufferedBytes());
    }
    @Test void forcedTailWithoutPublishedCheckpointIsIgnored()throws Exception {
        var disk=new VirtualWal(RaftState.initial());disk.begin(batch());disk.write(id,Integer.MAX_VALUE);disk.force(id);
        assertTrue(disk.forcedBytes()>disk.checkpointBytes());assertEquals(RaftState.initial(),disk.state());
        assertEquals(RaftState.initial(),disk.recover());assertEquals(disk.checkpointBytes(),disk.forcedBytes());
    }
    @Test void publishedBatchSurvivesLostCompletionAndFreshReplay()throws Exception {
        var disk=new VirtualWal(RaftState.initial());disk.begin(batch());disk.write(id,Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class,()->disk.publish(id));disk.force(id);disk.publish(id);
        assertEquals(expected(),disk.state());assertEquals(disk.bufferedBytes(),disk.checkpointBytes());assertEquals(expected(),disk.recover());
    }
    @Test void partialForcedRecordNeverBecomesAcknowledged()throws Exception {
        var disk=new VirtualWal(RaftState.initial());disk.begin(batch());disk.write(id,7);disk.force(id);
        assertEquals(7,disk.forcedBytes()-disk.checkpointBytes());assertThrows(IllegalStateException.class,()->disk.publish(id));
        assertEquals(RaftState.initial(),disk.recover());disk.begin(batch());disk.write(id,Integer.MAX_VALUE);disk.force(id);disk.publish(id);assertEquals(expected(),disk.recover());
    }
    @Test void corruptPublishedPrefixFailsClosedInsteadOfFallingBack()throws Exception {
        var disk=new VirtualWal(RaftState.initial());disk.begin(batch());disk.write(id,Integer.MAX_VALUE);disk.force(id);disk.publish(id);
        disk.corruptForcedByte(Math.toIntExact(disk.checkpointBytes()-1),(byte)1);
        assertThrows(IOException.class,disk::recover);assertThrows(IllegalStateException.class,disk::state);
    }
    @Test void corruptUnpublishedTailDoesNotDamageCommittedPrefix()throws Exception {
        var disk=new VirtualWal(expected());long checkpoint=disk.checkpointBytes();
        var next=new Effect.PersistBatch(id,new HardState(3,Optional.empty(),1));disk.begin(next);disk.write(id,12);disk.force(id);
        disk.corruptForcedByte((int)checkpoint,(byte)127);assertEquals(expected(),disk.recover());assertEquals(checkpoint,disk.forcedBytes());
    }
    @Test void snapshotBoundarySurvivesReplayAndGlobalSuffixRepair()throws Exception {
        var metadata=new SnapshotMetadata(new LogPosition(100,3),100,"a".repeat(64));
        var recovered=new RaftState(new HardState(4,Optional.of(voter),100),List.of(new LogEntry(101,3,LogEntry.Type.NO_OP,new byte[0])),Optional.of(metadata));
        var disk=new VirtualWal(recovered);assertEquals(recovered,disk.recover());
        var repair=new Effect.PersistBatch(id,new HardState(4,Optional.of(voter),101),101,List.of(new LogEntry(101,4,LogEntry.Type.NO_OP,new byte[0])));
        disk.begin(repair);disk.write(id,Integer.MAX_VALUE);disk.force(id);disk.publish(id);
        assertEquals(metadata,disk.recover().snapshot().orElseThrow());assertEquals(4,disk.state().entryAt(101).term());assertEquals(101,disk.state().hardState().commitIndex());
    }
    @Test void invalidTransitionAndOldOperationIdsCannotChangeStableBytes()throws Exception {
        var disk=new VirtualWal(expected());long checkpoint=disk.checkpointBytes();
        assertThrows(IllegalArgumentException.class,()->disk.begin(new Effect.PersistBatch(id,new HardState(2,Optional.empty(),1))));
        disk.begin(new Effect.PersistBatch(id,new HardState(3,Optional.empty(),1)));
        assertThrows(IllegalStateException.class,()->disk.begin(batch()));assertThrows(IllegalStateException.class,()->disk.force(new OperationId(99,1)));
        assertThrows(IllegalArgumentException.class,()->disk.write(id,0));assertEquals(checkpoint,disk.checkpointBytes());assertEquals(expected(),disk.recover());
    }
}
