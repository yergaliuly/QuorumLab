package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.yergaliuly.quorumlab.simulator.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static io.github.yergaliuly.quorumlab.lab.LabJson.JSON;

/** Fixed bundled regressions. Verification remains distinct from paging saved observations. */
public final class ReplayCatalog {
    private final Path root;
    private final Map<Integer,JsonNode> verified=new ConcurrentHashMap<>();
    public ReplayCatalog(Path root){this.root=root.toAbsolutePath().normalize();}
    private Path directory(int seed) {
        if(seed<0 || seed>9)throw new IllegalArgumentException("Regression seed must be 0..9");
        return root.resolve("seed-"+seed);
    }
    public JsonNode verify(int seed) {
        JsonNode report=JSON.valueToTree(ReplayVerifier.verify(directory(seed)));verified.put(seed,report);return report.deepCopy();
    }
    public JsonNode page(int seed,int offset) throws Exception {
        if(offset<0 || offset>1_000_000)throw new IllegalArgumentException("Invalid offset");
        var dir=directory(seed);var result=JSON.createObjectNode().put("seed",seed).put("offset",offset).put("pageSize",200);
        result.set("manifest",readJson(dir.resolve("manifest.json")));
        result.set("checker",readJson(dir.resolve("checker.json")));
        result.set("history",readJson(dir.resolve("history.json")));
        result.set("verification",verified.getOrDefault(seed,JSON.createObjectNode().put("detail","NOT_RUN")));
        var events=result.putArray("events");long position=0;
        if(Files.size(dir.resolve("trace.jsonl"))>64L*1024*1024)throw new IllegalArgumentException("Trace too large");
        try(var lines=Files.newBufferedReader(dir.resolve("trace.jsonl"))) {
            for(String line;(line=lines.readLine())!=null;position++)if(position>=offset && events.size()<200)events.add(JSON.readTree(line));
        }
        result.put("total",position);return result;
    }
    static JsonNode readJson(Path file) throws java.io.IOException {
        try(var input=Files.newInputStream(file)) {
            byte[] bytes=input.readNBytes(64*1024*1024+1);
            if(bytes.length>64*1024*1024)throw new java.io.IOException("Artifact too large");
            return JSON.readTree(bytes);
        }
    }
}
