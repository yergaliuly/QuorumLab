package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static io.github.yergaliuly.quorumlab.lab.LabJson.JSON;

/** One owner for actions. HTTP reads are immutable snapshots, never Docker calls. */
public final class LabController implements AutoCloseable {
    private final LabBackend backend;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lab-action").factory());
    private final List<ObjectNode> steps=new ArrayList<>();
    private boolean busy,closed;
    private long generation;
    private String action="",phase="IDLE",error="";
    public LabController(LabBackend backend){this.backend=Objects.requireNonNull(backend);}
    public synchronized boolean submit(LabBackend.Action next) {
        Objects.requireNonNull(next);if(busy || closed)return false;
        busy=true;phase="RUNNING";error="";action=next.name();generation++;steps.clear();
        worker.execute(()->run(next));return true;
    }
    private void run(LabBackend.Action next) {
        String failure="Action terminated without completion";
        try {backend.perform(next,this::report);failure="";}
        catch(Exception|AssertionError problem) {failure=problem.getClass().getSimpleName()+": "+Objects.toString(problem.getMessage(),"Action failed");}
        finally {synchronized(this){error=failure;phase=failure.isEmpty()?"DONE":"FAILED";busy=false;}}
    }
    private synchronized void report(LabBackend.Step step) {
        if(steps.size()==100)steps.removeFirst();
        ObjectNode value=JSON.valueToTree(step);value.put("observedAt",Instant.now().toString());steps.add(value);
    }
    public synchronized JsonNode state() {
        ObjectNode result=JSON.createObjectNode();result.set("lab",backend.snapshot());
        result.put("busy",busy).put("generation",generation).put("phase",phase).put("action",action).put("error",error);
        result.set("steps",JSON.valueToTree(steps));return result;
    }
    public JsonNode replay(int seed,int offset) throws Exception {return backend.replay(seed,offset);}
    public JsonNode evidence() throws Exception {return backend.evidence();}
    @Override public void close() throws Exception {
        synchronized(this){if(closed)return;closed=true;}
        worker.shutdownNow();
        if(!worker.awaitTermination(30,TimeUnit.SECONDS))throw new IllegalStateException("Lab action did not stop; refusing concurrent cleanup");
        backend.close();
    }
}
