package io.github.yergaliuly.quorumlab.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable snapshot boundary and contiguous suffix, using global Raft indexes throughout. */
public record RaftState(HardState hardState, List<LogEntry> log, Optional<SnapshotMetadata> snapshot) {
    public RaftState(HardState hardState,List<LogEntry> log) { this(hardState,log,Optional.empty()); }
    public RaftState {
        Objects.requireNonNull(hardState,"hardState");Objects.requireNonNull(snapshot,"snapshot");log=List.copyOf(log);
        var base=snapshot.map(SnapshotMetadata::lastIncluded).orElse(LogPosition.empty());
        long index=base.index(), term=base.term();
        if(term>hardState.currentTerm() || hardState.commitIndex()<index)throw new IllegalArgumentException("Snapshot exceeds term/commit");
        for (LogEntry entry:log) {
            index=Math.incrementExact(index);
            if (entry.index()!=index || entry.term()<term || entry.term()>hardState.currentTerm()) {
                throw new IllegalArgumentException("Invalid recovered log");
            }
            term=entry.term();
        }
        if(hardState.commitIndex()>index) throw new IllegalArgumentException("Commit exceeds log");
    }
    public static RaftState initial() { return new RaftState(HardState.initial(),List.of()); }
    public LogPosition base() { return snapshot.map(SnapshotMetadata::lastIncluded).orElse(LogPosition.empty()); }
    public LogPosition lastLogPosition() { return log.isEmpty()?base():new LogPosition(log.getLast().index(),log.getLast().term()); }
    public long lastLogIndex() { return lastLogPosition().index(); }
    public LogEntry entryAt(long index) {
        if(index<=base().index() || index>lastLogIndex())throw new IllegalArgumentException("Index outside retained log");
        return log.get(Math.toIntExact(index-base().index()-1));
    }
    public long termAt(long index) { return index==base().index()?base().term():entryAt(index).term(); }
}
