package io.github.yergaliuly.quorumlab.node;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;

/** One process, one data directory, one voter. All supported durability gates run on Linux. */
public final class NodeMain {
    private NodeMain() {}
    public static void main(String[] args) throws Exception {
        if(args.length!=1)throw new IllegalArgumentException("Usage: quorum-node <node.properties>");
        if(!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux"))throw new IllegalStateException("Node persistence is supported on Linux; use WSL/ext4 or Docker");
        var properties=new Properties();try(var reader=Files.newBufferedReader(Path.of(args[0]),StandardCharsets.UTF_8)){properties.load(reader);}
        var config=NodeConfig.from(properties);
        // The Temurin 21 implementation converts these two values from seconds to milliseconds.
        // Set before HttpServer initializes; explicit JVM flags may override deployment defaults.
        defaultProperty("sun.net.httpserver.maxReqTime","5");
        defaultProperty("sun.net.httpserver.maxRspTime",Long.toString((config.requestTimeoutMillis()+1999)/1000));
        defaultProperty("jdk.httpserver.maxConnections","256");
        defaultProperty("sun.net.httpserver.maxIdleConnections","32");
        defaultProperty("sun.net.httpserver.maxReqHeaders","64");
        defaultProperty("sun.net.httpserver.maxReqHeaderSize","16384");
        try(var node=new NodeRuntime(config);var api=new HttpApi(config,node::submit,node::status)) {
            var stopped=new CountDownLatch(1);
            var hook=new Thread(()->{
                api.close();try { node.close(); } catch(IOException e) { NodeLog.event(config.self().value(),"shutdown_failed",Map.of("reason",e.toString())); }
                stopped.countDown();
            },"shutdown");Runtime.getRuntime().addShutdownHook(hook);
            try {
                node.start();api.start();NodeLog.event(config.self().value(),"ready",Map.of("http",config.httpBind().toString(),"peer",config.peerBind().toString()));stopped.await();
            } finally { try { Runtime.getRuntime().removeShutdownHook(hook); } catch(IllegalStateException shutdownInProgress) { /* JVM owns the hook now. */ } }
        }
    }
    private static void defaultProperty(String key,String value) { if(System.getProperty(key)==null)System.setProperty(key,value); }
}
