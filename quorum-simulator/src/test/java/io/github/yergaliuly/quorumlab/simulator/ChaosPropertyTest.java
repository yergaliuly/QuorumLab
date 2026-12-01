package io.github.yergaliuly.quorumlab.simulator;

import net.jqwik.api.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ChaosPropertyTest {
    @Provide Arbitrary<Long> campaignSeeds(){return Arbitraries.longs().between(0,99);}
    /** Exhaustive finite generator guarantees all 100 distinct seeds, not 100 potentially repeated draws. */
    @Property(tries=100,generation=GenerationMode.EXHAUSTIVE,seed="20261201")
    void hundredSeedsPreserveSafetyAndIndependentClientHistory(@ForAll("campaignSeeds") long seed)throws Exception {
        var result=new ScenarioRunner().run(ChaosScenarios.campaign(seed));
        if(!result.passed()) {
            Path output=Path.of("build/reports/chaos/failures/seed-"+seed+"-"+UUID.randomUUID());
            RunArtifacts.writeNew(output,result,System.getProperty("quorumlab.commit","0".repeat(40)));
        }
        assertTrue(result.passed(),()->"seed="+seed+" "+result.failure()+" "+result.checker());
        assertTrue(result.history().stream().filter(h->h.result().isPresent()).count()>=2);
    }
}
