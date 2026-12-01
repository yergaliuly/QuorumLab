package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.io.*;
import io.github.yergaliuly.quorumlab.storage.snapshot.*;
import io.github.yergaliuly.quorumlab.storage.wal.VirtualWal;

/** Three-node deterministic lab with independent durable-log and applied-prefix safety checks. */
public final class RaftSimulation {
    public record Timing(long minElectionNanos, long maxElectionNanos, long heartbeatNanos,
                         long rpcDelayNanos, long writeDelayNanos, long completionDelayNanos, long applyDelayNanos) {
        public Timing(long min,long max,long heartbeat,long rpc,long write,long completion) {
            this(min,max,heartbeat,rpc,write,completion,1);
        }
        public Timing {
            if (heartbeatNanos <= 0 || minElectionNanos <= heartbeatNanos || maxElectionNanos <= minElectionNanos
                    || rpcDelayNanos < 0 || writeDelayNanos < 0 || completionDelayNanos < 0 || applyDelayNanos<0) {
                throw new IllegalArgumentException("Invalid election simulation timing");
            }
        }
    }
    private sealed interface Delivery {
        record Input(long incarnation, RaftEvent event) implements Delivery { }
        record Rpc(NodeId from, RaftRpc message) implements Delivery { }
        record Disk(long incarnation,OperationId id,DiskPhase target) implements Delivery {}
        record Restore(long incarnation,OperationId id,SnapshotData snapshot) implements Delivery {}
        record Apply(long incarnation, Effect.ApplyCommittedEntries request) implements Delivery { }
        record Snapshot(long incarnation,Effect effect) implements Delivery {}
        record Resumed(long incarnation,Delivery payload) implements Delivery {}
    }
    private record Link(NodeId from, NodeId to) { }
    private record RequestKey(NodeId leader,OperationId id) { }
    private static final class DiskOperation {
        final Effect effect;
        final OperationId id;
        final DiskFault fault;
        SnapshotData candidate;
        VirtualWal candidateWal;
        DiskOperation(Effect effect,DiskFault fault){this.effect=effect;this.id=operationId(effect);this.fault=fault;}
    }
    private static final class Node {
        final NodeId id;
        long incarnation;
        boolean running;
        boolean paused;
        final ArrayDeque<Delivery> mailbox=new ArrayDeque<>();
        RaftNode core;
        RaftState durable = RaftState.initial();
        final List<LogEntry> applied=new ArrayList<>();
        Consumer<LogEntry> application;
        Effect.PersistBatch pending;
        DiskFault nextFailure=DiskFault.NONE;
        DiskPhase diskPhase=DiskPhase.IDLE;
        VirtualWal disk;
        DiskOperation diskOperation;
        long writeDelay=-1,forceDelay,publishDelay;
        SnapshotData snapshot;
        SnapshotMetadata incomingMetadata;
        ByteArrayOutputStream incoming=new ByteArrayOutputStream();
        boolean incomingComplete;
        Node(NodeId id) { this.id = id; }
    }

    private final List<NodeId> voters;
    private final Timing timing;
    private final Random seeds;
    private final Random networkRandom;
    private final Map<NodeId, Node> nodes = new LinkedHashMap<>();
    private final Set<Link> blocked = new HashSet<>();
    private final Map<Link,NetworkProfile> profiles=new HashMap<>();
    private final DeterministicScheduler<Delivery> scheduler = new DeterministicScheduler<>();
    private final List<String> trace = new ArrayList<>();
    private final TraceRecorder recorder=new TraceRecorder(250_000);
    private long activeOrder=-1;
    private final Map<Long, NodeId> elected = new TreeMap<>();
    private final Map<Long,LogEntry> committed=new TreeMap<>();
    private final Map<Long,LogEntry> appliedHistory=new TreeMap<>();
    private final Map<RequestKey,RaftRpc.AppendEntries> requests=new HashMap<>();
    private final Map<RequestKey,RaftRpc.InstallSnapshot> snapshotRequests=new HashMap<>();
    // Complete histories below are test oracles only. Restore uses transferred bytes through the application codec.
    private record SnapshotData(SnapshotMetadata metadata,byte[] bytes,List<LogEntry> oraclePrefix) {}
    private final Map<String,List<LogEntry>> snapshotOracles=new HashMap<>();
    private final int maxAppendEntries;
    private final Function<NodeId,Consumer<LogEntry>> applicationFactory;

