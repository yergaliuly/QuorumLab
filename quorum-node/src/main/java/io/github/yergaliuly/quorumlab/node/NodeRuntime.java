package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.storage.wal.WalStorage;
import io.github.yergaliuly.quorumlab.transport.GrpcTransport;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** One owner of RaftCore. Disk/apply completion uses guaranteed delivery; admission is bounded. */
public final class NodeRuntime implements AutoCloseable {
    private record Request(KvCommand command,byte[] bytes,long deadline,CompletableFuture<ClientReply> reply) {}
    private record Pending(Request request,long term) {}
    private record Applied(LogEntry entry,Optional<KvResult> result) {}
    private record ApplicationDone(OperationId id,List<Applied> results) {}
    private final NodeConfig config;
    private final NodeData data;
    private final RaftNode core;
    private KvStateMachine kv; // Application worker owns all reads/replacements after construction.
    private final GrpcTransport transport;
    private final ArrayBlockingQueue<Object> inputs;
    private final ExecutorService disk=worker("wal",8),application=worker("apply",1);
    private final ScheduledThreadPoolExecutor scheduler=new ScheduledThreadPoolExecutor(1,Thread.ofPlatform().daemon().name("raft-timer").factory());
    private final Map<TimerKind,ScheduledFuture<?>> timers=new EnumMap<>(TimerKind.class);
    private final Map<Long,Pending> pending=new HashMap<>();
    private final AtomicBoolean running=new AtomicBoolean(),closed=new AtomicBoolean();
    private final AtomicLong rejected=new AtomicLong(),walWrites=new AtomicLong(),walNanos=new AtomicLong(),walFailures=new AtomicLong(),completed=new AtomicLong();
    private final io.github.yergaliuly.quorumlab.storage.wal.LatencyHistogram persistLatency=new io.github.yergaliuly.quorumlab.storage.wal.LatencyHistogram();
    private final AtomicLong snapshotsCreated=new AtomicLong(),snapshotsInstalled=new AtomicLong(),snapshotNanos=new AtomicLong(),snapshotFailures=new AtomicLong(),snapshotReceivedBytes=new AtomicLong();
    private long snapshotObservedApplied=-1;
    private final Thread loop;
    private volatile Map<String,Object> snapshot=Map.of("role","STARTING");
    private String previousRole="";

