package io.github.yergaliuly.quorumlab.bench;

/** nanoTime values are local monotonic observations; no subtraction across different JVMs. */
public record OperationSample(long id,int client,String phase,String operation,long startedNanos,long endedNanos,int attempts,String outcome,String code,long revision,String endpoint) {
    public long latencyNanos(){return endedNanos-startedNanos;}
}
