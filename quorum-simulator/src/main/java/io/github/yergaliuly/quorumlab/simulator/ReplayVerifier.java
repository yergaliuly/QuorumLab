package io.github.yergaliuly.quorumlab.simulator;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** MATCH means exact reproduction, including reproduction of a failure; it never implies PASS. */
public final class ReplayVerifier {
    public record Report(boolean matches,long events,String detail){}
    private static final Set<String> FILES=Set.of("scenario.json","trace.jsonl","history.json","checker.json","state.json","result.json");
    private ReplayVerifier(){}
    public static Report verify(Path input) {
        try {
            var manifest=CanonicalTrace.read(new String(RunArtifacts.boundedRead(input.resolve("manifest.json")),StandardCharsets.UTF_8),RunArtifacts.Manifest.class);
            if(manifest.schema()!=ChaosScenario.SCHEMA || !manifest.build().equals(BuildFingerprint.current()) || !manifest.dependencies().equals(BuildFingerprint.dependencies()))return mismatch("Incompatible schema/build/dependencies");
            if(!manifest.sha256().keySet().equals(FILES) || manifest.events()<0)return mismatch("Invalid manifest file set/count");
            var saved=new TreeMap<String,byte[]>();
            for(String file:new TreeSet<>(FILES)) {
                byte[] bytes=RunArtifacts.boundedRead(input.resolve(file));if(!BuildFingerprint.sha256(bytes).equals(manifest.sha256().get(file)))return mismatch("Artifact checksum mismatch: "+file);saved.put(file,bytes);
            }
            var scenario=CanonicalTrace.read(new String(saved.get("scenario.json"),StandardCharsets.UTF_8),ChaosScenario.class);
            var rerun=new ScenarioRunner().run(scenario);var actual=RunArtifacts.content(rerun);
            if(rerun.trace().size()!=manifest.events())return mismatch("trace event count differs");
            for(String file:new TreeSet<>(FILES))if(!Arrays.equals(saved.get(file),actual.get(file)))return mismatch("Exact replay differs: "+file);
            String outcome=rerun.passed()?"PASS":rerun.failure().isEmpty()?rerun.checker().verdict().name():"FAILURE";
            if(!outcome.equals(manifest.outcome()))return mismatch("Manifest outcome differs");
            return new Report(true,rerun.trace().size(),"MATCH / "+outcome);
        } catch(Exception invalid){return mismatch(invalid.getClass().getSimpleName()+": "+invalid.getMessage());}
    }
    private static Report mismatch(String detail){return new Report(false,0,detail);}
}
