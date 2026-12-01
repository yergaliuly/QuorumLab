package io.github.yergaliuly.quorumlab.simulator;

import java.util.*;

/** Bounded in-memory trace; exhaustion is explicit and leaves the complete prefix available. */
public final class TraceRecorder {
    private final int limit;
    private final List<TraceEntry> entries=new ArrayList<>();
    private long characters;
    public TraceRecorder(int limit){if(limit<1)throw new IllegalArgumentException("Positive trace budget required");this.limit=limit;}
    public void add(long time,long order,String kind,String node,Object payload) {
        if(entries.size()>=limit)throw new IllegalStateException("Trace event budget exhausted: "+limit);
        String frozen=CanonicalTrace.json(payload);
        if(characters+frozen.length()>32L*1024*1024)throw new IllegalStateException("Trace payload budget exhausted");
        entries.add(new TraceEntry(entries.size(),time,order,kind,node,frozen));characters+=frozen.length();
    }
    public List<TraceEntry> entries(){return List.copyOf(entries);}
}
