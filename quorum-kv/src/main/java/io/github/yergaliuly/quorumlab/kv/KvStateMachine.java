package io.github.yergaliuly.quorumlab.kv;

import io.github.yergaliuly.quorumlab.core.LogEntry;
import java.util.*;

/** Deterministic consumer. Only the Raft driver may supply durably committed entries. */
public final class KvStateMachine {
    private final int maxSessions;
    private final Map<String,KvImage.Cell> cells;
    private final Map<UUID,KvImage.Session> sessions;
    private long lastApplied;
    public KvStateMachine(int maxSessions) { this(maxSessions,KvImage.empty()); }
    public KvStateMachine(int maxSessions,KvImage image) {
        Objects.requireNonNull(image,"image");
        if(maxSessions<1 || image.sessions().size()>maxSessions)throw new IllegalArgumentException("Invalid session capacity");
        this.maxSessions=maxSessions; cells=new TreeMap<>(image.cells()); sessions=new TreeMap<>(image.sessions()); lastApplied=image.lastApplied();
    }
    public long lastApplied() { return lastApplied; }
    public KvImage image() { return new KvImage(lastApplied,cells,sessions); }
    public Optional<KvResult> apply(LogEntry entry) {
        Objects.requireNonNull(entry,"entry");
        if(entry.index()!=Math.incrementExact(lastApplied))throw new IllegalArgumentException("Apply must be contiguous and exactly once per runtime");
        if(entry.type()==LogEntry.Type.NO_OP) { lastApplied=entry.index(); return Optional.empty(); }
        KvCommand command=CommandCodec.decode(entry.command());
        KvResult result=execute(command,entry.index()); lastApplied=entry.index(); return Optional.of(result);
    }
    private KvResult execute(KvCommand command,long index) {
        if(command.operation()==KvCommand.Operation.GET) {
            var cell=cells.get(command.key());
            return cell==null || cell.deleted()?KvResult.of(KvResult.Code.KEY_NOT_FOUND,cell==null?0:cell.revision())
                    :new KvResult(KvResult.Code.OK,Optional.of(cell.value()),cell.revision());
        }
        var request=command.request().orElseThrow(); var previous=sessions.get(request.clientId());
        Bytes hash=CommandCodec.hash(command);
        if(previous!=null) {
            if(request.sequence()<previous.sequence())return KvResult.of(KvResult.Code.STALE_SEQUENCE,0);
            if(request.sequence()==previous.sequence())return previous.hash().equals(hash)?previous.result():KvResult.of(KvResult.Code.REQUEST_CONFLICT,0);
            // Subtraction avoids overflowing lastSeq+1 at Long.MAX_VALUE.
            if(request.sequence()-previous.sequence()!=1)return KvResult.of(KvResult.Code.OUT_OF_ORDER,0);
        } else {
            if(request.sequence()!=1)return KvResult.of(KvResult.Code.OUT_OF_ORDER,0);
            if(sessions.size()>=maxSessions)return KvResult.of(KvResult.Code.SESSION_LIMIT,0);
        }
        var cell=cells.get(command.key()); long revision=cell==null?0:cell.revision();
        KvResult result;
        if(command.operation()==KvCommand.Operation.CAS && command.expectedRevision()!=revision) {
            result=KvResult.of(KvResult.Code.CAS_MISMATCH,revision);
        } else if(command.operation()==KvCommand.Operation.DELETE && (cell==null || cell.deleted())) {
            result=KvResult.of(KvResult.Code.KEY_NOT_FOUND,revision);
        } else {
            boolean deleted=command.operation()==KvCommand.Operation.DELETE;
            cells.put(command.key(),new KvImage.Cell(deleted?Bytes.empty():command.value(),index,deleted));
            result=KvResult.of(KvResult.Code.OK,index);
        }
        sessions.put(request.clientId(),new KvImage.Session(request.sequence(),hash,result)); return result;
    }
}
