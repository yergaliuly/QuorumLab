package io.github.yergaliuly.quorumlab.simulator;

import java.util.*;

public record ChaosScenario(int schema,long seed,RaftSimulation.Timing timing,int maxSessions,long checkerBudget,List<ScenarioAction> actions) {
    public static final int SCHEMA=1;
    public ChaosScenario {
        Objects.requireNonNull(timing);actions=List.copyOf(actions);
        if(schema!=SCHEMA || maxSessions<1 || maxSessions>1000 || checkerBudget<1 || checkerBudget>2_000_000 || actions.size()>200)throw new IllegalArgumentException("Unsupported schema or scenario limits");
        long work=actions.stream().mapToLong(a->switch(a){case ScenarioAction.Advance x->x.steps();case ScenarioAction.Await x->x.steps();case ScenarioAction.Wait x->x.steps();case ScenarioAction.Elect x->x.steps();default->0;}).sum();
        if(work>100_000 || actions.stream().filter(ScenarioAction.Invoke.class::isInstance).count()>18)throw new IllegalArgumentException("Scenario budget exceeded");
    }
    public static ChaosScenario of(long seed,List<ScenarioAction> actions){return new ChaosScenario(SCHEMA,seed,new RaftSimulation.Timing(100,200,20,5,10,5),20,200_000,actions);}
}
