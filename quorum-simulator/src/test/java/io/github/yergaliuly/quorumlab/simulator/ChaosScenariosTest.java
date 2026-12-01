package io.github.yergaliuly.quorumlab.simulator;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class ChaosScenariosTest {
    @ParameterizedTest @ValueSource(longs={0,1,2,3,4,5,6,7,8,9})
    void eachFaultFamilyHasObservedCompletedAndCheckedOperations(long seed) {
        var result=new ScenarioRunner().run(ChaosScenarios.campaign(seed));assertTrue(result.passed(),()->result.failure()+" / "+result.checker());
        assertTrue(result.history().stream().filter(h->h.result().isPresent()).count()>=2);
        assertFalse(result.trace().isEmpty());
    }
}