    public RaftSimulation(List<NodeId> voters, long seed, Timing timing) {
        this(voters,seed,timing,Map.of(),RaftRpc.MAX_ENTRIES);
    }
    public RaftSimulation(List<NodeId> voters,long seed,Timing timing,Map<NodeId,RaftState> recovered,int maxAppendEntries) {
        this(voters,seed,timing,recovered,maxAppendEntries,id->entry->{ });
    }
    public RaftSimulation(List<NodeId> voters,long seed,Timing timing,Map<NodeId,RaftState> recovered,int maxAppendEntries,
                          Function<NodeId,Consumer<LogEntry>> applicationFactory) {
        this.applicationFactory=Objects.requireNonNull(applicationFactory,"applicationFactory");
        this.voters = List.copyOf(voters).stream().sorted(Comparator.comparing(NodeId::value)).toList();
        if (this.voters.size() != 3 || new HashSet<>(this.voters).size() != 3) {
            throw new IllegalArgumentException("Three distinct voters required");
        }
        this.timing = Objects.requireNonNull(timing, "timing");
        if(maxAppendEntries<1 || maxAppendEntries>RaftRpc.MAX_ENTRIES || !this.voters.containsAll(recovered.keySet())) {
            throw new IllegalArgumentException("Invalid bootstrap or append limit");
        }
        this.maxAppendEntries=maxAppendEntries;
        this.seeds = new Random(seed);
        this.networkRandom=new Random(seed^0x4e4554574f524bL);
        log(null, "seed=" + seed + " timing=" + timing);
        for (NodeId id : this.voters) {
            var node=new Node(id); node.durable=recovered.getOrDefault(id,RaftState.initial()); nodes.put(id,node);
            if(node.durable.snapshot().isPresent())throw new IllegalArgumentException("Bootstrap snapshot bytes required; create/restart snapshots through this lab");
            node.disk=new VirtualWal(node.durable);
            rememberCommitted(node.durable.hardState().commitIndex(),node.durable.log());
        }
        for (Node node : nodes.values()) boot(node);
    }

    public boolean step() {
        var next = scheduler.pollNext();
        if (next.isEmpty()) return false;
        var event = next.get(); Node node = node(event.target());activeOrder=event.insertionOrder();
        try {
        record(node.id,"delivery",event.payload());
        if (!node.running) { log(node.id, "drop: crashed"); return true; }
        Delivery payload=event.payload();
        while(payload instanceof Delivery.Resumed resumed) {
            if(resumed.incarnation()!=node.incarnation){log(node.id,"drop: old resumed incarnation");return true;}
            payload=resumed.payload();
        }
        if(node.paused) {
            if(node.mailbox.size()>=10_000)throw new IllegalStateException("Paused mailbox budget exhausted at "+node.id);
            node.mailbox.addLast(payload);record(node.id,"pause-buffer",payload);return true;
        }
        switch (payload) {
            case Delivery.Resumed ignored -> throw new AssertionError("Resumed envelope must be unwrapped");
            case Delivery.Snapshot operation -> {
                if(operation.incarnation()==node.incarnation)performSnapshot(node,operation.effect());
                else log(node.id,"drop: old snapshot operation");
            }
            case Delivery.Input input -> {
                if (input.incarnation() == node.incarnation) deliver(node, input.event());
                else log(node.id, "drop: old incarnation");
            }
            case Delivery.Rpc rpc -> {
                if (!blocked.contains(new Link(rpc.from(), node.id))) deliver(node, new RaftEvent.RpcReceived(rpc.from(), rpc.message()));
                else record(node.id,"partition-drop",rpc);
            }
            case Delivery.Disk operation -> {
                if(operation.incarnation()==node.incarnation && node.diskOperation!=null && node.diskOperation.id.equals(operation.id()))performDiskPhase(node,operation.target());
                else log(node.id,"drop: old disk phase");
            }
            case Delivery.Restore restore -> {
                if(restore.incarnation()!=node.incarnation || node.diskOperation==null || !node.diskOperation.id.equals(restore.id())){log(node.id,"drop: old snapshot restore");break;}
                try {
                    restoreApplication(node,restore.snapshot());completeDiskLater(node,new RaftEvent.SnapshotInstalled(restore.id()));
                } catch(IOException failure){failDisk(node,failure);}
            }
            case Delivery.Apply apply -> {
                if(apply.incarnation()!=node.incarnation) { log(node.id,"drop: old apply"); break; }
                for(LogEntry entry:apply.request().entries()) {
                    if(entry.index()!=node.applied.size()+1L || entry.index()>node.durable.hardState().commitIndex()
                            || !entry.equals(node.durable.entryAt(entry.index()))) {
                        throw new AssertionError("Apply before durable commit or out of order at "+node.id);
                    }
                    LogEntry previous=appliedHistory.putIfAbsent(entry.index(),entry);
                    if(previous!=null && !previous.equals(entry))throw new AssertionError("State-machine safety violated");
                    node.application.accept(entry); node.applied.add(entry);
                }
                scheduleAfter(timing.completionDelayNanos(),node.id,
                        new Delivery.Input(node.incarnation,new RaftEvent.ApplyCompleted(apply.request().id())));
            }
        }
        checkSafety();
        return true;
        } finally {activeOrder=-1;}
    }

