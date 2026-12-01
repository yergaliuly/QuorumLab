package io.github.yergaliuly.quorumlab.lab;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;

/** Arguments identify local build/artifact paths, never browser-supplied paths. */
public final class LabMain {
    private LabMain(){}
    public static void main(String[] args) throws Exception {
        var options=new HashMap<String,String>();
        if(args.length%2!=0)throw new IllegalArgumentException("Use --name value pairs");
        for(int i=0;i<args.length;i+=2)if(options.putIfAbsent(args[i],args[i+1])!=null)throw new IllegalArgumentException("Duplicate option");
        if(!options.keySet().equals(Set.of("--port","--ui","--regressions","--evidence","--output","--source")))
            throw new IllegalArgumentException("Required: --port --ui --regressions --evidence --output --source");
        try(var controller=new LabController(new DockerLabBackend(Path.of(options.get("--regressions")),Path.of(options.get("--evidence")),
                Path.of(options.get("--output")),options.get("--source")));
            var server=new LabHttpServer(Integer.parseInt(options.get("--port")),Path.of(options.get("--ui")),controller)) {
            var stopped=new CountDownLatch(1);Thread hook=new Thread(()->{
                server.close();
                try{controller.close();}catch(Exception failure){failure.printStackTrace(System.err);}
                finally{stopped.countDown();}
            },"lab-shutdown");
            Runtime.getRuntime().addShutdownHook(hook);server.start();
            System.out.println("QuorumLab showcase: "+server.origin());System.out.flush();
            stopped.await();
        }
    }
}
