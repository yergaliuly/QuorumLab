package io.github.yergaliuly.quorumlab.simulator;

import java.util.Objects;

/** Payload is frozen canonical JSON. order=-1 denotes an external action, not a queue delivery. */
public record TraceEntry(long sequence,long timeNanos,long order,String kind,String node,String payload) {
    public TraceEntry {
        if(sequence<0 || timeNanos<0 || order< -1)throw new IllegalArgumentException("Invalid trace position");
        Objects.requireNonNull(kind);Objects.requireNonNull(node);Objects.requireNonNull(payload);
    }
}