    public void runSteps(int count) {
        if (count < 0) throw new IllegalArgumentException("Negative event budget");
        for (int i=0; i<count; i++) if (!step()) break;
    }
    public RaftNode.Status status(NodeId id) { return node(id).core.status(); }
    public long incarnation(NodeId id) { return node(id).incarnation; }
    public long nowNanos() { return scheduler.nowNanos(); }
    public HardState durableState(NodeId id) { return node(id).durable.hardState(); }
    public List<LogEntry> durableLog(NodeId id) { return node(id).durable.log(); }
    public Optional<SnapshotMetadata> snapshot(NodeId id){return node(id).durable.snapshot();}
    public long stagedBytes(NodeId id){return node(id).incoming.size();}
    public DiskPhase diskPhase(NodeId id){return node(id).diskPhase;}
    public void diskFault(NodeId id,DiskFault fault){node(id).nextFailure=Objects.requireNonNull(fault);log(id,"next disk fault="+fault);}
    public void diskDelays(NodeId id,long write,long force,long publish) {
        if(write<0 || force<0 || publish<0 || write>1_000_000_000_000L || force>1_000_000_000_000L || publish>1_000_000_000_000L)throw new IllegalArgumentException("Invalid disk delay");
        var node=node(id);node.writeDelay=write;node.forceDelay=force;node.publishDelay=publish;log(id,"disk delays="+write+","+force+","+publish);
    }
    public List<LogEntry> applied(NodeId id) { return List.copyOf(node(id).applied); }
    public Optional<LogPosition> propose(NodeId id,byte[] command) {
        Node node=node(id); if(!node.running)throw new IllegalStateException("Node crashed");
        if(node.paused)return Optional.empty();
        var effects=deliver(node,new RaftEvent.Propose(command));
        return effects.stream().filter(Effect.ProposalQueued.class::isInstance).map(Effect.ProposalQueued.class::cast)
                .map(p->new LogPosition(p.index(),p.term())).findFirst();
    }
    public boolean running(NodeId id) { return node(id).running; }
    public boolean readyForProposal(NodeId id) {
        var node=node(id);var status=node.core.status();
        return node.running && !node.paused && status.role()==RaftNode.Role.LEADER && status.pendingPersist().isEmpty()
                && !node.core.snapshotInProgress() && status.hardState().equals(status.durableState());
    }
    public List<NodeId> leaders() {
        return nodes.values().stream().filter(node -> node.running && node.core.status().role() == RaftNode.Role.LEADER).map(node -> node.id).toList();
    }
    public Map<Long, NodeId> leadersByTerm() { return Collections.unmodifiableMap(new TreeMap<>(elected)); }
    public List<String> trace() { return List.copyOf(trace); }
    public List<TraceEntry> traceEntries(){return recorder.entries();}
    /** Client and scenario driver records belong to the same total order as internal effects. */
    public void recordAction(String kind,Object payload){record(null,kind,payload);}
    public void network(NodeId from,NodeId to,NetworkProfile profile) {
        node(from);node(to);if(from.equals(to))throw new IllegalArgumentException("Peer link required");
        profiles.put(new Link(from,to),Objects.requireNonNull(profile));record(from,"network-profile",Map.of("to",to,"profile",profile));
    }
    public boolean paused(NodeId id){return node(id).paused;}
    public void pause(NodeId id) {
        var node=node(id);if(!node.running || node.paused)throw new IllegalStateException("Node cannot be paused");
        node.paused=true;log(id,"pause");
    }
    public void resume(NodeId id) {
        var node=node(id);if(!node.running || !node.paused)throw new IllegalStateException("Node is not paused");
        node.paused=false;log(id,"resume");
        while(!node.mailbox.isEmpty()) {
            var payload=node.mailbox.removeFirst();record(id,"pause-release",payload);
            scheduleAfter(0,id,new Delivery.Resumed(node.incarnation,payload));
        }
    }

    public void isolate(NodeId id) {
        node(id);
        for (NodeId other : voters) if (!other.equals(id)) {
            blocked.add(new Link(id, other)); blocked.add(new Link(other, id));
        }
        log(id, "isolate");
    }
    public void heal() { blocked.clear(); log(null, "heal network"); }
    public void reliableNetwork(){profiles.clear();blocked.clear();log(null,"reset reliable network");}
    public void setLink(NodeId from,NodeId to,boolean enabled) {
        node(from);node(to); var link=new Link(from,to);
        if(enabled)blocked.remove(link); else blocked.add(link);
        log(from,"link to="+to+" enabled="+enabled);
    }