    public NodeRuntime(NodeConfig config) throws IOException {
        this.config=config; inputs=new ArrayBlockingQueue<>(config.queueCapacity(),true);
        data=NodeData.open(config);
        try {
            var cfg=new RaftConfig(config.self(),List.copyOf(config.members().keySet()),data.incarnation(),
                    TimeUnit.MILLISECONDS.toNanos(config.minElectionMillis()),TimeUnit.MILLISECONDS.toNanos(config.maxElectionMillis()),TimeUnit.MILLISECONDS.toNanos(config.heartbeatMillis()));
            core=new RaftNode(cfg,data.store().state(),new java.security.SecureRandom()::nextLong);
            kv=new KvStateMachine(config.maxSessions(),data.store().image());
            var peers=new LinkedHashMap<NodeId,InetSocketAddress>();config.members().forEach((id,m)->{if(!id.equals(config.self()))peers.put(id,m.peer());});
            transport=new GrpcTransport(config.clusterId(),config.self(),peers,config.peerBind(),rpc->running.get() && inputs.offer(rpc),config.applicationId());
            scheduler.setRemoveOnCancelPolicy(true);
            loop=Thread.ofPlatform().name("raft-"+config.self().value()).daemon().unstarted(this::run);
            publish();
        } catch(RuntimeException failure) { data.close();disk.shutdownNow();application.shutdownNow();scheduler.shutdownNow();throw failure; }
    }
    public synchronized void start() throws IOException {
        if(closed.get() || !running.compareAndSet(false,true))throw new IllegalStateException("Node already started or closed");
        try { transport.start();inputs.add(new RaftEvent.Start());loop.start(); }
        catch(IOException | RuntimeException failure) { close();throw failure; }
    }
    public synchronized CompletableFuture<ClientReply> submit(KvCommand command) {
        var future=new CompletableFuture<ClientReply>();var bytes=CommandCodec.encode(command);
        var request=new Request(command,bytes,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(config.requestTimeoutMillis()),future);
        if(!running.get() || !inputs.offer(request)) { rejected.incrementAndGet();future.complete(retry(ClientReply.Reason.BUSY)); }
        return future;
    }
    public Map<String,Object> status() {
        var result=new LinkedHashMap<>(snapshot);var net=transport.metrics();
        result.put("queueDepth",inputs.size());result.put("queueCapacity",config.queueCapacity());result.put("rpcSent",net.sent());result.put("rpcReceived",net.received());
        result.put("rpcFailed",net.failed());result.put("rpcDropped",net.dropped());result.put("rpcInFlight",net.inFlight());
        result.put("rpcSentPayloadBytes",net.sentPayloadBytes());result.put("rpcReceivedPayloadBytes",net.receivedPayloadBytes());
        result.put("walIo",data.store().walMetrics());result.put("walPersistLatency",persistLatency.snapshot());result.put("process",ProcessMetrics.sample());
        result.put("admissionRejected",rejected.get());result.put("walWrites",walWrites.get());result.put("walNanos",walNanos.get());result.put("walFailures",walFailures.get());result.put("completedRequests",completed.get());
        result.put("snapshotCreatedCount",snapshotsCreated.get());result.put("snapshotInstalledCount",snapshotsInstalled.get());result.put("snapshotNanos",snapshotNanos.get());result.put("snapshotFailures",snapshotFailures.get());result.put("snapshotReceivedBytes",snapshotReceivedBytes.get());
        return Collections.unmodifiableMap(result);
    }
    private void run() {
        try {
            while(running.get()) {
                Object input=inputs.poll(25,TimeUnit.MILLISECONDS);
                if(input instanceof Request request) {
                    if(expired(request) || pending.size()>=config.maxPending()) { rejected.incrementAndGet();request.reply.complete(retry(ClientReply.Reason.BUSY)); }
                    else execute(new RaftEvent.Propose(request.bytes),request);
                } else if(input instanceof ApplicationDone done) {
                    execute(new RaftEvent.ApplyCompleted(done.id),null);
                    for(var applied:done.results) {
                        var waiter=pending.remove(applied.entry.index());
                        if(waiter!=null) {
                            boolean match=core.status().lastApplied()>=applied.entry.index() && waiter.term==applied.entry.term()
                                    && Arrays.equals(waiter.request.bytes,applied.entry.command()) && applied.result.isPresent();
                            if(match) { waiter.request.reply.complete(new ClientReply.Completed(applied.result.orElseThrow()));completed.incrementAndGet(); }
                            else waiter.request.reply.complete(retry(ClientReply.Reason.OUTCOME_UNKNOWN));
                        }
                    }
                } else if(input instanceof RaftEvent event) {
                    execute(event,null);
                    if(event instanceof RaftEvent.SnapshotInstalled) {
                        var covered=pending.entrySet().iterator();long boundary=core.durableState().base().index();
                        while(covered.hasNext()){var waiter=covered.next();if(waiter.getKey()<=boundary){waiter.getValue().request.reply.complete(retry(ClientReply.Reason.OUTCOME_UNKNOWN));covered.remove();}}
                    }
                }
                var iterator=pending.values().iterator();
                while(iterator.hasNext()) { var p=iterator.next();if(expired(p.request) || core.status().role()==RaftNode.Role.FAILED) { p.request.reply.complete(retry(ClientReply.Reason.OUTCOME_UNKNOWN));iterator.remove(); } }
                maybeSnapshot();publish();
            }
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        catch(RuntimeException failure) { snapshot=Map.of("nodeId",config.self().value(),"role","FAILED","failure",failure.toString());NodeLog.event(config.self().value(),"runtime_failed",Map.of("reason",failure.toString())); }
        finally {
            running.set(false);
            pending.values().forEach(p->p.request.reply.complete(retry(ClientReply.Reason.OUTCOME_UNKNOWN)));pending.clear();
            Object input;while((input=inputs.poll())!=null)if(input instanceof Request request)request.reply.complete(retry(ClientReply.Reason.BUSY));
        }
    }
    private void execute(RaftEvent event,Request request) {
        for(var effect:core.step(event))switch(effect) {
            case Effect.CreateSnapshot save -> application.execute(()->{
                try {
                    var image=kv.image();disk.execute(()->{
                        long start=System.nanoTime();
                        try {var metadata=data.store().save(save.included(),image);snapshotsCreated.incrementAndGet();deliver(new RaftEvent.SnapshotCreated(save.id(),metadata));}
                        catch(IOException | RuntimeException failure){snapshotFailure(save.id(),failure);}
                        finally {snapshotNanos.addAndGet(System.nanoTime()-start);}
                    });
                } catch(RuntimeException failure){snapshotFailure(save.id(),failure);}
            });
            case Effect.ReadSnapshotChunk read -> disk.execute(()->{
                try {deliver(new RaftEvent.SnapshotChunkRead(read.id(),SnapshotChunk.of(read.metadata(),read.offset(),data.store().readChunk(read.metadata(),read.offset()))));}
                catch(IOException | RuntimeException failure){snapshotFailure(read.id(),failure);}
            });
            case Effect.StageSnapshotChunk stage -> disk.execute(()->{
                try {
                    var chunk=stage.chunk();var result=data.store().stage(chunk.metadata(),chunk.offset(),chunk.bytes());
                    snapshotReceivedBytes.addAndGet(chunk.bytes().length);deliver(new RaftEvent.SnapshotChunkStaged(stage.id(),result.accepted(),result.nextOffset(),result.complete()));
                } catch(IOException | RuntimeException failure){snapshotFailure(stage.id(),failure);}
            });
            case Effect.InstallSnapshot install -> disk.execute(()->{
                long start=System.nanoTime();
                try {
                    var target=install.state();data.store().installStaged(target.snapshot().orElseThrow(),target.hardState(),target.log());var image=data.store().image();
                    application.execute(()->{
                        try {kv=new KvStateMachine(config.maxSessions(),image);snapshotsInstalled.incrementAndGet();deliver(new RaftEvent.SnapshotInstalled(install.id()));}
                        catch(RuntimeException failure){snapshotFailure(install.id(),failure);}
                        finally {snapshotNanos.addAndGet(System.nanoTime()-start);}
                    });
                } catch(IOException | RuntimeException failure){snapshotFailure(install.id(),failure);snapshotNanos.addAndGet(System.nanoTime()-start);}
            });
            case Effect.PersistBatch persist -> disk.execute(()->{
                long start=System.nanoTime();var completions=new ArrayDeque<RaftEvent>();
                try { new WalStorage(data.wal(),completions).persist(persist); }
                catch(RuntimeException failure) { completions.add(new RaftEvent.PersistFailed(persist.id(),failure.toString())); }
                long elapsed=System.nanoTime()-start;walWrites.incrementAndGet();walNanos.addAndGet(elapsed);
                var done=completions.remove();boolean success=!(done instanceof RaftEvent.PersistFailed);
                persistLatency.record(elapsed,success);if(!success)walFailures.incrementAndGet();deliver(done);
            });
            case Effect.SendRpc send -> transport.send(send);
            case Effect.ScheduleTimer timer -> {
                var old=timers.remove(timer.kind());if(old!=null)old.cancel(false);
                timers.put(timer.kind(),scheduler.schedule(()->deliver(new RaftEvent.TimerFired(timer.id(),timer.kind())),timer.delayNanos(),TimeUnit.NANOSECONDS));
            }
            case Effect.ApplyCommittedEntries apply -> application.execute(()->{
                try { var results=new ArrayList<Applied>();for(var entry:apply.entries())results.add(new Applied(entry,kv.apply(entry)));deliver(new ApplicationDone(apply.id(),List.copyOf(results))); }
                catch(RuntimeException failure) { deliver(new RaftEvent.ApplyFailed(apply.id(),failure.toString())); }
            });
            case Effect.ProposalQueued queued -> {
                if(request==null)throw new IllegalStateException("Admission without request");
                var replaced=pending.put(queued.index(),new Pending(request,queued.term()));
                if(replaced!=null)replaced.request.reply.complete(retry(ClientReply.Reason.OUTCOME_UNKNOWN));
            }
            case Effect.ProposalRejected rejectedProposal -> {
                if(request==null)throw new IllegalStateException("Rejection without request");
                rejected.incrementAndGet();request.reply.complete(new ClientReply.Retry(switch(rejectedProposal.reason()) {
                    case NOT_LEADER -> ClientReply.Reason.NOT_LEADER;case BUSY -> ClientReply.Reason.BUSY;case FAILED -> ClientReply.Reason.NO_QUORUM;
                },rejectedProposal.leaderHint().map(id->config.members().get(id).http().toString())));
            }
        }
    }
    private void snapshotFailure(OperationId id,Exception failure){snapshotFailures.incrementAndGet();deliver(new RaftEvent.SnapshotFailed(id,failure.toString()));}
    private void maybeSnapshot() {
        if(!core.canSnapshot())return;long applied=core.status().lastApplied();if(applied==snapshotObservedApplied)return;snapshotObservedApplied=applied;
        var state=core.durableState();long count=applied-state.base().index();
        long bytes=state.log().stream().filter(e->e.index()<=applied).mapToLong(LogEntry::payloadBytes).sum();
        if(count>=config.snapshotEntries() || bytes>=config.snapshotBytes())execute(new RaftEvent.RequestSnapshot(),null);
    }
    private void deliver(Object completion) {
        try { while(running.get())if(inputs.offer(completion,100,TimeUnit.MILLISECONDS))return; }
        catch(InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    private static boolean expired(Request request) { return System.nanoTime()-request.deadline>=0; }
    private static ClientReply.Retry retry(ClientReply.Reason reason) { return new ClientReply.Retry(reason,Optional.empty()); }
    private void publish() {
        var s=core.status();var m=new LinkedHashMap<String,Object>();
        m.put("nodeId",config.self().value());m.put("clusterId",config.clusterId());m.put("incarnation",data.incarnation());
        m.put("role",s.role().name());m.put("term",s.hardState().currentTerm());m.put("leaderId",s.leader().map(NodeId::value).orElse(""));
        m.put("commitIndex",s.durableState().commitIndex());m.put("lastApplied",s.lastApplied());m.put("lastLogIndex",core.durableState().lastLogIndex());
        m.put("snapshotIndex",core.durableState().base().index());m.put("snapshotTerm",core.durableState().base().term());m.put("snapshotBytes",core.durableState().snapshot().map(SnapshotMetadata::length).orElse(0L));
        m.put("retainedEntries",core.durableState().log().size());m.put("snapshotInProgress",core.snapshotInProgress());
        m.put("pendingClients",pending.size());m.put("failure",s.failure().orElse(""));snapshot=Collections.unmodifiableMap(m);
        String identity=s.role()+":"+s.hardState().currentTerm();if(!identity.equals(previousRole)) { previousRole=identity;NodeLog.event(config.self().value(),"raft_state",m); }
    }
    private static ExecutorService worker(String name,int capacity) {
        return new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(capacity),Thread.ofPlatform().daemon().name(name).factory(),new ThreadPoolExecutor.AbortPolicy());
    }
    @Override public synchronized void close() throws IOException {
        if(!closed.compareAndSet(false,true))return;
        running.set(false);scheduler.shutdownNow();transport.close();loop.interrupt();disk.shutdown();application.shutdown();
        try {
            loop.join(3000);
            if(!disk.awaitTermination(10,TimeUnit.SECONDS) || !application.awaitTermination(10,TimeUnit.SECONDS))throw new IOException("Workers did not stop; WAL ownership retained until process exit");
        } catch(InterruptedException e) { Thread.currentThread().interrupt();throw new IOException("Interrupted shutdown",e); }
        data.close();NodeLog.event(config.self().value(),"stopped",Map.of());
    }
}
