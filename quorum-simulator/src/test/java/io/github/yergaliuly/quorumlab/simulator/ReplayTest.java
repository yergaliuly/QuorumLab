package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.kv.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReplayTest {
    @TempDir Path directory;
    static ChaosScenario scenario() {
        var put=KvCommand.put(new UUID(1,2),1,"x",Bytes.copyOf(new byte[]{1,2}));
        return ChaosScenario.of(42,List.of(new ScenarioAction.Advance(300),new ScenarioAction.Bind("leader",ScenarioAction.Selector.LEADER),
                ScenarioAction.Invoke.command("put","leader",put),new ScenarioAction.Await("put",1000,true),
                ScenarioAction.Invoke.command("retry","leader",put),new ScenarioAction.Await("retry",1000,false),
                ScenarioAction.Invoke.command("read","leader",KvCommand.get("x")),new ScenarioAction.Await("read",1000,false)));
    }
    Path save()throws Exception {
        var result=new ScenarioRunner().run(scenario());assertTrue(result.passed(),result.failure());
        var output=directory.resolve("case");RunArtifacts.writeNew(output,result,"e1c46292c1cc2df75341913b84aa19933be5a4a9");return output;
    }
    @Test void exactReplayIncludesLostOutcomeAndFullPayload()throws Exception {
        var output=save();var report=ReplayVerifier.verify(output);assertTrue(report.matches(),report.detail());
        var result=new ScenarioRunner().run(scenario());assertTrue(result.history().getFirst().completedAt().isEmpty());
        assertTrue(result.trace().stream().anyMatch(e->e.kind().equals("client-invoke") && e.payload().contains("AQI=")));
        assertEquals(result.trace().size(),report.events());
    }
    @Test void tamperedTraceFailsEvenWhenFinalKvWouldMatch()throws Exception {
        var output=save();var file=output.resolve("trace.jsonl");var trace=Files.readString(file);Files.writeString(file,trace.replaceFirst("client-invoke","client-TAMPER"));
        // Updating the manifest digest defeats a checksum-only verifier, but must not defeat replay.
        rehash(output,"trace.jsonl");var report=ReplayVerifier.verify(output);assertFalse(report.matches());assertTrue(report.detail().contains("trace"));
    }
    @Test void changingActionWithRecomputedDigestCannotPassReplay()throws Exception {
        var output=save();var file=output.resolve("scenario.json");Files.writeString(file,Files.readString(file).replace("\"seed\":42","\"seed\":43"));rehash(output,"scenario.json");
        assertFalse(ReplayVerifier.verify(output).matches());
    }
    @Test void incompatibleBuildOrSchemaIsRejectedBeforeExecution()throws Exception {
        var output=save();var file=output.resolve("manifest.json");String manifest=Files.readString(file);
        Files.writeString(file,manifest.replace(BuildFingerprint.current(),"0".repeat(64)));assertFalse(ReplayVerifier.verify(output).matches());
        Files.writeString(file,manifest.replace("\"schema\":1","\"schema\":99"));assertFalse(ReplayVerifier.verify(output).matches());
    }
    @Test void missingArtifactAndOverwriteAreRefused()throws Exception {
        var output=save();assertThrows(FileAlreadyExistsException.class,()->RunArtifacts.writeNew(output,new ScenarioRunner().run(scenario()),"0".repeat(40)));
        Files.delete(output.resolve("history.json"));assertFalse(ReplayVerifier.verify(output).matches());
    }
    @Test void runtimeFailureRetainsPartialTraceAndUnfinishedInvocation()throws Exception {
        var actions=new ArrayList<>(scenario().actions().subList(0,3));actions.add(new ScenarioAction.Restart("leader"));
        var result=new ScenarioRunner().run(ChaosScenario.of(42,actions));assertFalse(result.passed());assertFalse(result.trace().isEmpty());
        assertEquals(1,result.history().size());assertTrue(result.history().getFirst().result().isEmpty());
        var output=directory.resolve("failed");RunArtifacts.writeNew(output,result,"0".repeat(40));
        assertTrue(ReplayVerifier.verify(output).matches(),"A reproduced failure is MATCH, never PASS");
    }
    @Test void fingerprintOrdersClassNamesWithoutDependingOnPackaging() {
        var first=new LinkedHashMap<String,byte[]>();first.put("b.class",new byte[]{2});first.put("a.class",new byte[]{1});
        var second=new LinkedHashMap<String,byte[]>();second.put("a.class",new byte[]{1});second.put("b.class",new byte[]{2});
        assertEquals(BuildFingerprint.digestClasses(first),BuildFingerprint.digestClasses(second));second.put("b.class",new byte[]{3});
        assertNotEquals(BuildFingerprint.digestClasses(first),BuildFingerprint.digestClasses(second));
    }
    static void rehash(Path output,String name)throws Exception {
        var manifest=(com.fasterxml.jackson.databind.node.ObjectNode)CanonicalTrace.tree(Files.readString(output.resolve("manifest.json")));
        ((com.fasterxml.jackson.databind.node.ObjectNode)manifest.get("sha256")).put(name,BuildFingerprint.sha256(Files.readAllBytes(output.resolve(name))));
        Files.writeString(output.resolve("manifest.json"),manifest.toString());
    }
}