    /** Explicit model choice for an unfinished write. Already durable writes are always retained. */
    public void crash(NodeId id, boolean persistPending) {
        Node node = node(id);
        if (!node.running) throw new IllegalStateException("Node already crashed");
        log(id, "crash persistPending=" + persistPending);
        if(persistPending && node.diskOperation!=null && node.diskPhase!=DiskPhase.PUBLISHED && node.diskPhase!=DiskPhase.RESTORING && node.diskPhase!=DiskPhase.FAILED) {
            try {finishBeforeCrash(node);}catch(IOException failure){throw new IllegalStateException("Cannot publish before modeled crash",failure);}
        }
        node.pending=null;node.diskOperation=null;node.running=false;node.nextFailure=DiskFault.NONE;
        node.paused=false;node.mailbox.clear();
        node.incoming.reset();node.incomingMetadata=null;node.incomingComplete=false;
    }
    public void restart(NodeId id) {
        Node node = node(id);
        if (node.running && node.core.status().role() != RaftNode.Role.FAILED) throw new IllegalStateException("Node is still running");
        boot(node);
    }
    public void failNextPersist(NodeId id, boolean writeBeforeFailure) {
        node(id).nextFailure = writeBeforeFailure ? DiskFault.PUBLISH_FAILURE_AFTER : DiskFault.WRITE_FAILURE;
        log(id, "fail next persist afterWrite=" + writeBeforeFailure);
    }

    /** Test injection must respect the non-Byzantine model (e.g. duplicates of real/obsolete messages). */
    public void injectRpc(NodeId from, NodeId to, RaftRpc rpc, long delayNanos) {
        node(from); node(to); Objects.requireNonNull(rpc, "rpc");
        scheduleAfter(delayNanos, to, new Delivery.Rpc(from, rpc));
        record(to,"inject-rpc",Map.of("from",from,"message",rpc,"delay",delayNanos));
        log(to, "inject RPC from=" + from + " message=" + rpc + " delay=" + delayNanos);
    }
    public void injectEvent(NodeId to, RaftEvent event, long delayNanos) {
        Node node = node(to); Objects.requireNonNull(event, "event");
        scheduleAfter(delayNanos, to, new Delivery.Input(node.incarnation, event));
        log(to, "inject=" + event + " delay=" + delayNanos);
    }

    private void boot(Node node) {
        try {node.durable=node.disk.recover();}catch(IOException failure){node.running=false;throw new IllegalStateException("Virtual disk recovery refused",failure);}
        node.incarnation = Math.incrementExact(node.incarnation); node.running = true; node.pending = null; node.nextFailure = DiskFault.NONE;
        node.diskOperation=null;node.diskPhase=DiskPhase.IDLE;
        node.paused=false;node.mailbox.clear();
        long seed = seeds.nextLong();
        var config = new RaftConfig(node.id, voters, node.incarnation, timing.minElectionNanos(), timing.maxElectionNanos(), timing.heartbeatNanos(),maxAppendEntries);
        node.core = new RaftNode(config, node.durable, new SeededRandomSource(seed)); node.applied.clear();
        node.application=Objects.requireNonNull(applicationFactory.apply(node.id),"application");
        node.incomingMetadata=null;node.incoming.reset();node.incomingComplete=false;
        if(node.snapshot!=null) {
            try {((SnapshotApplication)node.application).restore(node.snapshot.bytes());node.applied.addAll(node.snapshot.oraclePrefix());}
            catch(IOException failure){throw new IllegalStateException("Invalid durable snapshot",failure);}
        }
        log(node.id, "boot incarnation=" + node.incarnation + " randomSeed=" + seed + " recovered=" + node.durable);
        record(node.id,"boot",Map.of("incarnation",node.incarnation,"randomSeed",seed,"recovered",node.durable));
        deliver(node, new RaftEvent.Start());
    }

    private List<Effect> deliver(Node node, RaftEvent event) {
        record(node.id,"input",event);
        OperationId completed=switch(event) {
            case RaftEvent.PersistCompleted e -> e.id();case RaftEvent.PersistFailed e -> e.id();case RaftEvent.SnapshotCreated e -> e.id();
            case RaftEvent.SnapshotInstalled e -> e.id();case RaftEvent.SnapshotFailed e -> e.id();default -> null;
        };
        if(node.diskOperation!=null && node.diskOperation.id.equals(completed)) {
            node.pending=null;node.diskOperation=null;if(node.diskPhase!=DiskPhase.FAILED)node.diskPhase=DiskPhase.IDLE;
        }
        var effects=node.core.step(event);
        for (Effect effect : effects) {
            log(node.id, "effect=" + effect);
            record(node.id,"effect",effect);
            switch (effect) {
                case Effect.CreateSnapshot operation -> beginDisk(node,operation);
                case Effect.ReadSnapshotChunk operation -> scheduleSnapshot(node,operation);
                case Effect.StageSnapshotChunk operation -> scheduleSnapshot(node,operation);
                case Effect.InstallSnapshot operation -> beginDisk(node,operation);
                case Effect.ScheduleTimer timer -> scheduleAfter(timer.delayNanos(), node.id,
                        new Delivery.Input(node.incarnation, new RaftEvent.TimerFired(timer.id(), timer.kind())));
                case Effect.PersistBatch persist -> {
                    if (node.pending != null) throw new AssertionError("Concurrent storage writes at " + node.id);
                    node.pending=persist;node.disk.begin(persist);beginDisk(node,persist);
                }
                case Effect.SendRpc send -> {
                    checkDurableSend(node, send);
                    sendNetwork(node,send);
                }
                case Effect.ApplyCommittedEntries apply -> {
                    if(apply.entries().getFirst().index()!=node.applied.size()+1L
                            || apply.entries().getLast().index()>node.durable.hardState().commitIndex()) {
                        throw new AssertionError("Invalid apply effect at "+node.id);
                    }
                    scheduleAfter(timing.applyDelayNanos(),node.id,new Delivery.Apply(node.incarnation,apply));
                }
                case Effect.ProposalQueued ignored -> { }
                case Effect.ProposalRejected ignored -> { }
            }
        }
        checkSafety();
        return effects;
    }

