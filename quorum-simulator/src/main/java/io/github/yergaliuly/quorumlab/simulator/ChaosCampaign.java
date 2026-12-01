package io.github.yergaliuly.quorumlab.simulator;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** Sequential, bounded seed campaign. Wall time only stops the campaign; it never enters a scenario. */
public final class ChaosCampaign {
    public record Summary(int schema,String generator,String build,String commit,String jvm,Map<String,String> dependencies,
                          long startSeed,int requested,int executed,int passed,String outcome,long elapsedMillis,String rowsSha256,String error){}
    public record SeedResult(long seed,String family,String outcome,long events,int operations,String traceSha256,String historySha256,String failure){}
    private ChaosCampaign(){}
    public static Summary run(long start,int count,Path output,String commit,long budgetMillis)throws IOException {
        return run(start,count,output,commit,budgetMillis,System::nanoTime,ChaosScenarios::campaign);
    }
    static Summary run(long start,int count,Path output,String commit,long budgetMillis,LongSupplier clock,LongFunction<ChaosScenario> scenarios)throws IOException {
        if(count<1 || count>1_000_000 || budgetMillis<1 || budgetMillis>86_400_000 || commit==null || !commit.matches("[0-9a-f]{40}"))throw new IllegalArgumentException("Invalid campaign bounds/commit");
        Math.addExact(start,count-1L);String build=BuildFingerprint.current();Path root=output.toAbsolutePath();Files.createDirectories(root.getParent());Files.createDirectory(root);
        long begin=clock.getAsLong();int executed=0,passed=0;String outcome="INCOMPLETE",error="";Path rows=root.resolve("seeds.jsonl");
        try(var writer=Files.newBufferedWriter(rows,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)) {
            while(executed<count) {
                if(Thread.currentThread().isInterrupted() || (clock.getAsLong()-begin)/1_000_000>=budgetMillis)break;
                long seed=Math.addExact(start,executed);var result=new ScenarioRunner().run(scenarios.apply(seed));var files=RunArtifacts.content(result);
                String verdict=result.passed()?"PASS":result.failure().isEmpty()?result.checker().verdict().name():"FAILURE";
                var row=new SeedResult(seed,ChaosScenarios.CASES.get(Math.floorMod(seed,10)),verdict,result.trace().size(),result.history().size(),
                        BuildFingerprint.sha256(files.get("trace.jsonl")),BuildFingerprint.sha256(files.get("history.json")),result.failure());
                writer.write(CanonicalTrace.beanJson(row));writer.write('\n');writer.flush();executed++;
                if(result.passed())passed++;
                else {RunArtifacts.writeNew(root.resolve("cases/seed-"+seed),result,commit);outcome=verdict;break;}
            }
            if(executed==count && passed==count)outcome="PASS";
        } catch(IOException | RuntimeException invalid){outcome="ERROR";error=invalid.getClass().getSimpleName()+": "+invalid.getMessage();}
        long elapsed=Math.max(0,(clock.getAsLong()-begin)/1_000_000);
        var summary=new Summary(1,ChaosScenarios.GENERATOR,build,commit,System.getProperty("java.runtime.version")+" / "+System.getProperty("java.vendor"),
                BuildFingerprint.dependencies(),start,count,executed,passed,outcome,elapsed,Files.exists(rows)?BuildFingerprint.sha256(Files.readAllBytes(rows)):"",error);
        Files.writeString(root.resolve("summary.json"),CanonicalTrace.beanJson(summary)+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);return summary;
    }
}
