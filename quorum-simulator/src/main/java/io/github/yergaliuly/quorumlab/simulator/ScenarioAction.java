package io.github.yergaliuly.quorumlab.simulator;

import com.fasterxml.jackson.annotation.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;

/** Closed script vocabulary. No reflection class names, file paths or executable snippets in scripts. */
@JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="action")
@JsonSubTypes({
    @JsonSubTypes.Type(value=ScenarioAction.Advance.class,name="advance"),@JsonSubTypes.Type(value=ScenarioAction.Bind.class,name="bind"),
    @JsonSubTypes.Type(value=ScenarioAction.Invoke.class,name="invoke"),@JsonSubTypes.Type(value=ScenarioAction.Await.class,name="await"),
    @JsonSubTypes.Type(value=ScenarioAction.Wait.class,name="wait"),@JsonSubTypes.Type(value=ScenarioAction.Link.class,name="link"),
    @JsonSubTypes.Type(value=ScenarioAction.Network.class,name="network"),@JsonSubTypes.Type(value=ScenarioAction.Isolate.class,name="isolate"),
    @JsonSubTypes.Type(value=ScenarioAction.Heal.class,name="heal"),@JsonSubTypes.Type(value=ScenarioAction.ReliableNetwork.class,name="reliable-network"),
    @JsonSubTypes.Type(value=ScenarioAction.Pause.class,name="pause"),@JsonSubTypes.Type(value=ScenarioAction.Resume.class,name="resume"),
    @JsonSubTypes.Type(value=ScenarioAction.Crash.class,name="crash"),@JsonSubTypes.Type(value=ScenarioAction.Restart.class,name="restart"),
    @JsonSubTypes.Type(value=ScenarioAction.DiskFailure.class,name="disk-failure"),@JsonSubTypes.Type(value=ScenarioAction.DiskDelay.class,name="disk-delay"),
    @JsonSubTypes.Type(value=ScenarioAction.Snapshot.class,name="snapshot"),@JsonSubTypes.Type(value=ScenarioAction.Elect.class,name="elect"),
    @JsonSubTypes.Type(value=ScenarioAction.ExpectReply.class,name="expect-reply")
})
public sealed interface ScenarioAction {
    enum Selector { LEADER, FOLLOWER }
    enum Condition { READY, BUFFERED, FORCED, PUBLISHED, RESTORING, FAILED, SNAPSHOT }
    enum ReplyKind { COMPLETED, UNKNOWN, RETRY }
    record Advance(int steps) implements ScenarioAction {public Advance{budget(steps);}}
    record Bind(String alias,Selector selector) implements ScenarioAction {public Bind{name(alias);Objects.requireNonNull(selector);if(Set.of("a","b","c").contains(alias))throw new IllegalArgumentException("Reserved node name");}}
    record Invoke(String ticket,String node,String commandBase64) implements ScenarioAction {
        public Invoke {name(ticket);name(node);if(commandBase64==null || commandBase64.length()>90_000)throw new IllegalArgumentException("Invalid command length");CommandCodec.decode(Base64.getDecoder().decode(commandBase64));}
        public static Invoke command(String ticket,String node,KvCommand command){return new Invoke(ticket,node,Base64.getEncoder().encodeToString(CommandCodec.encode(command)));}
    }
    record Await(String ticket,int steps,boolean loseResponse) implements ScenarioAction {public Await{name(ticket);budget(steps);}}
    record Wait(String node,Condition condition,int steps) implements ScenarioAction {public Wait{name(node);Objects.requireNonNull(condition);budget(steps);}}
    record Link(String from,String to,boolean enabled) implements ScenarioAction {public Link{name(from);name(to);}}
    record Network(String from,String to,NetworkProfile profile) implements ScenarioAction {public Network{name(from);name(to);Objects.requireNonNull(profile);}}
    record Isolate(String node) implements ScenarioAction {public Isolate{name(node);}}
    record Heal() implements ScenarioAction {}
    record ReliableNetwork() implements ScenarioAction {}
    record Pause(String node) implements ScenarioAction {public Pause{name(node);}}
    record Resume(String node) implements ScenarioAction {public Resume{name(node);}}
    record Crash(String node,boolean publishPending) implements ScenarioAction {public Crash{name(node);}}
    record Restart(String node) implements ScenarioAction {public Restart{name(node);}}
    record DiskFailure(String node,DiskFault fault) implements ScenarioAction {public DiskFailure{name(node);Objects.requireNonNull(fault);}}
    record DiskDelay(String node,long write,long force,long publish) implements ScenarioAction {
        public DiskDelay{name(node);if(write<0 || force<0 || publish<0 || write>1_000_000_000_000L || force>1_000_000_000_000L || publish>1_000_000_000_000L)throw new IllegalArgumentException("Invalid disk delays");}
    }
    record Snapshot(String node) implements ScenarioAction {public Snapshot{name(node);}}
    record Elect(String alias,int steps) implements ScenarioAction {public Elect{name(alias);budget(steps);if(Set.of("a","b","c").contains(alias))throw new IllegalArgumentException("Reserved node name");}}
    record ExpectReply(String ticket,ReplyKind kind) implements ScenarioAction {public ExpectReply{name(ticket);Objects.requireNonNull(kind);}}
    private static void name(String name){if(name==null || !name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,31}"))throw new IllegalArgumentException("Invalid script name");}
    private static void budget(int steps){if(steps<0 || steps>20_000)throw new IllegalArgumentException("Action budget must be 0..20000");}
}
