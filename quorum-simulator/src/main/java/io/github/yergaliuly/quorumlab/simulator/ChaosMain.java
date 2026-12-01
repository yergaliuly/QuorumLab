package io.github.yergaliuly.quorumlab.simulator;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Command-line artifact adapter. Exit 0 = successful run or exact replay; 1 = failed/incomplete gate; 2 = invalid command/I/O. */
public final class ChaosMain {
    private ChaosMain(){}
    public static void main(String[] args){System.exit(execute(args));}
    static int execute(String[] args) {
        try {
            if(args.length<1 || (args.length-1)%2!=0)throw new IllegalArgumentException("Expected command followed by --key value pairs");
            var options=new HashMap<String,String>();for(int i=1;i<args.length;i+=2)if(!args[i].startsWith("--") || options.putIfAbsent(args[i].substring(2),args[i+1])!=null)throw new IllegalArgumentException("Duplicate/invalid option");
            return switch(args[0]) {
                case "run","materialize" -> {
                    require(options,Set.of(args[0].equals("run")?"scenario":"seed","output","commit"));
                    var scenario=args[0].equals("run")?CanonicalTrace.read(new String(RunArtifacts.boundedRead(Path.of(options.get("scenario"))),StandardCharsets.UTF_8),ChaosScenario.class):ChaosScenarios.campaign(Long.parseLong(options.get("seed")));
                    var result=new ScenarioRunner().run(scenario);RunArtifacts.writeNew(Path.of(options.get("output")),result,options.get("commit"));
                    System.out.println(CanonicalTrace.beanJson(Map.of("passed",result.passed(),"events",result.trace().size(),"checker",result.checker(),"failure",result.failure())));yield result.passed()?0:1;
                }
                case "replay" -> {
                    require(options,Set.of("input"));var report=ReplayVerifier.verify(Path.of(options.get("input")));System.out.println(CanonicalTrace.beanJson(report));yield report.matches()?0:1;
                }
                case "campaign" -> {
                    require(options,Set.of("start-seed","seeds","output","commit","budget-seconds"));
                    var summary=ChaosCampaign.run(Long.parseLong(options.get("start-seed")),Integer.parseInt(options.get("seeds")),Path.of(options.get("output")),options.get("commit"),Math.multiplyExact(Long.parseLong(options.get("budget-seconds")),1000));
                    System.out.println(CanonicalTrace.beanJson(summary));yield summary.outcome().equals("PASS")?0:1;
                }
                default -> throw new IllegalArgumentException("Commands: run, materialize, replay, campaign");
            };
        } catch(Exception invalid){System.err.println(invalid.getClass().getSimpleName()+": "+invalid.getMessage());return 2;}
    }
    private static void require(Map<String,String> options,Set<String> expected){if(!options.keySet().equals(expected))throw new IllegalArgumentException("Required options: "+new TreeSet<>(expected));}
}
