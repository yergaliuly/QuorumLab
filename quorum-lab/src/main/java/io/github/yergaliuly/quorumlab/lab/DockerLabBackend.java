package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.yergaliuly.quorumlab.integration.lab.*;
import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.checker.ExternalHistoryCodec;
import io.github.yergaliuly.quorumlab.simulator.BuildFingerprint;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static io.github.yergaliuly.quorumlab.lab.LabJson.JSON;

/** The M8 real-cluster fixture, wrapped in a small reproducible teaching scenario. */
public final class DockerLabBackend implements LabBackend {
    private final Path output,evidenceRoot;
    private final ReplayCatalog catalog;
    private final ClientHistory history=new ClientHistory(ProxiedCluster.MAX_SESSIONS);
    private final ScheduledExecutorService sampler=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("lab-observer").factory());
    private final ObjectNode view=JSON.createObjectNode().put("live",false).put("lastValue","");
    private volatile ProxiedCluster cluster;
    private int killed=-1,isolated=-1,checks;
    private KvCommand pending;
    private String expected="";
    private long revision;
    private boolean closed;

    public DockerLabBackend(Path regressions,Path evidence,Path output,String source) throws Exception {
        this.output=output.toAbsolutePath();this.evidenceRoot=evidence.toAbsolutePath();catalog=new ReplayCatalog(regressions);
        Files.createDirectories(this.output);
        try(var entries=Files.list(this.output)){if(entries.findAny().isPresent())throw new IllegalArgumentException("Output directory must be empty");}
        view.putArray("nodes");view.putArray("history");view.putObject("checker");view.putObject("replay");
        save("manifest.json",Map.of("schema",1,"startedAt",Instant.now().toString(),"source",source,
                "simulationBuild",BuildFingerprint.current(),"java",System.getProperty("java.runtime.version"),"mode","real Docker cluster; sampled diagnostics"));
        sampler.scheduleWithFixedDelay(this::sampleSafely,0,750,TimeUnit.MILLISECONDS);
    }
    @Override public synchronized JsonNode snapshot(){return view.deepCopy();}
    @Override public JsonNode replay(int seed,int offset) throws Exception{return catalog.page(seed,offset);}
    @Override public JsonNode evidence() throws Exception {
        var result=JSON.createObjectNode().put("kind","Archived M8 validation; opening this page does not rerun tests or benchmarks")
                .put("release","https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0");
        result.set("acceptance",ReplayCatalog.readJson(evidenceRoot.resolve("acceptance-final.json")));
        result.set("benchmarks",ReplayCatalog.readJson(evidenceRoot.resolve("benchmarks/aggregate.json")));
        result.set("hardware",ReplayCatalog.readJson(evidenceRoot.resolve("benchmarks/physical-host.json")));return result;
    }
    @Override public void perform(Action action,Consumer<Step> report) throws Exception {
        try {
            if(action==Action.DEMO){demo(report);return;}
            switch(action) {
                case START -> start(report);
                case REPLAY -> replayRegressions(report);
                case PUT -> {requireCluster();requireResolved();write("100",report);}
                case GET -> {requireCluster();requireResolved();read(report,"read");}
                case KILL_LEADER -> {requireCluster();killLeader(report);}
                case ISOLATE_LEADER -> {requireCluster();isolate(report);}
                case HEAL -> {requireCluster();heal(report);}
                case RESTART_ALL -> {requireCluster();requireResolved();restartAll(report);}
                case CHECK -> {requireCluster();check(report);}
                default -> throw new IllegalArgumentException("Unsupported action");
            }
        } catch(Exception|AssertionError failure) {
            save("last-failure.json",Map.of("at",Instant.now().toString(),"action",action.name(),"failure",failure.toString()));throw failure;
        } finally {refreshHistory();sampleSafely();}
    }
    private void demo(Consumer<Step> report) throws Exception {
        if(cluster!=null)throw new IllegalStateException("Full demo requires a fresh lab process; use individual actions for the running cluster");
        save("demo-result.json",Map.of("outcome","RUNNING"));
        try {
            start(report);write("100",report);read(report,"read-before-failure");
            killLeader(report);read(report,"read-after-election");
            isolate(report);heal(report);replayRegressions(report);check(report);
            restartAll(report);check(report);
            var evidence=evidence();save("archived-evidence.json",evidence);
            step(report,"evidence","Archived Figure 8 and benchmark evidence",true,
                    "M8 acceptance and raw benchmark manifest retained; these are previous verified runs, not new measurements");
            save("demo-result.json",Map.of("outcome","PASS","finishedAt",Instant.now().toString(),"state",snapshot()));
        } catch(Exception|AssertionError failure) {
            save("demo-result.json",Map.of("outcome","FAILED","failure",failure.toString(),"state",snapshot()));throw failure;
        }
    }
    private void start(Consumer<Step> report) throws Exception {
        if(cluster!=null)throw new IllegalStateException("Cluster already started");
        cluster=ProxiedCluster.start("showcase",false,1000);
        var containers=cluster.containers();save("containers.json",containers);
        synchronized(this){view.put("live",true).put("reports",cluster.reports().toString());}
        sample();step(report,"start","Three real nodes elected a leader",true,"leader=n"+cluster.leader()+"; peer sockets remain private");
    }
    private void write(String value,Consumer<Step> report) throws Exception {
        var command=KvCommand.put(UUID.randomUUID(),1,"account/A",Bytes.copyOf(value.getBytes(StandardCharsets.UTF_8)));
        pending=command;
        var result=history.commit(command,cluster::commit);assertOk(result);
        pending=null;expected=value;revision=result.revision();refreshHistory();
        step(report,"put","PUT account/A = "+value,true,"Acknowledged revision="+revision+" after quorum persistence");
    }
    private void read(Consumer<Step> report,String id) throws Exception {
        var result=history.commit(KvCommand.get("account/A"),cluster::commit);
        if(expected.isEmpty()) {
            if(result.code()!=KvResult.Code.KEY_NOT_FOUND)throw new AssertionError("Unexpected existing account/A");
        } else {
            assertOk(result);String value=new String(result.value().orElseThrow().toArray(),StandardCharsets.UTF_8);
            if(!expected.equals(value))throw new AssertionError("Expected "+expected+", observed "+value);
            synchronized(this){view.put("lastValue",value);}
        }
        refreshHistory();step(report,id,"GET account/A = "+(expected.isEmpty()?"KEY_NOT_FOUND":expected),true,
                "Linearizable log-based GET, value revision="+result.revision());
    }
    private void killLeader(Consumer<Step> report) throws Exception {
        if(killed>=0 || isolated>=0)throw new IllegalStateException("Heal/restart the existing fault first");
        killed=cluster.leader();cluster.kill(killed);int elected=cluster.leader(killed);
        step(report,"leader-killed","Leader killed; majority elected n"+elected,true,"SIGKILL n"+killed+"; new leader term="+cluster.status(elected).path("term"));
    }
    private void isolate(Consumer<Step> report) throws Exception {
        requireResolved();if(isolated>=0)throw new IllegalStateException("Already isolated");
        if(killed>=0) {
            int recovering=killed;cluster.restart(recovering);cluster.await("restarted node HTTP",()->cluster.status(recovering).path("lastApplied").asLong()>=revision);killed=-1;
        }
        isolated=cluster.leader();cluster.isolate(isolated);
        pending=KvCommand.put(UUID.randomUUID(),1,"account/A",Bytes.copyOf("200".getBytes(StandardCharsets.UTF_8)));
        var put=history.attempt(pending,command->cluster.send(isolated,command));
        var get=history.attempt(KvCommand.get("account/A"),command->cluster.send(isolated,command));
        if(put instanceof ClientReply.Completed || get instanceof ClientReply.Completed)throw new AssertionError("Isolated leader returned a false completed result");
        refreshHistory();step(report,"isolated","Isolated node returned no successful PUT or GET",true,
                "node=n"+isolated+"; PUT="+put+"; GET="+get+". Outcomes remain unknown in history; absence of success is not proof of absence of execution.");
    }
    private void heal(Consumer<Step> report) throws Exception {
        cluster.heal();isolated=-1;
        if(killed>=0){cluster.restart(killed);killed=-1;}
        if(pending!=null) {
            var retry=pending;var result=history.commit(retry,cluster::commit);assertOk(result);
            expected=new String(retry.value().toArray(),StandardCharsets.UTF_8);revision=result.revision();pending=null;
        }
        awaitApplied();read(report,"read-after-heal");
        step(report,"heal","Network healed and all replicas applied the confirmed revision",true,
                "revision="+revision+"; retry preserved client UUID, sequence and command bytes");
    }
    private void restartAll(Consumer<Step> report) throws Exception {
        if(isolated>=0)throw new IllegalStateException("Heal the network first");
        if(killed>=0){cluster.restart(killed);killed=-1;}
        awaitApplied();
        for(int node=0;node<3;node++)cluster.kill(node);
        step(report,"all-stopped","All three processes stopped",true,"Container data retained; no live node can serve this cluster");
        for(int node=0;node<3;node++)cluster.restart(node);
        cluster.leader();awaitApplied();read(report,"read-after-recovery");
        step(report,"recovery","All-node WAL recovery preserved the confirmed value",true,
                "All durable commit/applied indexes >= "+revision+"; GET returned "+expected+". Process crash evidence, not hardware power-loss evidence.");
    }
    private void awaitApplied() throws Exception {
        for(int node=0;node<3;node++){int target=node;cluster.await("replica n"+node+" applied",()->{
            var state=cluster.status(target);return state.path("lastApplied").asLong()>=revision && state.path("commitIndex").asLong()>=revision;
        });}
    }
    private void check(Consumer<Step> report) throws Exception {
        var result=cluster.checkHistory("showcase-"+(++checks),history);
        synchronized(this){view.set("checker",result);}
        save("checker.json",result);refreshHistory();
        step(report,"checker","Independent Porcupine history verdict: "+result.path("verdict").asText(),true,
                "Includes completed operations and open unknown intervals; report="+cluster.reports());
    }
    private void replayRegressions(Consumer<Step> report) throws Exception {
        var reports=JSON.createArrayNode();
        for(int seed=0;seed<10;seed++) {
            var result=catalog.verify(seed);reports.add(JSON.createObjectNode().put("seed",seed).set("report",result));
            if(!result.path("matches").asBoolean() || !result.path("detail").asText().equals("MATCH / PASS"))throw new AssertionError("Regression "+seed+": "+result);
        }
        var result=catalog.verify(0);synchronized(this){view.set("replay",result);}
        save("replays.json",reports);step(report,"replay","Ten saved regressions replayed exactly",true,"Original manifest/build checked; MATCH / PASS for seeds0..9");
    }
    private void requireCluster(){if(cluster==null)throw new IllegalStateException("Start the cluster first");}
    private void requireResolved(){if(pending!=null)throw new IllegalStateException("Resolve the pending write with Heal before a new operation");}
    private static void assertOk(KvResult result){if(result.code()!=KvResult.Code.OK)throw new AssertionError("Expected OK, got "+result);}
    private synchronized void refreshHistory() throws Exception {
        byte[] bytes=ExternalHistoryCodec.encode(history.snapshot());Files.write(output.resolve("history.json"),bytes);
        view.set("history",JSON.readTree(bytes).path("operations"));
        String historyHash=BuildFingerprint.sha256(bytes);
        // A verdict belongs to the exact checked bytes, never to subsequent manual operations.
        if(!view.path("checker").isEmpty() && !historyHash.equals(view.path("checker").path("historySha256").asText())) {
            var stale=JSON.createObjectNode().put("verdict","NOT_RUN").put("historySha256",historyHash)
                    .put("reason","History changed after the last independent check");
            view.set("checker",stale);save("checker.json",stale);
        }
    }
    private void step(Consumer<Step> report,String id,String title,boolean passed,String detail) throws Exception {
        sample();var step=new Step(id,title,passed,detail);
        append("steps.jsonl",Map.of("at",Instant.now().toString(),"step",step,"state",snapshot()));report.accept(step);
    }
    private void sampleSafely() {
        try{sample();}catch(Exception failure){synchronized(this){view.put("observerError",failure.toString());}}
    }
    private void sample() throws Exception {
        var current=cluster;if(current==null)return;
        var nodes=JSON.createArrayNode();
        for(int node=0;node<3;node++) {
            var item=nodes.addObject().put("id","n"+node).put("observedAt",Instant.now().toString());
            try{item.put("online",true).set("status",current.status(node));}
            catch(Exception failure){item.put("online",false).put("error",failure.getClass().getSimpleName()+": "+Objects.toString(failure.getMessage(),"Unavailable"));}
        }
        synchronized(this){view.set("nodes",nodes);view.put("sampledAt",Instant.now().toString());view.remove("observerError");}
        append("observations.jsonl",Map.of("at",Instant.now().toString(),"nodes",nodes));
    }
    private synchronized void save(String name,Object value) throws Exception {Files.write(output.resolve(name),JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(value));}
    private synchronized void append(String name,Object value) throws Exception {Files.writeString(output.resolve(name),JSON.writeValueAsString(value)+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
    @Override public void close() throws Exception {
        synchronized(this){if(closed)return;closed=true;}
        sampler.shutdownNow();if(!sampler.awaitTermination(10,TimeUnit.SECONDS))throw new IllegalStateException("Observer did not stop");
        if(cluster!=null)cluster.close();
        refreshHistory();save("final-state.json",snapshot());
    }
}
