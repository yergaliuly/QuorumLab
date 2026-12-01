package io.github.yergaliuly.quorumlab.transport;

import com.google.protobuf.ByteString;
import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.transport.proto.RaftWire;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;

/** Validation at the network boundary; cluster identity is not authentication. */
public final class EnvelopeCodec {
    public static final int MAX_WIRE_BYTES=2*1024*1024;
    private final String cluster;
    private final NodeId self;
    private final Set<NodeId> voters;
    private final String configuration;
    public EnvelopeCodec(String cluster,NodeId self,Collection<NodeId> voters) {
        this(cluster,self,voters,"raft-v1");
    }
    public EnvelopeCodec(String cluster,NodeId self,Collection<NodeId> voters,String applicationId) {
        validateId(cluster,128); this.cluster=cluster; this.self=Objects.requireNonNull(self);
        this.voters=Set.copyOf(voters);
        if(this.voters.size()!=3 || !this.voters.contains(self)) throw new IllegalArgumentException("Three voters including self required");
        this.voters.forEach(id->validateId(id.value(),64));
        if(applicationId==null || applicationId.length()>256 || !applicationId.matches("[A-Za-z0-9_./=:-]+"))throw new IllegalArgumentException("Invalid application identity");
        var canonical=String.join(",",this.voters.stream().map(NodeId::value).sorted().toList())+"|"+applicationId;
        try { configuration=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.US_ASCII))); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static void validateId(String id,int limit) {
        if(id==null || id.length()>limit || !id.matches("[A-Za-z0-9][A-Za-z0-9_.-]*")) throw new IllegalArgumentException("Invalid identity");
    }
    public RaftWire.Envelope encode(NodeId to,RaftRpc rpc) {
        if(to.equals(self) || !voters.contains(to)) throw new IllegalArgumentException("Unknown recipient");
        var e=RaftWire.Envelope.newBuilder().setVersion(1).setClusterId(cluster).setConfigurationId(configuration).setFromNode(self.value()).setToNode(to.value());
        switch(rpc) {
            case RaftRpc.RequestVote v -> e.setRequestVote(RaftWire.RequestVote.newBuilder().setTerm(v.term()).setLastIndex(v.lastLogIndex()).setLastTerm(v.lastLogTerm()));
            case RaftRpc.VoteResponse v -> e.setVoteResponse(RaftWire.VoteResponse.newBuilder().setTerm(v.term()).setGranted(v.granted()));
            case RaftRpc.AppendResponse a -> e.setAppendResponse(RaftWire.AppendResponse.newBuilder().setTerm(a.term()).setRequestId(id(a.requestId())).setSuccess(a.success()).setMatchIndex(a.matchIndex()));
            case RaftRpc.AppendEntries a -> {
                var b=RaftWire.AppendEntries.newBuilder().setTerm(a.term()).setRequestId(id(a.requestId())).setPrevIndex(a.prevLogIndex()).setPrevTerm(a.prevLogTerm()).setLeaderCommit(a.leaderCommit());
                for(var entry:a.entries()) b.addEntries(RaftWire.Entry.newBuilder().setIndex(entry.index()).setTerm(entry.term())
                        .setType(entry.type()==LogEntry.Type.NO_OP?RaftWire.Entry.Type.NO_OP:RaftWire.Entry.Type.COMMAND).setCommand(ByteString.copyFrom(entry.command())));
                e.setAppendEntries(b);
            }
        }
        return e.build();
    }
    public RaftEvent.RpcReceived decode(RaftWire.Envelope e) {
        if(e.getSerializedSize()>MAX_WIRE_BYTES || e.getVersion()!=1 || !cluster.equals(e.getClusterId()) || !configuration.equals(e.getConfigurationId()) || !self.value().equals(e.getToNode())) {
            throw new IllegalArgumentException("Wrong envelope version, cluster, recipient or size");
        }
        var from=new NodeId(e.getFromNode());
        if(from.equals(self) || !voters.contains(from)) throw new IllegalArgumentException("Unknown sender");
        RaftRpc rpc=switch(e.getRpcCase()) {
            case REQUEST_VOTE -> { var v=e.getRequestVote(); yield new RaftRpc.RequestVote(v.getTerm(),v.getLastIndex(),v.getLastTerm()); }
            case VOTE_RESPONSE -> { var v=e.getVoteResponse(); yield new RaftRpc.VoteResponse(v.getTerm(),v.getGranted()); }
            case APPEND_RESPONSE -> { var a=e.getAppendResponse(); yield new RaftRpc.AppendResponse(a.getTerm(),id(a.getRequestId()),a.getSuccess(),a.getMatchIndex()); }
            case APPEND_ENTRIES -> {
                var a=e.getAppendEntries(); if(a.getEntriesCount()>RaftRpc.MAX_ENTRIES) throw new IllegalArgumentException("Too many entries");
                var entries=new ArrayList<LogEntry>();
                for(var entry:a.getEntriesList()) {
                    var type=switch(entry.getType()) {
                        case NO_OP -> LogEntry.Type.NO_OP; case COMMAND -> LogEntry.Type.COMMAND;
                        case UNRECOGNIZED -> throw new IllegalArgumentException("Unknown entry type");
                    };
                    entries.add(new LogEntry(entry.getIndex(),entry.getTerm(),type,entry.getCommand().toByteArray()));
                }
                yield new RaftRpc.AppendEntries(a.getTerm(),id(a.getRequestId()),a.getPrevIndex(),a.getPrevTerm(),entries,a.getLeaderCommit());
            }
            case RPC_NOT_SET -> throw new IllegalArgumentException("Missing RPC");
        };
        return new RaftEvent.RpcReceived(from,rpc);
    }
    private static RaftWire.OperationId id(OperationId id) { return RaftWire.OperationId.newBuilder().setIncarnation(id.incarnation()).setSequence(id.sequence()).build(); }
    private static OperationId id(RaftWire.OperationId id) { return new OperationId(id.getIncarnation(),id.getSequence()); }
}
