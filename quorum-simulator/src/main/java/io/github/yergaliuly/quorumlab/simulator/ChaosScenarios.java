package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;
import static io.github.yergaliuly.quorumlab.simulator.ScenarioAction.*;

/** Versioned campaign generator. The materialized actions, not just the generator seed, are persisted. */
public final class ChaosScenarios {
    public static final String GENERATOR="chaos-v1";
    public static final List<String> CASES=List.of("partition-heal","duplicate-reorder","directed-partition","pause-resume",
            "crash-buffered","crash-forced","lost-response-retry","concurrent-cas","interrupted-snapshot","all-node-restart");
    private ChaosScenarios(){}
    public static ChaosScenario campaign(long seed) {
        int variant=Math.floorMod(seed,CASES.size());var random=new Random(seed^0x43414d504149474eL);
        UUID client=new UUID(random.nextLong(),random.nextLong());byte[] value=new byte[16];random.nextBytes(value);String key="key-"+random.nextInt(4);
        var actions=new ArrayList<ScenarioAction>();actions.add(new Elect("leader",1500));actions.add(new Bind("follower",Selector.FOLLOWER));
        var initial=KvCommand.put(client,1,key,Bytes.copyOf(value));operation(actions,"put",initial,false,true);
        var second=KvCommand.put(client,2,key,Bytes.copyOf(new byte[]{(byte)random.nextInt(256)}));
        switch(variant) {
            case 0 -> {
                actions.add(new Isolate("leader"));operation(actions,"minority-read",KvCommand.get(key),false,false);actions.add(new ExpectReply("minority-read",ReplyKind.UNKNOWN));actions.add(new Heal());
            }
            case 1 -> {
                for(String from:List.of("a","b","c"))for(String to:List.of("a","b","c"))if(!from.equals(to))actions.add(new Network(from,to,new NetworkProfile(500+random.nextInt(1000),5000,1,45)));
                operation(actions,"noisy",second,false,false);actions.add(new ReliableNetwork());
            }
            case 2 -> {
                actions.add(new Link("leader","follower",false));operation(actions,"asymmetric",second,false,true);actions.add(new Heal());
            }
            case 3 -> {
                actions.add(new Pause("follower"));operation(actions,"paused",second,false,true);actions.add(new Advance(80));actions.add(new Resume("follower"));
            }
            case 4,5 -> {
                actions.add(new Isolate("leader"));actions.add(Invoke.command("crashed","leader",second));
                actions.add(new Wait("leader",variant==4?Condition.BUFFERED:Condition.FORCED,1000));actions.add(new Crash("leader",false));
                actions.add(new Await("crashed",0,false));actions.add(new ExpectReply("crashed",ReplyKind.UNKNOWN));actions.add(new Restart("leader"));actions.add(new Heal());
            }
            case 6 -> {
                operation(actions,"lost",second,true,false);actions.add(new ExpectReply("lost",ReplyKind.UNKNOWN));operation(actions,"retry",second,false,true);
            }
            case 7 -> {
                var cas=KvCommand.cas(client,2,key,2,Bytes.copyOf(new byte[]{9}));
                actions.add(new Wait("leader",Condition.READY,1000));actions.add(Invoke.command("cas-one","leader",cas));
                actions.add(new Wait("leader",Condition.READY,1000));actions.add(Invoke.command("cas-two","leader",KvCommand.cas(new UUID(99,seed),1,key,2,Bytes.copyOf(new byte[]{8}))));
                actions.add(new Await("cas-two",1000,false));actions.add(new Await("cas-one",1000,false));
                actions.add(new ExpectReply("cas-one",ReplyKind.COMPLETED));actions.add(new ExpectReply("cas-two",ReplyKind.COMPLETED));operation(actions,"cas-retry",cas,false,true);
            }
            case 8 -> {
                actions.add(new Crash("follower",false));operation(actions,"snapshot-put",second,false,true);actions.add(new Advance(80));
                actions.add(new Snapshot("leader"));actions.add(new Wait("leader",Condition.SNAPSHOT,1000));actions.add(new Advance(30));
                actions.add(new Restart("follower"));actions.add(new Wait("follower",Condition.RESTORING,2000));actions.add(new Crash("follower",false));actions.add(new Restart("follower"));
            }
            case 9 -> {
                actions.add(new Isolate("leader"));actions.add(new DiskFailure("leader",DiskFault.FORCED_PARTIAL_TAIL));actions.add(Invoke.command("partial","leader",second));
                actions.add(new Wait("leader",Condition.FAILED,1000));actions.add(new Await("partial",0,false));actions.add(new ExpectReply("partial",ReplyKind.UNKNOWN));
                for(String node:List.of("a","b","c"))actions.add(new Crash(node,false));for(String node:List.of("a","b","c"))actions.add(new Restart(node));actions.add(new Heal());
            }
            default -> throw new AssertionError();
        }
        actions.add(new Advance(250));actions.add(new Elect("leader",2000));operation(actions,"read",KvCommand.get(key),false,true);
        return ChaosScenario.of(seed,actions);
    }
    private static void operation(List<ScenarioAction> actions,String ticket,KvCommand command,boolean lost,boolean completed) {
        actions.add(new Wait("leader",Condition.READY,1000));actions.add(Invoke.command(ticket,"leader",command));actions.add(new Await(ticket,completed||lost?1000:250,lost));
        if(completed)actions.add(new ExpectReply(ticket,ReplyKind.COMPLETED));
    }
}
