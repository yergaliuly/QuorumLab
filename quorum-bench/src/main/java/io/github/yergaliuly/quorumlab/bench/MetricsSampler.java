package io.github.yergaliuly.quorumlab.bench;

import com.fasterxml.jackson.databind.*;
import io.github.yergaliuly.quorumlab.integration.lab.ProxiedCluster;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Retains raw observations, including unavailable nodes. Sampled deltas are not kernel wire/disk counters. */
final class MetricsSampler implements AutoCloseable {
    record Observation(long nanoTime,int node,JsonNode status,String error) {}
    private static final ObjectMapper JSON=new ObjectMapper();
    private final List<Observation> samples=new ArrayList<>();
    private final ProxiedCluster cluster;
    private final BufferedWriter output;
    private final Thread thread;
    private volatile boolean running=true;
    private volatile Throwable failure;
    MetricsSampler(ProxiedCluster cluster,Path file) throws IOException {
        this.cluster=cluster;output=Files.newBufferedWriter(file,StandardOpenOption.CREATE_NEW);
        thread=Thread.ofPlatform().name("benchmark-metrics").start(()->{
            try{while(running){sample();Thread.sleep(200);}}
            catch(InterruptedException ignored){Thread.currentThread().interrupt();}
            catch(Throwable error){failure=error;}
        });
    }
    private void sample() throws IOException {
        for(int node=0;node<3;node++) {
            JsonNode status=null;String error="";
            try{status=cluster.status(node);}catch(Exception unavailable){error=unavailable.getClass().getSimpleName()+": "+unavailable.getMessage();}
            var row=new Observation(System.nanoTime(),node,status,error);
            synchronized(samples){samples.add(row);}output.write(JSON.writeValueAsString(row));output.newLine();
        }
        output.flush();
    }
    List<Observation> observations(){synchronized(samples){return List.copyOf(samples);}}
    Map<String,Object> summarize(long start,long end,long successes) {
        long cpu=0,rpc=0,wal=0,maxQueue=0,maxRss=0;long[] fileForce=new long[64],dirForce=new long[64],persist=new long[64];
        var rows=observations();var perNode=new ArrayList<Map<String,Object>>();
        for(int node=0;node<3;node++) {
            Observation first=null,last=null;long rss=0;
            for(var row:rows)if(row.node()==node && row.status()!=null && row.nanoTime()<=end) {
                if(first==null || row.nanoTime()<=start)first=row;
                last=row;
                if(row.nanoTime()>=start){maxQueue=Math.max(maxQueue,row.status().path("queueDepth").asLong());rss=Math.max(rss,row.status().path("process").path("rssBytes").asLong());}
            }
            if(first==null || last==null)continue;
            long nodeCpu=delta(first,last,"/process/cpuNanos"),nodeWal=delta(first,last,"/walIo/writtenBytes"),nodeRpc=delta(first,last,"/rpcSentPayloadBytes");
            cpu+=nodeCpu;wal+=nodeWal;rpc+=nodeRpc;maxRss+=rss;
            histogramDelta(first,last,"/walIo/fileForce/buckets",fileForce);histogramDelta(first,last,"/walIo/directoryForce/buckets",dirForce);histogramDelta(first,last,"/walPersistLatency/buckets",persist);
            perNode.add(Map.of("node",node,"cpuNanos",nodeCpu,"maxRssBytes",rss,"sampleSpanNanos",last.nanoTime()-first.nanoTime()));
        }
        var report=new LinkedHashMap<String,Object>();report.put("scope","Sampled cumulative NIO WAL/checkpoint and serialized protobuf attempts; excludes snapshot/identity/manifest bytes, kernel metadata, framing/retransmissions; killed-node final gap may be unobserved");
        report.put("samples",rows.size());report.put("maxQueueDepth",maxQueue);report.put("sumMaxRssBytes",maxRss);report.put("perNode",perNode);
        report.put("cpuNanos",cpu);report.put("cpuPercentOfOneCore",100.0*cpu/(end-start));report.put("walWrittenBytes",wal);report.put("rpcSentPayloadBytes",rpc);
        report.put("walBytesPerWindowSuccess",successes==0?-1.0:(double)wal/successes);report.put("rpcPayloadBytesPerWindowSuccess",successes==0?-1.0:(double)rpc/successes);
        report.put("walFileForce",histogram(fileForce));report.put("walDirectoryForce",histogram(dirForce));report.put("walPersist",histogram(persist));return report;
    }
    private static long delta(Observation first,Observation last,String pointer) {
        var a=first.status().at(pointer);var b=last.status().at(pointer);
        if(!a.isIntegralNumber() || !b.isIntegralNumber() || b.asLong()<a.asLong())throw new IllegalStateException("Missing/reset metric "+pointer);
        return b.asLong()-a.asLong();
    }
    private static void histogramDelta(Observation first,Observation last,String pointer,long[] sum) {
        var a=first.status().at(pointer);var b=last.status().at(pointer);
        if(a.size()!=64 || b.size()!=64)throw new IllegalStateException("Missing histogram "+pointer);
        for(int i=0;i<64;i++){long value=b.get(i).asLong()-a.get(i).asLong();if(value<0)throw new IllegalStateException("Reset histogram");sum[i]+=value;}
    }
    private static Map<String,Object> histogram(long[] buckets) {
        long count=Arrays.stream(buckets).sum();var result=new LinkedHashMap<String,Object>();result.put("count",count);result.put("buckets",buckets.clone());
        for(double percentile:new double[]{.5,.95,.99}) {
            long rank=(long)Math.ceil(count*percentile),seen=0,bound=-1;
            if(count>0)for(int i=0;i<64;i++){seen+=buckets[i];if(seen>=rank){bound=i==63?Long.MAX_VALUE:1L<<i;break;}}
            result.put("p"+(int)(percentile*100)+"UpperBoundNanos",bound);
        }
        return result;
    }
    @Override public void close() throws Exception {
        running=false;thread.interrupt();thread.join(5000);
        if(thread.isAlive())throw new IOException("Metrics sampler did not stop");output.close();
        if(failure!=null)throw new IOException("Metrics sampler failed",failure);
    }
}
