package io.github.yergaliuly.quorumlab.kv;

import java.util.*;

/** Immutable logical image. M6 supplies its durable file format and Raft snapshot boundary. */
public record KvImage(long lastApplied,Map<String,Cell> cells,Map<UUID,Session> sessions) {
    public record Cell(Bytes value,long revision,boolean deleted) {
        public Cell {
            Objects.requireNonNull(value,"value");
            if(revision<=0 || value.size()>KvCommand.MAX_VALUE_BYTES || (deleted && value.size()!=0))throw new IllegalArgumentException("Invalid cell");
        }
    }
    public record Session(long sequence,Bytes hash,KvResult result) {
        public Session {
            Objects.requireNonNull(hash,"hash"); Objects.requireNonNull(result,"result");
            if(sequence<=0 || hash.size()!=32 || !result.code().consumesSequence() || result.value().isPresent()
                    || (result.code()==KvResult.Code.OK && result.revision()==0))throw new IllegalArgumentException("Invalid session");
        }
    }
    public KvImage {
        if(lastApplied<0)throw new IllegalArgumentException("Negative applied index");
        cells=Collections.unmodifiableMap(new TreeMap<>(cells)); sessions=Collections.unmodifiableMap(new TreeMap<>(sessions));
        for(var entry:cells.entrySet()) {
            CommandCodec.keyBytes(entry.getKey());
            if(entry.getValue().revision()>lastApplied)throw new IllegalArgumentException("Cell exceeds applied index");
        }
        for(var session:sessions.values())if(session.sequence()>lastApplied || session.result().revision()>lastApplied) {
            throw new IllegalArgumentException("Session exceeds applied index");
        }
    }
    public static KvImage empty() { return new KvImage(0,Map.of(),Map.of()); }
}
