package io.github.yergaliuly.quorumlab.transport;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.transport.proto.RaftWire;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EnvelopeCodecTest {
    final NodeId a=new NodeId("a"),b=new NodeId("b"),c=new NodeId("c");
    final EnvelopeCodec sender=new EnvelopeCodec("cluster",a,List.of(a,b,c));
    final EnvelopeCodec receiver=new EnvelopeCodec("cluster",b,List.of(a,b,c));
    @Test void roundTripsEveryRpcIncludingBinaryCommands() throws Exception {
        var id=new OperationId(8,9);
        for(var rpc:List.of(new RaftRpc.RequestVote(3,2,2),new RaftRpc.VoteResponse(3,true),
                new RaftRpc.AppendEntries(3,id,0,0,List.of(new LogEntry(1,2,LogEntry.Type.COMMAND,new byte[]{0,-1,42})),0),
                new RaftRpc.AppendEntries(3,id,2,2,List.of(),2),new RaftRpc.AppendResponse(3,id,true,2),
                new RaftRpc.AppendResponse(3,id,false,0,101),
                new RaftRpc.InstallSnapshot(3,id,SnapshotChunk.of(new SnapshotMetadata(new LogPosition(100,2),3,"a".repeat(64)),0,new byte[]{0,-1,42})),
                new RaftRpc.SnapshotResponse(3,id,true,3,true),new RaftRpc.SnapshotResponse(3,id,false,0,false))) {
            var wire=RaftWire.Envelope.parseFrom(sender.encode(b,rpc).toByteArray());
            assertEquals(new RaftEvent.RpcReceived(a,rpc),receiver.decode(wire));
        }
    }
    @Test void rejectsWrongIdentityVersionMissingBodyAndMalformedCoreFields() {
        var good=sender.encode(b,new RaftRpc.RequestVote(1,0,0));
        for(var bad:List.of(good.toBuilder().setVersion(1).build(),good.toBuilder().setVersion(3).build(),good.toBuilder().setClusterId("other").build(),
                good.toBuilder().setFromNode("outsider").build(),good.toBuilder().setFromNode("b").build(),
                good.toBuilder().setToNode("a").build(),good.toBuilder().clearRpc().build(),
                good.toBuilder().setRequestVote(RaftWire.RequestVote.newBuilder().setTerm(-1)).build(),
                good.toBuilder().setAppendResponse(RaftWire.AppendResponse.newBuilder().setTerm(1)).build())) {
            assertThrows(IllegalArgumentException.class,()->receiver.decode(bad));
        }
        assertThrows(IllegalArgumentException.class,()->sender.encode(new NodeId("x"),new RaftRpc.VoteResponse(1,false)));
    }
    @Test void rejectsUnknownEntryTypeOversizedBatchAndNoOpPayload() {
        var entry=RaftWire.Entry.newBuilder().setIndex(1).setTerm(1).setTypeValue(99).build();
        var append=RaftWire.AppendEntries.newBuilder().setTerm(1).setRequestId(RaftWire.OperationId.newBuilder().setIncarnation(1).setSequence(1));
        var wire=sender.encode(b,new RaftRpc.RequestVote(1,0,0)).toBuilder();
        assertThrows(IllegalArgumentException.class,()->receiver.decode(wire.setAppendEntries(append.addEntries(entry)).build()));
        append.clearEntries().addEntries(entry.toBuilder().setTypeValue(0).setCommand(com.google.protobuf.ByteString.copyFromUtf8("x")));
        assertThrows(IllegalArgumentException.class,()->receiver.decode(wire.setAppendEntries(append).build()));
        append.clearEntries(); for(int i=1;i<=65;i++) append.addEntries(entry.toBuilder().setTypeValue(0).setIndex(i));
        assertThrows(IllegalArgumentException.class,()->receiver.decode(wire.setAppendEntries(append).build()));
    }
    @Test void rejectsDifferentMembershipOrApplicationSemanticsEvenWithSameClusterName() {
        var wire=sender.encode(b,new RaftRpc.RequestVote(1,0,0));
        var otherVoters=new EnvelopeCodec("cluster",b,List.of(a,b,new NodeId("d")));
        var otherApplication=new EnvelopeCodec("cluster",b,List.of(a,b,c),"kv-v1/max-sessions=7");
        assertThrows(IllegalArgumentException.class,()->otherVoters.decode(wire));
        assertThrows(IllegalArgumentException.class,()->otherApplication.decode(wire));
    }
    @Test void rejectsMalformedSnapshotLengthsOffsetsAndFinalFlag() {
        var rpc=new RaftRpc.InstallSnapshot(3,new OperationId(1,1),SnapshotChunk.of(new SnapshotMetadata(new LogPosition(10,2),3,"a".repeat(64)),0,new byte[3]));
        var good=sender.encode(b,rpc);var chunk=good.getInstallSnapshot();
        for(var malformed:List.of(chunk.toBuilder().setOffset(-1),chunk.toBuilder().setDone(false),chunk.toBuilder().clearData(),
                chunk.toBuilder().setData(com.google.protobuf.ByteString.copyFrom(new byte[SnapshotMetadata.MAX_CHUNK_BYTES+1])),
                chunk.toBuilder().setMetadata(chunk.getMetadata().toBuilder().setLength(Long.MAX_VALUE)),chunk.toBuilder().clearMetadata())) {
            assertThrows(IllegalArgumentException.class,()->receiver.decode(good.toBuilder().setInstallSnapshot(malformed).build()));
        }
    }
}
