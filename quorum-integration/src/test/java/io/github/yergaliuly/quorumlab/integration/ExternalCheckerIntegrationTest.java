package io.github.yergaliuly.quorumlab.integration;

import com.fasterxml.jackson.databind.*;
import io.github.yergaliuly.quorumlab.checker.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.simulator.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** Independent Go executable; required separate externalTest gate must never silently skip missing tools. */
@Tag("external") @Timeout(180)
class ExternalCheckerIntegrationTest {
    static Path checker,reports;
    static final ObjectMapper JSON=new ObjectMapper();
    @BeforeAll static void setup()throws Exception {
        checker=Path.of(Objects.requireNonNull(System.getProperty("quorumlab.externalChecker"),"External checker required"));
        assertTrue(checker.isAbsolute() && Files.isRegularFile(checker) && Files.isExecutable(checker),"External checker must be an actual executable");
        Path root=Path.of(System.getProperty("quorumlab.externalReports"));Files.createDirectories(root);reports=Files.createTempDirectory(root,"run-");
    }
    @Test void hundredFaultHistoriesAgreeWithIndependentJavaAndGoModels()throws Exception {
        var summary=JSON.createArrayNode();
        for(long seed=0;seed<100;seed++) {
            var scenario=ChaosScenarios.campaign(seed);var result=new ScenarioRunner().run(scenario);assertTrue(result.passed(),result.failure());
            var history=new ExternalHistory(1,scenario.maxSessions(),result.history());var report=verify("seed-"+seed,history,"Ok");
            summary.addObject().put("seed",seed).put("java",result.checker().verdict().name()).put("go",report.path("verdict").asText()).put("historySha256",report.path("historySha256").asText());
            Files.writeString(reports.resolve("cross-check.json"),JSON.writeValueAsString(summary)); // Complete prefix retained on a later failure.
        }
        assertEquals(100,summary.size());
    }
    @Test void externalCheckerRejectsLostAcknowledgedWriteAndAcceptsTrulyUnknownOutcome()throws Exception {
        var command=KvCommand.put(new UUID(1,1),1,"x",Bytes.copyOf(new byte[]{7}));var lostRead=HistoryOperation.completed(2,3,4,KvCommand.get("x"),KvResult.of(KvResult.Code.KEY_NOT_FOUND,0));
        var negative=new ExternalHistory(1,20,List.of(HistoryOperation.completed(1,1,2,command,KvResult.of(KvResult.Code.OK,2)),lostRead));
        assertEquals(LinearizabilityChecker.Verdict.VIOLATION,new LinearizabilityChecker(20,10000).check(negative.operations()).verdict());verify("lost-acknowledged",negative,"Illegal");
        var unknown=new ExternalHistory(1,20,List.of(HistoryOperation.pending(1,1,command),lostRead,
                HistoryOperation.completed(3,5,6,KvCommand.get("x"),new KvResult(KvResult.Code.OK,Optional.of(command.value()),9))));
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,new LinearizabilityChecker(20,10000).check(unknown.operations()).verdict());verify("unknown-after-timeout",unknown,"Ok");
    }
    private static JsonNode verify(String name,ExternalHistory history,String expected)throws Exception {
        Path directory=Files.createDirectory(reports.resolve(name));Path input=directory.resolve("history.json"),report=directory.resolve("report.json"),html=directory.resolve("history.html");
        Files.write(input,ExternalHistoryCodec.encode(history));
        var process=new ProcessBuilder(checker.toString(),"--history",input.toString(),"--report",report.toString(),"--html",html.toString(),"--timeout-ms","2000")
                .redirectError(directory.resolve("stderr.log").toFile()).redirectOutput(directory.resolve("stdout.json").toFile()).start();
        if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();assertTrue(process.waitFor(5,TimeUnit.SECONDS));fail("External process deadline exceeded: "+directory);}
        assertEquals(expected.equals("Ok")?0:1,process.exitValue(),()->"Artifacts: "+directory);
        var output=JSON.readTree(Files.readAllBytes(report));assertEquals(expected,output.path("verdict").asText());assertEquals(history.operations().size(),output.path("operations").asInt());
        assertEquals(BuildFingerprint.sha256(Files.readAllBytes(input)),output.path("historySha256").asText());assertTrue(Files.size(html)>1000);return output;
    }
}