    private void checkDurableSend(Node node, Effect.SendRpc send) {
        long term=send.rpc().term();
        if (term != node.durable.hardState().currentTerm()) throw new AssertionError("RPC before durable term: " + send);
        NodeId requiredVote = switch (send.rpc()) {
            case RaftRpc.RequestVote ignored -> node.id;
            case RaftRpc.AppendEntries ignored -> node.id;
            case RaftRpc.InstallSnapshot ignored -> node.id;
            case RaftRpc.SnapshotResponse ignored -> null;
            case RaftRpc.AppendResponse ignored -> null;
            case RaftRpc.VoteResponse response -> response.granted() ? send.to() : null;
        };
        if (requiredVote != null && !node.durable.hardState().votedFor().equals(Optional.of(requiredVote))) {
            throw new AssertionError("RPC before durable vote: " + send);
        }
        if(send.rpc() instanceof RaftRpc.AppendEntries request) {
            if(request.leaderCommit()>node.durable.hardState().commitIndex())throw new AssertionError("Advertised unpersisted commit");
            checkPrefix(node,request);
            var previous=requests.putIfAbsent(new RequestKey(node.id,request.requestId()),request);
            if(previous!=null && !previous.equals(request))throw new AssertionError("Reused RPC id with new contents");
        }
        if(send.rpc() instanceof RaftRpc.AppendResponse response && response.success()) {
            var request=requests.get(new RequestKey(send.to(),response.requestId()));
            if(request==null || response.matchIndex()!=request.lastIndex())throw new AssertionError("Uncorrelated append success");
            checkPrefix(node,request);
        }
        if(send.rpc() instanceof RaftRpc.InstallSnapshot request) {
            if(!node.durable.snapshot().equals(Optional.of(request.chunk().metadata())))throw new AssertionError("Transfer before durable snapshot");
            var previous=snapshotRequests.putIfAbsent(new RequestKey(node.id,request.requestId()),request);
            if(previous!=null && !previous.equals(request))throw new AssertionError("Reused snapshot RPC id");
        }
        if(send.rpc() instanceof RaftRpc.SnapshotResponse response && response.installed()) {
            var request=snapshotRequests.get(new RequestKey(send.to(),response.requestId()));
            if(request==null)throw new AssertionError("Uncorrelated snapshot acknowledgement");
            var included=request.chunk().metadata().lastIncluded();
            if(node.durable.hardState().commitIndex()<included.index() || node.applied.size()<included.index()
                    || node.applied.get(Math.toIntExact(included.index()-1)).term()!=included.term())throw new AssertionError("Snapshot acknowledgement before durable restore");
        }
    }

