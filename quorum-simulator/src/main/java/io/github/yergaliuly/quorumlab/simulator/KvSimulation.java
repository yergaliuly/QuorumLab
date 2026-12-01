package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.checker.HistoryOperation;
import java.util.*;
import java.util.function.Consumer;
import java.io.*;
import io.github.yergaliuly.quorumlab.storage.snapshot.SnapshotFormat;

/** Client-facing deterministic test runtime. Responses require matching committed entry and apply completion. */
public final class KvSimulation {
    public record Ticket(long id,long invokedAt,NodeId node,long incarnation,KvCommand command,
                         Optional<LogPosition> position,Optional<ClientReply.Retry> rejection) { }
    private static final class Application {
        KvStateMachine state;
        final Map<Long,KvResult> results=new HashMap<>();
        Application(int sessions) { state=new KvStateMachine(sessions); }
    }
    private final RaftSimulation raft;
    private final int maxSessions;
    private final Map<NodeId,Application> applications=new HashMap<>();
    private final Map<Long,Ticket> pending=new HashMap<>();
    private final List<HistoryOperation> history=new ArrayList<>();
    private long sequence,historyTime;
    public KvSimulation(List<NodeId> voters,long seed,RaftSimulation.Timing timing,int maxSessions) {
        if(maxSessions<1)throw new IllegalArgumentException("Positive session capacity required");
        this.maxSessions=maxSessions;
        raft=new RaftSimulation(voters,seed,timing,Map.of(),RaftRpc.MAX_ENTRIES,this::newApplication);
    }
    public RaftSimulation raft() { return raft; }
    public KvImage image(NodeId node) { return applications.get(node).state.image(); }
    public List<HistoryOperation> history() {
        var complete=new ArrayList<>(history);
        pending.values().stream().filter(t->t.position().isPresent()).sorted(Comparator.comparingLong(Ticket::id))
                .forEach(t->complete.add(HistoryOperation.pending(t.id(),t.invokedAt(),t.command())));
        return List.copyOf(complete);
    }
    private Consumer<LogEntry> newApplication(NodeId node) {
        var app=new Application(maxSessions); applications.put(node,app);
        return new SnapshotApplication() {
            @Override public void accept(LogEntry entry){app.state.apply(entry).ifPresent(result->app.results.put(entry.index(),result));}
            @Override public byte[] capture(LogPosition boundary)throws IOException {
                var bytes=new ByteArrayOutputStream();SnapshotFormat.write(bytes,boundary,app.state.image());return bytes.toByteArray();
            }
            @Override public void restore(byte[] bytes)throws IOException {
                app.state=new KvStateMachine(maxSessions,SnapshotFormat.read(new ByteArrayInputStream(bytes)).image());app.results.clear();
            }
        };
    }
    public Ticket submit(NodeId node,KvCommand command) {
        byte[] bytes=CommandCodec.encode(command); var status=raft.status(node);
        long id=++sequence,invoked=++historyTime;
        raft.recordAction("client-invoke",Map.of("id",id,"invokedAt",invoked,"node",node,"command",command,"bytes",bytes));
        Optional<LogPosition> position=Optional.empty(); Optional<ClientReply.Retry> rejection=Optional.empty();
        if(!raft.running(node) || status.role()==RaftNode.Role.FAILED)rejection=Optional.of(retry(ClientReply.Reason.NO_QUORUM,status));
        else if(status.role()!=RaftNode.Role.LEADER)rejection=Optional.of(retry(ClientReply.Reason.NOT_LEADER,status));
        else {
            position=raft.propose(node,bytes);
            if(position.isEmpty())rejection=Optional.of(retry(ClientReply.Reason.BUSY,status));
        }
        var ticket=new Ticket(id,invoked,node,raft.incarnation(node),command,position,rejection);
        pending.put(ticket.id(),ticket); return ticket;
    }
    public ClientReply execute(NodeId node,KvCommand command,int steps,boolean loseResponse) { return await(submit(node,command),steps,loseResponse); }
    public ClientReply await(Ticket ticket,int steps,boolean loseResponse) {
        if(steps<0)throw new IllegalArgumentException("Negative event budget");
        if(pending.get(ticket.id())!=ticket)throw new IllegalArgumentException("Unknown or already answered ticket");
        if(ticket.rejection().isPresent()) {
            pending.remove(ticket.id());var rejected=ticket.rejection().get();
            raft.recordAction("client-result",Map.of("id",ticket.id(),"reply",rejected,"admitted",false));return rejected;
        }
        ClientReply response=null;
        for(int delivered=0;delivered<=steps;delivered++) {
            response=inspect(ticket);
            if(response!=null || delivered==steps)break;
            if(!raft.step())break;
        }
        if(response==null || loseResponse)response=retry(ClientReply.Reason.OUTCOME_UNKNOWN,raft.status(ticket.node()));
        pending.remove(ticket.id());
        if(response instanceof ClientReply.Completed completed)history.add(HistoryOperation.completed(ticket.id(),ticket.invokedAt(),++historyTime,ticket.command(),completed.result()));
        else history.add(HistoryOperation.pending(ticket.id(),ticket.invokedAt(),ticket.command()));
        raft.recordAction("client-result",Map.of("id",ticket.id(),"reply",response,"admitted",true,"lostResponse",loseResponse));
        return response;
    }
    private ClientReply inspect(Ticket ticket) {
        var status=raft.status(ticket.node());
        if(!raft.running(ticket.node()) || raft.incarnation(ticket.node())!=ticket.incarnation() || status.role()==RaftNode.Role.FAILED) {
            return retry(ClientReply.Reason.OUTCOME_UNKNOWN,status);
        }
        var position=ticket.position().orElseThrow();
        if(status.lastApplied()<position.index())return null;
        LogEntry entry=raft.applied(ticket.node()).get(Math.toIntExact(position.index()-1));
        if(entry.term()!=position.term() || !Arrays.equals(entry.command(),CommandCodec.encode(ticket.command()))) {
            return retry(ClientReply.Reason.OUTCOME_UNKNOWN,status);
        }
        var result=applications.get(ticket.node()).results.get(position.index());
        return result==null?retry(ClientReply.Reason.OUTCOME_UNKNOWN,status):new ClientReply.Completed(result);
    }
    private static ClientReply.Retry retry(ClientReply.Reason reason,RaftNode.Status status) {
        return new ClientReply.Retry(reason,status.leader().map(NodeId::value));
    }
}
