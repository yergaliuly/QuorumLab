package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.checker.LinearizabilityChecker;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioHistoryTest {
    @Test void typedJsonRoundtripAndConcurrentCasProduceCheckedHistory() {
        var actions=new ArrayList<ScenarioAction>();actions.add(new ScenarioAction.Advance(300));actions.add(new ScenarioAction.Bind("leader",ScenarioAction.Selector.LEADER));
        actions.add(ScenarioAction.Invoke.command("one","leader",KvCommand.cas(new UUID(1,1),1,"x",0,Bytes.copyOf(new byte[]{1}))));
        actions.add(new ScenarioAction.Wait("leader",ScenarioAction.Condition.READY,1000));
        actions.add(ScenarioAction.Invoke.command("two","leader",KvCommand.cas(new UUID(1,2),1,"x",0,Bytes.copyOf(new byte[]{2}))));
        actions.add(new ScenarioAction.Await("two",1000,false));actions.add(new ScenarioAction.Await("one",1000,false));
        var scenario=ChaosScenario.of(9,actions);assertEquals(scenario,CanonicalTrace.read(CanonicalTrace.beanJson(scenario),ChaosScenario.class));
        var result=new ScenarioRunner().run(scenario);assertTrue(result.passed(),result.failure());assertEquals(2,result.history().size());
        assertEquals(1,result.history().stream().filter(h->h.result().orElseThrow().code()==KvResult.Code.OK).count());
        assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,result.checker().verdict());
        assertTrue(result.history().getFirst().invokedAt()>result.history().getLast().invokedAt(),"Responses were awaited in reverse invocation order");
    }
    @Test void checkerBudgetExhaustionAndWaitExhaustionCannotBecomePass() {
        var original=ReplayTest.scenario();var scenario=new ChaosScenario(1,original.seed(),original.timing(),original.maxSessions(),1,original.actions());
        var result=new ScenarioRunner().run(scenario);assertEquals(LinearizabilityChecker.Verdict.INCONCLUSIVE,result.checker().verdict());assertFalse(result.passed());
        var wait=new ScenarioRunner().run(ChaosScenario.of(42,List.of(new ScenarioAction.Wait("a",ScenarioAction.Condition.SNAPSHOT,2))));
        assertFalse(wait.passed());assertTrue(wait.failure().contains("budget"));
    }
    @Test void actionValidationRejectsUnknownTypesAndOversizedWork() {
        assertThrows(IllegalArgumentException.class,()->new ScenarioAction.Advance(20_001));
        assertThrows(IllegalArgumentException.class,()->new ScenarioAction.Invoke("t","a","not-base64"));
        String json=CanonicalTrace.beanJson(ReplayTest.scenario()).replace("\"advance\"","\"shell\"");
        assertThrows(IllegalArgumentException.class,()->CanonicalTrace.read(json,ChaosScenario.class));
    }
}
