package io.github.yergaliuly.quorumlab.storage.wal;

import java.util.*;

/** Bounded, cumulative distribution: bucket i has upper bound 2^i ns (last: Long.MAX_VALUE). */
public final class LatencyHistogram {
    public record Snapshot(long count,long failures,long totalNanos,long maxNanos,List<Long> buckets) {}
    private final long[] buckets=new long[64];
    private long count,failures,total,max;
    public synchronized void record(long nanos,boolean success) {
        if(nanos<0)throw new IllegalArgumentException("Negative duration");
        int bucket=nanos<=1?0:64-Long.numberOfLeadingZeros(nanos-1);
        buckets[bucket]++;count++;if(!success)failures++;total+=nanos;max=Math.max(max,nanos);
    }
    public synchronized Snapshot snapshot() {
        var copy=new ArrayList<Long>(64);for(long value:buckets)copy.add(value);
        return new Snapshot(count,failures,total,max,List.copyOf(copy));
    }
}
