package io.github.yergaliuly.quorumlab.transport;

import io.github.yergaliuly.quorumlab.core.*;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GrpcTransportTest {
    final NodeId a=new NodeId("a"),b=new NodeId("b"),c=new NodeId("c");
    @Test void deliversOverRealSocketAndReturnsResponsesAsSeparateEnvelopes() throws Exception {
        var qa=new LinkedBlockingQueue<RaftEvent.RpcReceived>(); var qb=new LinkedBlockingQueue<RaftEvent.RpcReceived>();
        // Port zero is only a transport test convenience; production config requires explicit ports.
        try(var receiver=new GrpcTransport("test",b,Map.of(a,address(1),c,address(2)),address(0),qb::offer)) {
            receiver.start();
            try(var sender=new GrpcTransport("test",a,Map.of(b,address(receiver.port()),c,address(2)),address(0),qa::offer)) {
                sender.start(); var rpc=new RaftRpc.RequestVote(1,0,0); sender.send(b,rpc);
                assertEquals(new RaftEvent.RpcReceived(a,rpc),qb.poll(8,TimeUnit.SECONDS));
                assertNull(qa.poll(100,TimeUnit.MILLISECONDS),"Transport receipt is not a Raft reply");
                assertEquals(1,sender.metrics().sent());
                int bytes=new EnvelopeCodec("test",a,java.util.List.of(a,b,c),"raft-v1").encode(b,rpc).getSerializedSize();
                assertEquals(bytes,sender.metrics().sentPayloadBytes());
                assertEquals(bytes,receiver.metrics().receivedPayloadBytes());
            }
        }
    }
    @Test void rejectsForeignClusterAndOverloadedQueueWithoutDelivery() throws Exception {
        var queue=new LinkedBlockingQueue<RaftEvent.RpcReceived>();
        try(var receiver=new GrpcTransport("right",b,Map.of(a,address(1),c,address(2)),address(0),queue::offer)) {
            receiver.start();
            try(var sender=new GrpcTransport("wrong",a,Map.of(b,address(receiver.port()),c,address(2)),address(0),e->true)) {
                sender.start(); sender.send(b,new RaftRpc.RequestVote(1,0,0));
                awaitFailure(sender); assertTrue(queue.isEmpty());
            }
        }
        try(var receiver=new GrpcTransport("right",b,Map.of(a,address(1),c,address(2)),address(0),e->false)) {
            receiver.start();
            try(var sender=new GrpcTransport("right",a,Map.of(b,address(receiver.port()),c,address(2)),address(0),e->true)) {
                sender.start(); sender.send(b,new RaftRpc.RequestVote(1,0,0));
                awaitFailure(sender); assertEquals(1,receiver.metrics().dropped());
            }
        }
    }
    private static void awaitFailure(GrpcTransport t) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(t.metrics().failed()==0 && System.nanoTime()<end) Thread.sleep(10);
        assertTrue(t.metrics().failed()>0);
    }
    private static InetSocketAddress address(int port) { return new InetSocketAddress("127.0.0.1",port); }
}
