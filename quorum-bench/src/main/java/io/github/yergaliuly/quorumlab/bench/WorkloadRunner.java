package io.github.yergaliuly.quorumlab.bench;

import com.fasterxml.jackson.databind.*;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.integration.lab.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

final class WorkloadRunner {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final Duration ATTEMPT=Duration.ofSeconds(2),OPERATION=Duration.ofSeconds(8);
    private final List<OperationSample> samples=Collections.synchronizedList(new ArrayList<>());
    private final ClientHistory history=new ClientHistory(ProxiedCluster.MAX_SESSIONS);
    private final List<HttpClientTransport> transports=new ArrayList<>();
    private final List<BenchSession> sessions=new ArrayList<>();
    private final List<Random> randoms=new ArrayList<>();
    private final List<Bytes> values=new ArrayList<>();
    private final BenchConfig config;
    private final Path directory;
    private final AtomicLong faultAt=new AtomicLong(-1),killCompleted=new AtomicLong(-1);
    private final AtomicInteger killed=new AtomicInteger(-1);
    private final AtomicReference<String> killedEndpoint=new AtomicReference<>();
    private volatile Throwable faultError;
    WorkloadRunner(BenchConfig config,Path directory){this.config=config;this.directory=directory;}

    Map<String,Object> run() throws Exception {
        Files.createDirectory(directory);Files.write(directory.resolve("config.json"),JSON.writeValueAsBytes(config));
        System.setProperty("quorumlab.networkReports",directory.resolve("lab").toString());
        try(var cluster=ProxiedCluster.start(config.name(),false,10_000)) {
            try {
                Files.write(directory.resolve("containers.json"),JSON.writeValueAsBytes(cluster.containers()));
                var endpoints=List.of(cluster.endpoint(0),cluster.endpoint(1),cluster.endpoint(2));
                for(int i=0;i<config.concurrency();i++) {
                    var transport=new HttpClientTransport(ATTEMPT);transports.add(transport);
                    sessions.add(new BenchSession(new UUID(config.seed(),i+1L),i,endpoints,transport,history,ATTEMPT));
                    var random=new Random(config.seed()+0x9e3779b97f4a7c15L*i);byte[] value=new byte[config.valueBytes()];random.nextBytes(value);values.add(Bytes.copyOf(value));randoms.add(random);
                }
                // A fresh model sees setup and warmup as well, so reads never depend on omitted initial state.
                for(int key=0;key<16;key++) {
                    var sample=sessions.get(0).execute(false,"key-"+key,values.get(0),"SETUP",OPERATION);samples.add(sample);
                    if(!sample.outcome().equals("OK"))throw new IOException("Setup did not complete");
                }
                try(var workers=Executors.newFixedThreadPool(config.concurrency())) {
                    if(config.warmupMillis()>0)phase(workers,"WARMUP",config.warmupMillis(),cluster);
                    if(samples.stream().anyMatch(s->!s.outcome().equals("OK")))throw new IOException("Warmup has unresolved operations");
                    long[] window;Map<String,Object> metrics;List<MetricsSampler.Observation> observations;
                    try(var sampler=new MetricsSampler(cluster,directory.resolve("metrics.jsonl"))) {
                        // Wait for a bounded initial three-node baseline before measurement begins.
                        long baselineEnd=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                        while(sampler.observations().size()<3 && System.nanoTime()<baselineEnd)Thread.sleep(10);
                        if(sampler.observations().size()<3)throw new IOException("No metric baseline");
                        window=phase(workers,"MEASURE",config.durationMillis(),cluster);
                        var report=BenchReport.summarize(List.copyOf(samples),window[0],window[1]);
                        metrics=sampler.summarize(window[0],window[1],report.reads()+report.writes());observations=sampler.observations();
                    }
                    var report=BenchReport.summarize(List.copyOf(samples),window[0],window[1]);
                    if(faultError!=null)throw new IOException("Fault injection did not complete",faultError);
                    if(config.leaderFailure() && killed.get()<0)throw new IOException("Requested leader failure was not executed");
                    saveRows();cluster.saveHistory("benchmark",history);
                    var result=new LinkedHashMap<String,Object>();result.put("config",config);result.put("windowStartNanos",window[0]);result.put("windowEndNanos",window[1]);result.put("throughputAndLatency",report);result.put("metrics",metrics);
                    result.put("historyPath",directory.relativize(cluster.reports().resolve("checked-benchmark.history.json")).toString());
                    long election=-1,recovery=-1;
                    if(killed.get()>=0) {
                        for(var row:observations)if(row.nanoTime()>faultAt.get() && row.node()!=killed.get() && row.status()!=null && row.status().path("role").asText().equals("LEADER")){election=row.nanoTime()-faultAt.get();break;}
                        String oldEndpoint=killedEndpoint.get(); // Docker removes published port bindings after kill.
                        for(var row:samples)if(row.phase().equals("MEASURE") && row.outcome().equals("OK") && row.endedNanos()>killCompleted.get() && !row.endpoint().equals(oldEndpoint)) {
                            long duration=row.endedNanos()-killCompleted.get();if(recovery<0 || duration<recovery)recovery=duration;
                        }
                    }
                    result.put("fault",Map.of("node",killed.get(),"requestedAtNanos",faultAt.get(),"killCompletedNanos",killCompleted.get(),"observedElectionNanos",election,"firstHealthyReplyNanos",recovery));
                    // Preserve the exact window even if the independent checker later times out/fails.
                    Files.write(directory.resolve("measurement.json"),JSON.writeValueAsBytes(result));
                    var checked=cluster.checkHistory("checked-benchmark",history);
                    result.put("externalChecker",checked);
                    if(report.rejected()>0)throw new IOException("Workload received business rejection");
                    if(config.leaderFailure() && (election<0 || recovery<0))throw new IOException("Requested failover was not observed");
                    Files.write(directory.resolve("report.json"),JSON.writeValueAsBytes(result));return result;
                }
            } finally {saveRows();cluster.saveHistory("all-observed",history);for(var transport:transports)transport.close();}
        }
    }
    private long[] phase(ExecutorService workers,String name,long millis,ProxiedCluster cluster) throws Exception {
        var ready=new CountDownLatch(config.concurrency());var go=new CountDownLatch(1);var start=new AtomicLong();var end=new AtomicLong();var futures=new ArrayList<Future<?>>();
        for(int i=0;i<config.concurrency();i++) {final int client=i;
            futures.add(workers.submit(()->{ready.countDown();go.await();
                while(System.nanoTime()<end.get()) {
                    var random=randoms.get(client);var row=sessions.get(client).execute(random.nextInt(100)<config.readPercent(),"key-"+random.nextInt(16),values.get(client),name,OPERATION);samples.add(row);
                    if(!row.outcome().equals("OK"))break;
                }
                return null;
            }));
        }
        if(!ready.await(10,TimeUnit.SECONDS)){go.countDown();throw new IOException("Workers did not become ready");}
        start.set(System.nanoTime());end.set(start.get()+TimeUnit.MILLISECONDS.toNanos(millis));go.countDown();
        Thread fault=null;
        if(name.equals("MEASURE") && config.leaderFailure())fault=Thread.ofPlatform().name("benchmark-leader-failure").start(()->{
            try {Thread.sleep(millis/2);int victim=cluster.leader();killedEndpoint.set(cluster.endpoint(victim));faultAt.set(System.nanoTime());killed.set(victim);cluster.kill(victim);killCompleted.set(System.nanoTime());}
            catch(Throwable failure){faultError=failure;}
        });
        try {for(var future:futures)future.get(millis+OPERATION.toMillis()+10_000,TimeUnit.MILLISECONDS);}
        finally {if(fault!=null){fault.join(30_000);if(fault.isAlive()){fault.interrupt();throw new IOException("Fault worker did not stop");}}}
        return new long[]{start.get(),end.get()};
    }
    private void saveRows() throws IOException {
        var rows=new ArrayList<>(samples);rows.sort(Comparator.comparingLong(OperationSample::id));
        try(var out=Files.newBufferedWriter(directory.resolve("operations.csv"))) {
            out.write("id,client,phase,operation,startedNanos,endedNanos,latencyNanos,attempts,outcome,code,revision,endpoint\n");
            for(var row:rows)out.write(row.id()+","+row.client()+","+row.phase()+","+row.operation()+","+row.startedNanos()+","+row.endedNanos()+","+row.latencyNanos()+","+row.attempts()+","+row.outcome()+","+row.code()+","+row.revision()+","+row.endpoint()+"\n");
        }
    }
}
