package io.github.yergaliuly.quorumlab.simulator;

import java.nio.file.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ChaosCampaignTest {
    @TempDir Path directory;
    @Test void actualExecutedRowsMatchSummaryAndCannotOverwrite()throws Exception {
        var path=directory.resolve("campaign");var result=ChaosCampaign.run(0,3,path,"0".repeat(40),60_000);
        assertEquals("PASS",result.outcome());assertEquals(3,result.executed());assertEquals(3,result.passed());
        assertEquals(3,Files.readAllLines(path.resolve("seeds.jsonl")).size());
        assertEquals(BuildFingerprint.sha256(Files.readAllBytes(path.resolve("seeds.jsonl"))),result.rowsSha256());
        assertThrows(FileAlreadyExistsException.class,()->ChaosCampaign.run(0,3,path,"0".repeat(40),60_000));
    }
    @Test void exhaustedWallBudgetReportsIncompleteWithActualZeroSeeds()throws Exception {
        var clock=new AtomicLong();var report=ChaosCampaign.run(0,100,directory.resolve("budget"),"0".repeat(40),1,()->clock.getAndAdd(2_000_000),ChaosScenarios::campaign);
        assertEquals("INCOMPLETE",report.outcome());assertEquals(0,report.executed());assertEquals(100,report.requested());
    }
    @Test void checkerInconclusiveSavesCaseAndStopsWithoutPass()throws Exception {
        var report=ChaosCampaign.run(0,5,directory.resolve("inconclusive"),"0".repeat(40),60_000,System::nanoTime,seed->{
            var scenario=ChaosScenarios.campaign(seed);return new ChaosScenario(1,seed,scenario.timing(),20,1,scenario.actions());
        });
        assertEquals("INCONCLUSIVE",report.outcome());assertEquals(1,report.executed());assertEquals(0,report.passed());
        assertTrue(Files.isRegularFile(directory.resolve("inconclusive/cases/seed-0/manifest.json")));
        assertTrue(ReplayVerifier.verify(directory.resolve("inconclusive/cases/seed-0")).matches());
    }
    @Test void cliRejectsMissingDuplicateOrUnknownOptions() {
        assertEquals(2,ChaosMain.execute(new String[]{"run"}));
        assertEquals(2,ChaosMain.execute(new String[]{"replay","--input","x","--input","y"}));
        assertEquals(2,ChaosMain.execute(new String[]{"campaign","--shell","anything"}));
    }
}
