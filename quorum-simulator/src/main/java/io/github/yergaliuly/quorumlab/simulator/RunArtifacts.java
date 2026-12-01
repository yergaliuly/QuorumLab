package io.github.yergaliuly.quorumlab.simulator;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Filesystem adapter outside the deterministic engine; a manifest is written last. */
public final class RunArtifacts {
    public static final long MAX_FILE_BYTES=128L*1024*1024;
    public record Manifest(int schema,String build,String commit,String jvm,Map<String,String> dependencies,
                           Map<String,String> sha256,long events,String outcome) {
        public Manifest {dependencies=Map.copyOf(dependencies);sha256=Map.copyOf(sha256);}
    }
    private RunArtifacts(){}
    public static void writeNew(Path destination,ScenarioRunner.RunResult result,String commit)throws IOException {
        if(commit==null || !commit.matches("[0-9a-f]{40}"))throw new IllegalArgumentException("Full Git commit SHA required");
        var files=content(result);var hashes=new TreeMap<String,String>();
        for(var entry:files.entrySet()) {if(entry.getValue().length>MAX_FILE_BYTES)throw new IOException("Artifact size limit exceeded: "+entry.getKey());hashes.put(entry.getKey(),BuildFingerprint.sha256(entry.getValue()));}
        var manifest=new Manifest(ChaosScenario.SCHEMA,BuildFingerprint.current(),commit,System.getProperty("java.runtime.version")+" / "+System.getProperty("java.vendor"),
                BuildFingerprint.dependencies(),hashes,result.trace().size(),result.passed()?"PASS":result.failure().isEmpty()?result.checker().verdict().name():"FAILURE");
        Path output=destination.toAbsolutePath();Files.createDirectories(output.getParent());Files.createDirectory(output);
        for(var entry:files.entrySet())Files.write(output.resolve(entry.getKey()),entry.getValue(),StandardOpenOption.CREATE_NEW);
        Files.writeString(output.resolve("manifest.json"),CanonicalTrace.beanJson(manifest)+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    }
    static Map<String,byte[]> content(ScenarioRunner.RunResult result) {
        var files=new TreeMap<String,byte[]>();put(files,"scenario.json",CanonicalTrace.beanJson(result.scenario()));
        var trace=new StringBuilder();for(var entry:result.trace())trace.append(CanonicalTrace.beanJson(entry)).append('\n');files.put("trace.jsonl",trace.toString().getBytes(StandardCharsets.UTF_8));
        put(files,"history.json",CanonicalTrace.json(result.history()));put(files,"checker.json",CanonicalTrace.beanJson(result.checker()));
        put(files,"state.json",CanonicalTrace.json(result.images()));put(files,"result.json",CanonicalTrace.beanJson(Map.of("passed",result.passed(),"failure",result.failure())));return files;
    }
    private static void put(Map<String,byte[]> files,String name,String json){files.put(name,(json+"\n").getBytes(StandardCharsets.UTF_8));}
    static byte[] boundedRead(Path file)throws IOException {
        if(Files.isSymbolicLink(file) || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)>MAX_FILE_BYTES)throw new IOException("Missing, linked or oversized artifact: "+file.getFileName());
        try(var input=Files.newInputStream(file)){byte[] bytes=input.readNBytes((int)MAX_FILE_BYTES+1);if(bytes.length>MAX_FILE_BYTES)throw new IOException("Artifact grew beyond size limit");return bytes;}
    }
}
