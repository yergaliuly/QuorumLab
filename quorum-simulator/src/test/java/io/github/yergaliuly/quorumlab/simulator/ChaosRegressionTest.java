package io.github.yergaliuly.quorumlab.simulator;

import java.nio.file.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ChaosRegressionTest {
    @ParameterizedTest @ValueSource(ints={0,1,2,3,4,5,6,7,8,9})
    void savedFullTraceReplaysExactlyOnThisBuild(int seed)throws Exception {
        var resource=getClass().getResource("/regressions/seed-"+seed+"/manifest.json");assertNotNull(resource);
        var input=Path.of(resource.toURI()).getParent();var report=ReplayVerifier.verify(input);
        assertTrue(report.matches(),report.detail());assertEquals("MATCH / PASS",report.detail());assertTrue(report.events()>100);
    }
}
