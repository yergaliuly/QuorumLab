package io.github.yergaliuly.quorumlab.bench;

import java.util.*;

public record BenchReport(long durationNanos,long reads,long writes,double readsPerSecond,double writesPerSecond,long retries,long unknown,long rejected,long drainedSuccesses,long medianNanos,long p95Nanos,long p99Nanos) {
    public static BenchReport summarize(List<OperationSample> rows,long start,long end) {
        if(end<=start)throw new IllegalArgumentException("Empty measurement window");
        long reads=0,writes=0,retries=0,unknown=0,rejected=0,drained=0;var latencies=new ArrayList<Long>();
        for(var row:rows)if(row.phase().equals("MEASURE") && row.startedNanos()>=start && row.startedNanos()<end) {
            retries+=Math.max(0,row.attempts()-1);
            if(row.outcome().equals("UNKNOWN")){unknown++;continue;}
            if(!row.outcome().equals("OK")){rejected++;continue;}
            latencies.add(row.latencyNanos());
            if(row.endedNanos()>=end){drained++;continue;}
            if(row.operation().equals("GET"))reads++;else writes++;
        }
        double seconds=(end-start)/1_000_000_000.0;
        return new BenchReport(end-start,reads,writes,reads/seconds,writes/seconds,retries,unknown,rejected,drained,quantile(latencies,.5),quantile(latencies,.95),quantile(latencies,.99));
    }
    public static long quantile(List<Long> values,double fraction) {
        if(!Double.isFinite(fraction) || fraction<=0 || fraction>1)throw new IllegalArgumentException("Invalid quantile");
        if(values.isEmpty())return -1;var sorted=new ArrayList<>(values);sorted.sort(Long::compareTo);
        return sorted.get((int)Math.ceil(fraction*sorted.size())-1);
    }
}
