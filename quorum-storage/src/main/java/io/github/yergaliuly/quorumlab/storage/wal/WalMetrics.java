package io.github.yergaliuly.quorumlab.storage.wal;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;

/** Actual NIO WAL/checkpoint bytes and force calls; excludes snapshot/manifest/identity I/O and kernel metadata. */
public final class WalMetrics {
    public record Snapshot(long readBytes,long writtenBytes,LatencyHistogram.Snapshot fileForce,LatencyHistogram.Snapshot directoryForce) {}
    @FunctionalInterface interface IoAction {void run() throws IOException;}
    private final AtomicLong read=new AtomicLong(),written=new AtomicLong();
    private final LatencyHistogram fileForce=new LatencyHistogram(),directoryForce=new LatencyHistogram();
    void read(int bytes){if(bytes>0)read.addAndGet(bytes);}
    void written(int bytes){if(bytes>0)written.addAndGet(bytes);}
    void force(boolean directory,IoAction action) throws IOException {
        long start=System.nanoTime();boolean success=false;
        try{action.run();success=true;}finally{(directory?directoryForce:fileForce).record(System.nanoTime()-start,success);}
    }
    public Snapshot snapshot(){return new Snapshot(read.get(),written.get(),fileForce.snapshot(),directoryForce.snapshot());}
}
