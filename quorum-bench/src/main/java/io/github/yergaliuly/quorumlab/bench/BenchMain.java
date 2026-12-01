package io.github.yergaliuly.quorumlab.bench;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Explicit local Linux lab runner. A partial matrix or inconclusive checker cannot print COMPLETE. */
public final class BenchMain {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static void main(String[] args){System.exit(execute(args));}
    static int execute(String[] args) {
        Path output=null;List<BenchConfig> cells=List.of();var reports=new ArrayList<Map<String,Object>>();var verdicts=new ArrayList<String>();long began=System.nanoTime();String failure="";
        try {
            var options=parse(args);long warmup=Long.parseLong(options.get("warmup-ms")),duration=Long.parseLong(options.get("duration-ms")),seed=Long.parseLong(options.get("seed"));
            long budget=Long.parseLong(options.get("budget-seconds"));if(budget<10 || budget>7200)throw new IllegalArgumentException("Budget must be10..7200 seconds");
            cells=BenchConfig.select(options.get("matrix"),warmup,duration,seed);
            if(!options.get("commit").matches("[0-9a-f]{40}"))throw new IllegalArgumentException("Expected full source commit SHA");
            Path checker=Path.of(options.get("checker")),manifest=Path.of(options.get("source-manifest"));
            if(!checker.isAbsolute() || !Files.isRegularFile(checker) || !Files.isExecutable(checker))throw new IllegalArgumentException("Explicit executable checker required");
            if(!Files.isRegularFile(manifest))throw new IllegalArgumentException("Source snapshot manifest required");
            if(!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux"))throw new IllegalArgumentException("Benchmarks require the verified Linux lab");
            output=createOutput(Path.of(options.get("output")).toAbsolutePath());
            System.setProperty("quorumlab.externalChecker",checker.toString());
            Files.copy(manifest,output.resolve("source.sha256"));
            var environment=new LinkedHashMap<String,Object>();environment.put("schema",1);environment.put("options",options);environment.put("sourceManifestSha256",sha256(manifest));environment.put("checkerSha256",sha256(checker));
            environment.put("javaVersion",System.getProperty("java.runtime.version"));environment.put("javaVendor",System.getProperty("java.vendor"));environment.put("os",System.getProperty("os.name")+" "+System.getProperty("os.version")+" "+System.getProperty("os.arch"));
            environment.put("processors",Runtime.getRuntime().availableProcessors());environment.put("driverMaxHeapBytes",Runtime.getRuntime().maxMemory());environment.put("outputFilesystem",Files.getFileStore(output).type());
            environment.put("latencyDefinition","Nearest-rank successful logical calls started within measurement window, including drain latency; throughput only completed before window end; unknown/rejected excluded");
            environment.put("workload","16 shared keys key-0..key-15, per-client deterministic value/seed, warmup and measurement share SDK session; all setup/warmup retained in model history");
            environment.put("deadlines",Map.of("httpAttemptMillis",2000,"logicalOperationBudgetMillis",8000,"historyCheckerMillis",5000));
            Files.write(output.resolve("manifest.json"),JSON.writeValueAsBytes(environment));
            capture(output,"host-kernel.txt","uname","-a");capture(output,"host-cpu.txt","lscpu");capture(output,"host-memory.txt","cat","/proc/meminfo");
            capture(output,"host-storage.txt","lsblk","--bytes","--output","NAME,TYPE,SIZE,MODEL,MOUNTPOINTS");
            capture(output,"docker.txt","docker","info","--format","ServerVersion={{.ServerVersion}} Driver={{.Driver}} DockerRootDir={{.DockerRootDir}} NCPU={{.NCPU}} MemTotal={{.MemTotal}} Kernel={{.KernelVersion}} OS={{.OperatingSystem}}");
            summary(output,cells,reports,verdicts,false,began,"");
            for(var config:cells) {
                requireBudget(began,System.nanoTime(),TimeUnit.SECONDS.toNanos(budget));
                var report=new WorkloadRunner(config,output.resolve(config.name())).run();reports.add(report);verdicts.add("Ok");
                summary(output,cells,reports,verdicts,false,began,"");
                System.out.println(JSON.writeValueAsString(Map.of("completed",reports.size(),"requested",cells.size(),"cell",config.name(),"result",report.get("throughputAndLatency"))));
            }
            requireBudget(began,System.nanoTime(),TimeUnit.SECONDS.toNanos(budget));
            summary(output,cells,reports,verdicts,true,began,"");checksums(output);return 0;
        } catch(Exception|AssertionError failureCause) {
            failure=failureCause.getClass().getSimpleName()+": "+failureCause.getMessage();System.err.println(failure);
            if(output!=null)try{summary(output,cells,reports,verdicts,true,began,failure);checksums(output);}catch(Exception artifact){System.err.println("Artifact failure: "+artifact);}
            return output==null?2:1;
        }
    }
    private static Map<String,String> parse(String[] args) {
        if(args.length!=20)throw new IllegalArgumentException("Required: --output --matrix --warmup-ms --duration-ms --seed --budget-seconds --commit --checker --source-manifest --label (value pairs)");
        var result=new LinkedHashMap<String,String>();for(int i=0;i<args.length;i+=2)if(!args[i].startsWith("--") || result.putIfAbsent(args[i].substring(2),args[i+1])!=null)throw new IllegalArgumentException("Invalid/duplicate option");
        if(!result.keySet().equals(Set.of("output","matrix","warmup-ms","duration-ms","seed","budget-seconds","commit","checker","source-manifest","label")))throw new IllegalArgumentException("Unknown/missing option");return result;
    }
    static Path createOutput(Path directory) throws IOException {
        if(directory.getParent()!=null)Files.createDirectories(directory.getParent());return Files.createDirectory(directory);
    }
    static void requireBudget(long start,long now,long budgetNanos) throws IOException {
        if(now-start>=budgetNanos)throw new IOException("Campaign budget exhausted before completion");
    }
    private static void summary(Path output,List<BenchConfig> cells,List<Map<String,Object>> reports,List<String> verdicts,boolean finished,long start,String failure) throws IOException {
        var summary=new LinkedHashMap<String,Object>();summary.put("schema",1);summary.put("requested",cells.size());summary.put("executed",reports.size());summary.put("status",failure.isEmpty()?CampaignSummary.status(cells.size(),verdicts,finished):"INCOMPLETE");summary.put("failure",failure);summary.put("elapsedMillis",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));summary.put("results",reports);
        Files.write(output.resolve("summary.json"),JSON.writeValueAsBytes(summary));
    }
    private static void capture(Path output,String file,String... command) throws Exception {
        var process=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.resolve(file).toFile()).start();
        if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();process.waitFor(3,TimeUnit.SECONDS);throw new IOException("Environment command timed out: "+command[0]);}
        if(process.exitValue()!=0)throw new IOException("Environment command failed: "+command[0]);
    }
    private static String sha256(Path file) throws Exception {
        var digest=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(file)){byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1)digest.update(buffer,0,n);}return HexFormat.of().formatHex(digest.digest());
    }
    private static void checksums(Path output) throws Exception {
        List<Path> paths;try(var files=Files.walk(output)){paths=files.filter(Files::isRegularFile).filter(p->!p.equals(output.resolve("artifacts.sha256"))).sorted().toList();}
        try(var writer=Files.newBufferedWriter(output.resolve("artifacts.sha256"))) {for(var file:paths)writer.write(sha256(file)+"  "+output.relativize(file).toString().replace('\\','/')+"\n");}
    }
}
