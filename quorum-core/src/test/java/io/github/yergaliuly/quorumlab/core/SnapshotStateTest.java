package io.github.yergaliuly.quorumlab.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotStateTest {
    final SnapshotMetadata snapshot=new SnapshotMetadata(new LogPosition(10,4),34,"0".repeat(64));
    @Test void recoveredSuffixKeepsGlobalIndexesAndSnapshotTerm() {
        var state=new RaftState(new HardState(5,Optional.empty(),12),List.of(entry(11,4),entry(12,5)),Optional.of(snapshot));
        assertEquals(new LogPosition(12,5),state.lastLogPosition());assertEquals(12,state.lastLogIndex());
        assertEquals(4,state.termAt(10));assertEquals(5,state.termAt(12));assertEquals(entry(11,4),state.entryAt(11));
        assertThrows(IllegalArgumentException.class,()->state.entryAt(10));assertThrows(IllegalArgumentException.class,()->state.termAt(9));
    }
    @Test void emptySuffixStillHasItsIncludedPosition() {
        var state=new RaftState(new HardState(5,Optional.empty(),10),List.of(),Optional.of(snapshot));
        assertEquals(snapshot.lastIncluded(),state.lastLogPosition());assertEquals(10,state.lastLogIndex());
        assertEquals(0,RaftState.initial().termAt(0));assertEquals(LogPosition.empty(),RaftState.initial().lastLogPosition());
    }
    @Test void rejectsCommitBeforeSnapshotMissingSuffixAndDecreasingTerms() {
        assertThrows(IllegalArgumentException.class,()->new RaftState(new HardState(5,Optional.empty(),9),List.of(),Optional.of(snapshot)));
        assertThrows(IllegalArgumentException.class,()->new RaftState(new HardState(5,Optional.empty(),11),List.of(),Optional.of(snapshot)));
        assertThrows(IllegalArgumentException.class,()->new RaftState(new HardState(3,Optional.empty(),10),List.of(),Optional.of(snapshot)));
        assertThrows(IllegalArgumentException.class,()->new RaftState(new HardState(5,Optional.empty(),10),List.of(entry(12,5)),Optional.of(snapshot)));
        assertThrows(IllegalArgumentException.class,()->new RaftState(new HardState(5,Optional.empty(),10),List.of(entry(11,3)),Optional.of(snapshot)));
    }
    @Test void descriptorBoundsAndCanonicalHashAreValidated() {
        assertThrows(IllegalArgumentException.class,()->new SnapshotMetadata(LogPosition.empty(),34,"0".repeat(64)));
        assertThrows(IllegalArgumentException.class,()->new SnapshotMetadata(new LogPosition(1,1),0,"0".repeat(64)));
        assertThrows(IllegalArgumentException.class,()->new SnapshotMetadata(new LogPosition(1,1),SnapshotMetadata.MAX_BYTES+1,"0".repeat(64)));
        assertThrows(IllegalArgumentException.class,()->new SnapshotMetadata(new LogPosition(1,1),34,"z".repeat(64)));
    }
    private static LogEntry entry(long index,long term) { return new LogEntry(index,term,LogEntry.Type.NO_OP,new byte[0]); }
}
