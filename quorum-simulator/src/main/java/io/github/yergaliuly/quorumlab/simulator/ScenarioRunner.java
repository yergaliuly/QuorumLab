package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.checker.*;
import io.github.yergaliuly.quorumlab.client.ClientReply;
import java.util.*;

/** Runs a bounded script with no wall clock. Captures failures without converting them to success. */
public final class ScenarioRunner {
    public static final List<NodeId> VOTERS=List.of(new NodeId("a"),new NodeId("b"),new NodeId("c"));
    public record RunResult(ChaosScenario scenario,List<TraceEntry> trace,List<HistoryOperation> history,
                            LinearizabilityChecker.Result checker,Map<String,KvImage> images,String failure) {
        public RunResult {trace=List.copyOf(trace);history=List.copyOf(history);images=Collections.unmodifiableMap(new TreeMap<>(images));Objects.requireNonNull(failure);}
        public boolean passed(){return failure.isEmpty() && checker.verdict()==LinearizabilityChecker.Verdict.LINEARIZABLE;}
    }
    public RunResult run(ChaosScenario scenario) {
        var simulation=new KvSimulation(VOTERS,scenario.seed(),scenario.timing(),scenario.maxSessions());var raft=simulation.raft();
        var aliases=new HashMap<String,NodeId>();VOTERS.forEach(n->aliases.put(n.value(),n));
        var tickets=new HashMap<String,KvSimulation.Ticket>();var replies=new HashMap<String,ClientReply>();var usedTickets=new HashSet<String>();String failure="";
        try {
            for(var action:scenario.actions()) {
                raft.recordAction("action",action);
                switch(action) {
                    case ScenarioAction.Advance x -> raft.runSteps(x.steps());
                    case ScenarioAction.Elect x -> {
                        int remaining=x.steps();while(readyLeader(raft).isEmpty() && remaining-->0)if(!raft.step())break;
                        aliases.put(x.alias(),readyLeader(raft).orElseThrow(()->new IllegalStateException("Election budget exhausted")));
                        raft.recordAction("binding",Map.of("alias",x.alias(),"node",aliases.get(x.alias())));
                    }
                    case ScenarioAction.Bind x -> {
                        var leader=raft.leaders().stream().max(Comparator.comparingLong((NodeId n)->raft.status(n).hardState().currentTerm()).thenComparing(NodeId::value)).orElseThrow(()->new IllegalStateException("No leader to bind"));
                        aliases.put(x.alias(),x.selector()==ScenarioAction.Selector.LEADER?leader:VOTERS.stream().filter(n->!n.equals(leader)).findFirst().orElseThrow());
                        raft.recordAction("binding",Map.of("alias",x.alias(),"node",aliases.get(x.alias())));
                    }
                    case ScenarioAction.Invoke x -> {
                        if(!usedTickets.add(x.ticket()))throw new IllegalArgumentException("Ticket reused: "+x.ticket());
                        tickets.put(x.ticket(),simulation.submit(node(aliases,x.node()),CommandCodec.decode(Base64.getDecoder().decode(x.commandBase64()))));
                    }
                    case ScenarioAction.Await x -> {
                        var ticket=tickets.remove(x.ticket());if(ticket==null)throw new IllegalArgumentException("Unknown ticket: "+x.ticket());
                        replies.put(x.ticket(),simulation.await(ticket,x.steps(),x.loseResponse()));
                    }
                    case ScenarioAction.ExpectReply x -> {
                        var reply=replies.get(x.ticket());boolean matches=switch(x.kind()) {
                            case COMPLETED -> reply instanceof ClientReply.Completed;
                            case RETRY -> reply instanceof ClientReply.Retry;
                            case UNKNOWN -> reply instanceof ClientReply.Retry retry && retry.reason()==ClientReply.Reason.OUTCOME_UNKNOWN;
                        };
                        if(!matches)throw new AssertionError("Expected "+x.kind()+" for "+x.ticket()+", got "+reply);
                    }
                    case ScenarioAction.Wait x -> {
                        var node=node(aliases,x.node());int remaining=x.steps();
                        while(!condition(raft,node,x.condition()) && remaining-->0)if(!raft.step())break;
                        if(!condition(raft,node,x.condition()))throw new IllegalStateException("Wait budget exhausted: "+x.node()+" "+x.condition());
                    }
                    case ScenarioAction.Link x -> raft.setLink(node(aliases,x.from()),node(aliases,x.to()),x.enabled());
                    case ScenarioAction.Network x -> raft.network(node(aliases,x.from()),node(aliases,x.to()),x.profile());
                    case ScenarioAction.Isolate x -> raft.isolate(node(aliases,x.node()));
                    case ScenarioAction.Heal ignored -> raft.heal();
                    case ScenarioAction.ReliableNetwork ignored -> raft.reliableNetwork();
                    case ScenarioAction.Pause x -> raft.pause(node(aliases,x.node()));
                    case ScenarioAction.Resume x -> raft.resume(node(aliases,x.node()));
                    case ScenarioAction.Crash x -> raft.crash(node(aliases,x.node()),x.publishPending());
                    case ScenarioAction.Restart x -> raft.restart(node(aliases,x.node()));
                    case ScenarioAction.DiskFailure x -> raft.diskFault(node(aliases,x.node()),x.fault());
                    case ScenarioAction.DiskDelay x -> raft.diskDelays(node(aliases,x.node()),x.write(),x.force(),x.publish());
                    case ScenarioAction.Snapshot x -> raft.injectEvent(node(aliases,x.node()),new RaftEvent.RequestSnapshot(),0);
                }
            }
        } catch(RuntimeException | AssertionError invalid){failure=invalid.getClass().getSimpleName()+": "+invalid.getMessage();}
        var history=simulation.history();var checker=new LinearizabilityChecker(scenario.maxSessions(),scenario.checkerBudget()).check(history);
        var images=new TreeMap<String,KvImage>();for(var node:VOTERS)images.put(node.value(),simulation.image(node));
        return new RunResult(scenario,raft.traceEntries(),history,checker,images,failure);
    }
    private static NodeId node(Map<String,NodeId> aliases,String name){var node=aliases.get(name);if(node==null)throw new IllegalArgumentException("Unknown node alias: "+name);return node;}
    private static Optional<NodeId> readyLeader(RaftSimulation raft) {
        var leaders=raft.leaders();if(leaders.size()!=1 || !raft.readyForProposal(leaders.getFirst()))return Optional.empty();return Optional.of(leaders.getFirst());
    }
    private static boolean condition(RaftSimulation raft,NodeId node,ScenarioAction.Condition condition) {
        return switch(condition) {
            case READY -> raft.readyForProposal(node);
            case BUFFERED -> raft.diskPhase(node)==DiskPhase.BUFFERED;
            case FORCED -> raft.diskPhase(node)==DiskPhase.FORCED;
            case PUBLISHED -> raft.diskPhase(node)==DiskPhase.PUBLISHED;
            case RESTORING -> raft.diskPhase(node)==DiskPhase.RESTORING;
            case FAILED -> raft.status(node).role()==RaftNode.Role.FAILED;
            case SNAPSHOT -> raft.snapshot(node).isPresent();
        };
    }
}