    private void checkPrefix(Node node,RaftRpc.AppendEntries request) {
        if(request.lastIndex()>node.durable.lastLogIndex() || request.prevLogIndex()<node.durable.base().index()
                || node.durable.termAt(request.prevLogIndex())!=request.prevLogTerm()) {
            throw new AssertionError("Append before durable prefix at "+node.id);
        }
        for(LogEntry entry:request.entries())if(!entry.equals(node.durable.entryAt(entry.index()))) {
            throw new AssertionError("Append before durable entry at "+node.id);
        }
    }
    private void checkSafety() {
        for (Node node : nodes.values()) {
            if(node.core==null)continue;
            var status = node.core.status();
            rememberCommitted(status.hardState().commitIndex(),node.core.log());
            if(status.lastApplied()>node.applied.size() || node.applied.size()>node.durable.hardState().commitIndex())throw new AssertionError("Invalid apply bounds");
            if (!node.running || status.role() != RaftNode.Role.LEADER) continue;
            if (status.votes().size() < 2 || status.hardState().currentTerm()!=node.durable.hardState().currentTerm()
                    || !node.durable.hardState().votedFor().equals(Optional.of(node.id))) throw new AssertionError("Invalid leader at " + node.id);
            NodeId previous = elected.putIfAbsent(status.hardState().currentTerm(), node.id);
            if (previous != null && !previous.equals(node.id)) {
                throw new AssertionError("Two leaders in term " + status.hardState().currentTerm() + ": " + previous + ", " + node.id);
            }
            if(previous==null)for(var entry:committed.entrySet()) {
                var full=fullCoreLog(node);
                if(entry.getKey()>full.size() || !entry.getValue().equals(full.get(Math.toIntExact(entry.getKey()-1)))) {
                    throw new AssertionError("Leader completeness violated at "+node.id);
                }
            }
        }
        var all=nodes.values().stream().filter(n->n.core!=null).toList();
        for(int a=0;a<all.size();a++)for(int b=a+1;b<all.size();b++) {
            var left=fullCoreLog(all.get(a)); var right=fullCoreLog(all.get(b)); boolean equalPrefix=true;
            for(int i=0;i<Math.min(left.size(),right.size());i++) {
                equalPrefix &= left.get(i).equals(right.get(i));
                if(left.get(i).term()==right.get(i).term() && !equalPrefix)throw new AssertionError("Log matching violated at index "+(i+1));
            }
        }
    }
    private void rememberCommitted(long commit,List<LogEntry> entries) {
        for(var entry:entries) {
            if(entry.index()>commit)break;var previous=committed.putIfAbsent(entry.index(),entry);
            if(previous!=null && !previous.equals(entry))throw new AssertionError("Committed prefix changed at "+entry.index());
        }
    }
    private List<LogEntry> fullCoreLog(Node node) {
        long base=node.core.durableState().base().index();if(base==0)return node.core.log();
        var full=new ArrayList<>(node.snapshot.oraclePrefix().subList(0,Math.toIntExact(base)));full.addAll(node.core.log());return full;
    }
    private void scheduleSnapshot(Node node,Effect effect) {
        scheduleAfter(timing.writeDelayNanos(),node.id,new Delivery.Snapshot(node.incarnation,effect));
    }
    private void performSnapshot(Node node,Effect effect) {
        OperationId id=operationId(effect);
        RaftEvent completion;
        try {
            completion=switch(effect) {
                case Effect.ReadSnapshotChunk read -> {
                    if(node.snapshot==null || !node.snapshot.metadata().equals(read.metadata()))throw new IOException("Snapshot generation changed");
                    byte[] bytes=Arrays.copyOfRange(node.snapshot.bytes(),Math.toIntExact(read.offset()),(int)Math.min(read.offset()+SnapshotMetadata.MAX_CHUNK_BYTES,read.metadata().length()));
                    yield new RaftEvent.SnapshotChunkRead(read.id(),SnapshotChunk.of(read.metadata(),read.offset(),bytes));
                }
                case Effect.StageSnapshotChunk stage -> stage(node,stage);
                default -> throw new AssertionError("Publication must use disk phases");
            };
        } catch(IOException invalid){completion=new RaftEvent.SnapshotFailed(id,invalid.toString());}
        scheduleAfter(timing.completionDelayNanos(),node.id,new Delivery.Input(node.incarnation,completion));
    }
    private static OperationId operationId(Effect effect) {
        return switch(effect) {
            case Effect.PersistBatch e -> e.id();case Effect.CreateSnapshot e -> e.id();case Effect.ReadSnapshotChunk e -> e.id();case Effect.StageSnapshotChunk e -> e.id();case Effect.InstallSnapshot e -> e.id();
            default -> throw new AssertionError("Not a disk effect");
        };
    }
    private void beginDisk(Node node,Effect effect) {
        if(node.diskOperation!=null)throw new AssertionError("Concurrent disk publication at "+node.id);
        node.diskOperation=new DiskOperation(effect,node.nextFailure);node.nextFailure=DiskFault.NONE;node.diskPhase=DiskPhase.QUEUED;
        schedulePhase(node,DiskPhase.BUFFERED,node.writeDelay<0?timing.writeDelayNanos():node.writeDelay);
    }
    private void schedulePhase(Node node,DiskPhase target,long delay) {
        scheduleAfter(delay,node.id,new Delivery.Disk(node.incarnation,node.diskOperation.id,target));
    }
    private void performDiskPhase(Node node,DiskPhase target) {
        var operation=node.diskOperation;log(node.id,"disk phase="+target+" id="+operation.id+" fault="+operation.fault);
        try {
            switch(target) {
                case BUFFERED -> {
                    if(operation.fault==DiskFault.WRITE_FAILURE || operation.fault==DiskFault.ENOSPC)throw new IOException("Injected "+operation.fault);
                    if(operation.fault==DiskFault.FORCED_PARTIAL_TAIL) {
                        if(operation.effect instanceof Effect.PersistBatch){node.disk.write(operation.id,7);node.disk.force(operation.id);}
                        throw new IOException("Injected ENOSPC after partial forced tail");
                    }
                    if(operation.effect instanceof Effect.PersistBatch)node.disk.write(operation.id,Integer.MAX_VALUE);else prepareSnapshot(node,operation);
                    node.diskPhase=DiskPhase.BUFFERED;schedulePhase(node,DiskPhase.FORCED,node.forceDelay);
                }
                case FORCED -> {
                    if(operation.fault==DiskFault.FORCE_FAILURE_BEFORE)throw new IOException("Injected failure before force");
                    if(operation.effect instanceof Effect.PersistBatch)node.disk.force(operation.id);
                    node.diskPhase=DiskPhase.FORCED;
                    if(operation.fault==DiskFault.FORCE_FAILURE_AFTER)throw new IOException("Injected failure after force");
                    schedulePhase(node,DiskPhase.PUBLISHED,node.publishDelay);
                }
                case PUBLISHED -> {
                    if(operation.fault==DiskFault.PUBLISH_FAILURE_BEFORE)throw new IOException("Injected failure before publication");
                    publishDisk(node,operation);node.diskPhase=DiskPhase.PUBLISHED;
                    if(operation.fault==DiskFault.PUBLISH_FAILURE_AFTER)throw new IOException("Injected failure after publication");
                    if(operation.effect instanceof Effect.PersistBatch)completeDiskLater(node,new RaftEvent.PersistCompleted(operation.id));
                    else if(operation.effect instanceof Effect.CreateSnapshot)completeDiskLater(node,new RaftEvent.SnapshotCreated(operation.id,node.snapshot.metadata()));
                    else {
                        node.diskPhase=DiskPhase.RESTORING;
                        scheduleAfter(timing.applyDelayNanos(),node.id,new Delivery.Restore(node.incarnation,operation.id,node.snapshot));
                    }
                }
                default -> throw new AssertionError("Invalid disk phase transition");
            }
        } catch(IOException failure){failDisk(node,failure);}
    }
    private void completeDiskLater(Node node,RaftEvent completion){scheduleAfter(timing.completionDelayNanos(),node.id,new Delivery.Input(node.incarnation,completion));}
    private void failDisk(Node node,IOException failure) {
        node.diskPhase=DiskPhase.FAILED;log(node.id,"disk failure="+failure);
        completeDiskLater(node,node.diskOperation.effect instanceof Effect.PersistBatch?new RaftEvent.PersistFailed(node.diskOperation.id,failure.toString()):new RaftEvent.SnapshotFailed(node.diskOperation.id,failure.toString()));
    }
    private void prepareSnapshot(Node node,DiskOperation operation)throws IOException {
        switch(operation.effect) {
            case Effect.CreateSnapshot save -> {
                if(!(node.application instanceof SnapshotApplication application))throw new IllegalStateException("Snapshot-capable application required");
                byte[] bytes=application.capture(save.included());var metadata=SnapshotFormat.read(new ByteArrayInputStream(bytes)).metadata();
                if(!metadata.lastIncluded().equals(save.included()))throw new AssertionError("Wrong captured boundary");
                var prefix=List.copyOf(node.applied);snapshotOracles.put(metadata.sha256(),prefix);operation.candidate=new SnapshotData(metadata,bytes,prefix);
                var target=new RaftState(node.durable.hardState(),node.durable.log().stream().filter(e->e.index()>save.included().index()).toList(),Optional.of(metadata));
                operation.candidateWal=new VirtualWal(target);
            }
            case Effect.InstallSnapshot install -> {
                var metadata=install.state().snapshot().orElseThrow();if(!metadata.equals(node.incomingMetadata) || !node.incomingComplete)throw new IOException("Incomplete transfer");
                byte[] bytes=node.incoming.toByteArray();var prefix=Objects.requireNonNull(snapshotOracles.get(metadata.sha256()),"Missing snapshot oracle");
                operation.candidate=new SnapshotData(metadata,bytes,prefix);operation.candidateWal=new VirtualWal(install.state());
            }
            default -> throw new AssertionError("Not a snapshot publication");
        }
    }
    private void publishDisk(Node node,DiskOperation operation)throws IOException {
        if(operation.effect instanceof Effect.PersistBatch)node.disk.publish(operation.id);
        else {node.snapshot=Objects.requireNonNull(operation.candidate);node.disk=Objects.requireNonNull(operation.candidateWal);}
        node.durable=node.disk.state();log(node.id,"durable="+node.durable);
        record(node.id,"durable-state",node.durable);
    }
    private void restoreApplication(Node node,SnapshotData snapshot)throws IOException {
        ((SnapshotApplication)node.application).restore(snapshot.bytes());node.applied.clear();node.applied.addAll(snapshot.oraclePrefix());
        rememberCommitted(snapshot.metadata().lastIncluded().index(),snapshot.oraclePrefix());for(var entry:snapshot.oraclePrefix()) {
            var prior=appliedHistory.putIfAbsent(entry.index(),entry);if(prior!=null && !prior.equals(entry))throw new AssertionError("Installed prefix violates state-machine safety");
        }
        node.incoming.reset();node.incomingMetadata=null;node.incomingComplete=false;
    }
    /** Explicit legacy crash(true) choice: finish publication before the crash, without delivering completion. */
    private void finishBeforeCrash(Node node)throws IOException {
        var operation=node.diskOperation;
        if(operation.effect instanceof Effect.PersistBatch){node.disk.write(operation.id,Integer.MAX_VALUE);node.disk.force(operation.id);}
        else if(operation.candidate==null)prepareSnapshot(node,operation);
        publishDisk(node,operation);node.diskPhase=DiskPhase.PUBLISHED;
    }
    private RaftEvent.SnapshotChunkStaged stage(Node node,Effect.StageSnapshotChunk stage)throws IOException {
        var chunk=stage.chunk();
        if(!chunk.metadata().equals(node.incomingMetadata)) {
            if(chunk.offset()!=0)return new RaftEvent.SnapshotChunkStaged(stage.id(),false,0,false);
            node.incoming.reset();node.incomingMetadata=chunk.metadata();node.incomingComplete=false;
        }
        byte[] bytes=chunk.bytes();
        if(chunk.offset()<node.incoming.size()) {
            if(chunk.endOffset()>node.incoming.size())return new RaftEvent.SnapshotChunkStaged(stage.id(),false,node.incoming.size(),false);
            if(!Arrays.equals(bytes,Arrays.copyOfRange(node.incoming.toByteArray(),(int)chunk.offset(),(int)chunk.endOffset()))) {
                node.incoming.reset();node.incomingMetadata=null;node.incomingComplete=false;return new RaftEvent.SnapshotChunkStaged(stage.id(),false,0,false);
            }
        } else if(chunk.offset()!=node.incoming.size())return new RaftEvent.SnapshotChunkStaged(stage.id(),false,node.incoming.size(),false);
        else node.incoming.write(bytes);
        if(node.incoming.size()==chunk.metadata().length()) {
            try {
                var actual=SnapshotFormat.read(new ByteArrayInputStream(node.incoming.toByteArray()));
                if(!actual.metadata().equals(chunk.metadata()))throw new SnapshotFormatException("Snapshot digest mismatch");node.incomingComplete=true;
            } catch(SnapshotFormatException invalid){node.incoming.reset();node.incomingMetadata=null;node.incomingComplete=false;return new RaftEvent.SnapshotChunkStaged(stage.id(),false,0,false);}
        }
        return new RaftEvent.SnapshotChunkStaged(stage.id(),true,node.incoming.size(),node.incomingComplete);
    }

