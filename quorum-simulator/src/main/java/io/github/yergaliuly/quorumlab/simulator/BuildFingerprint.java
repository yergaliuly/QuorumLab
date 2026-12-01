package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.RaftNode;
import io.github.yergaliuly.quorumlab.kv.KvStateMachine;
import io.github.yergaliuly.quorumlab.storage.wal.VirtualWal;
import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.checker.LinearizabilityChecker;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.JarFile;

/** Hashes actual production class names/bytes, independent of class-directory versus JAR layout. */
public final class BuildFingerprint {
    private static final String PREFIX="io/github/yergaliuly/quorumlab/";
    private BuildFingerprint(){}
    private static final class Current {static final String VALUE=calculate();}
    public static String current(){return Current.VALUE;}
    public static Map<String,String> dependencies(){return Map.of("jackson-databind",com.fasterxml.jackson.databind.cfg.PackageVersion.VERSION.toString(),
            "jackson-core",com.fasterxml.jackson.core.json.PackageVersion.VERSION.toString(),"jackson-annotations",Objects.requireNonNull(com.fasterxml.jackson.annotation.JsonTypeInfo.class.getPackage().getImplementationVersion(),"Missing annotations version"));}
    private static String calculate() {
        var classes=new TreeMap<String,byte[]>();var roots=new HashSet<Path>();
        try {
            for(var anchor:List.of(ScenarioRunner.class,RaftNode.class,KvStateMachine.class,VirtualWal.class,ClientReply.class,LinearizabilityChecker.class)) {
                var root=Path.of(anchor.getProtectionDomain().getCodeSource().getLocation().toURI());if(!roots.add(root))continue;
                if(Files.isDirectory(root)) {
                    try(var files=Files.walk(root.resolve(PREFIX))) {
                        for(var file:files.filter(Files::isRegularFile).filter(p->p.toString().endsWith(".class")).toList())put(classes,root.relativize(file).toString().replace('\\','/'),Files.readAllBytes(file));
                    }
                } else try(var jar=new JarFile(root.toFile())) {
                    for(var entry:jar.stream().filter(e->!e.isDirectory() && e.getName().startsWith(PREFIX) && e.getName().endsWith(".class")).toList()) {
                        try(var input=jar.getInputStream(entry)){put(classes,entry.getName(),input.readAllBytes());}
                    }
                }
            }
            if(classes.isEmpty())throw new IllegalStateException("No production classes found");return digestClasses(classes);
        } catch(Exception invalid){throw new IllegalStateException("Cannot fingerprint production build",invalid);}
    }
    private static void put(Map<String,byte[]> classes,String name,byte[] bytes) {
        var previous=classes.putIfAbsent(name,bytes);if(previous!=null && !Arrays.equals(previous,bytes))throw new IllegalStateException("Conflicting class: "+name);
    }
    public static String digestClasses(Map<String,byte[]> classes) {
        var hash=digest();new TreeMap<>(classes).forEach((name,bytes)->{
            byte[] key=name.getBytes(StandardCharsets.UTF_8);hash.update(ByteBuffer.allocate(4).putInt(key.length).array());hash.update(key);
            hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());hash.update(bytes);
        });return HexFormat.of().formatHex(hash.digest());
    }
    public static String sha256(byte[] bytes){return HexFormat.of().formatHex(digest().digest(bytes));}
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
}