    private Node node(NodeId id) {
        Node node = nodes.get(Objects.requireNonNull(id, "id"));
        if (node == null) throw new IllegalArgumentException("Unknown node: " + id);
        return node;
    }
    private void scheduleAfter(long delay,NodeId to,Delivery payload) {
        if(scheduler.pendingEvents()>=20_000)throw new IllegalStateException("Scheduler event budget exhausted");
        long order=scheduler.nextInsertionOrder();scheduler.scheduleAfter(delay,to,payload);
        record(to,"schedule",Map.of("at",Math.addExact(nowNanos(),delay),"order",order,"delivery",payload));
    }
    private void sendNetwork(Node node,Effect.SendRpc send) {
        var link=new Link(node.id,send.to());
        if(blocked.contains(link)){record(node.id,"partition-drop",send);return;}
        var profile=profiles.get(link);
        if(profile!=null && networkRandom.nextInt(10_000)<profile.dropBasisPoints()){record(node.id,"network-drop",send);return;}
        long delay=profile==null?timing.rpcDelayNanos():networkRandom.nextLong(profile.minDelayNanos(),profile.maxDelayNanos()+1);
        boolean duplicate=profile!=null && networkRandom.nextInt(10_000)<profile.duplicateBasisPoints();
        record(node.id,"network-send",Map.of("to",send.to(),"message",send.rpc(),"delay",delay));
        scheduleAfter(delay,send.to(),new Delivery.Rpc(node.id,send.rpc()));
        if(duplicate) {
            long second=networkRandom.nextLong(profile.minDelayNanos(),profile.maxDelayNanos()+1);
            record(node.id,"network-duplicate",Map.of("to",send.to(),"message",send.rpc(),"delay",second));
            scheduleAfter(second,send.to(),new Delivery.Rpc(node.id,send.rpc()));
        }
    }
    private void record(NodeId id,String kind,Object payload){recorder.add(nowNanos(),activeOrder,kind,id==null?"*":id.value(),payload);}
    private void log(NodeId id, String action) {
        trace.add(scheduler.nowNanos() + " " + (id == null ? "*" : id.value()) + " " + action);
        record(id,"note",action);
    }
}
