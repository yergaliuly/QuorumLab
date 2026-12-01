package io.github.yergaliuly.quorumlab.transport;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.core.port.Transport;
import io.github.yergaliuly.quorumlab.transport.proto.*;
import io.grpc.*;
import io.grpc.netty.shaded.io.grpc.netty.*;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;

/** Plaintext peer adapter for a trusted isolated network. Bounded calls; Raft owns retries. */
public final class GrpcTransport implements Transport,AutoCloseable {
    public record Metrics(long sent,long received,long failed,long dropped,int inFlight,long sentPayloadBytes,long receivedPayloadBytes) {}
    private record Peer(ManagedChannel channel,PeerGrpc.PeerStub stub,Semaphore slots) {}
    private final EnvelopeCodec codec;
    private final Map<NodeId,Peer> peers=new HashMap<>();
    private final Server server;
    private final ExecutorService callbacks=Executors.newFixedThreadPool(2,Thread.ofPlatform().daemon().name("peer-callback-",0).factory());
    private final AtomicLong sent=new AtomicLong(),received=new AtomicLong(),failed=new AtomicLong(),dropped=new AtomicLong();
    private final AtomicLong sentPayloadBytes=new AtomicLong(),receivedPayloadBytes=new AtomicLong();
    private final AtomicBoolean closed=new AtomicBoolean();
    public GrpcTransport(String cluster,NodeId self,Map<NodeId,InetSocketAddress> addresses,InetSocketAddress bind,
                         Predicate<RaftEvent.RpcReceived> accept) {
        this(cluster,self,addresses,bind,accept,"raft-v1");
    }
    public GrpcTransport(String cluster,NodeId self,Map<NodeId,InetSocketAddress> addresses,InetSocketAddress bind,
                         Predicate<RaftEvent.RpcReceived> accept,String applicationId) {
        var voters=new ArrayList<>(addresses.keySet()); voters.add(self); codec=new EnvelopeCodec(cluster,self,voters,applicationId);
        addresses.forEach((id,address)->{
            var channel=NettyChannelBuilder.forAddress(address.getHostString(),address.getPort()).usePlaintext()
                    .maxInboundMessageSize(EnvelopeCodec.MAX_WIRE_BYTES).executor(callbacks).build();
            peers.put(id,new Peer(channel,PeerGrpc.newStub(channel),new Semaphore(64)));
        });
        server=NettyServerBuilder.forAddress(bind).maxInboundMessageSize(EnvelopeCodec.MAX_WIRE_BYTES)
                .maxConcurrentCallsPerConnection(64).directExecutor().addService(new PeerGrpc.PeerImplBase() {
            @Override public void deliver(RaftWire.Envelope envelope,StreamObserver<RaftWire.Receipt> observer) {
                try {
                    var input=codec.decode(envelope);
                    if(closed.get() || !accept.test(input)) { dropped.incrementAndGet(); observer.onError(Status.RESOURCE_EXHAUSTED.asRuntimeException()); return; }
                    received.incrementAndGet();receivedPayloadBytes.addAndGet(envelope.getSerializedSize()); observer.onNext(RaftWire.Receipt.getDefaultInstance()); observer.onCompleted();
                } catch(IllegalArgumentException | ArithmeticException invalid) { observer.onError(Status.INVALID_ARGUMENT.withDescription(invalid.getMessage()).asRuntimeException()); }
            }
        }).build();
    }
    public void start() throws IOException { server.start(); }
    public int port() { return server.getPort(); }
    @Override public void send(Effect.SendRpc effect) { send(effect.to(),effect.rpc()); }
    public void send(NodeId to,RaftRpc rpc) {
        var peer=peers.get(to); if(peer==null) throw new IllegalArgumentException("Unknown peer");
        var envelope=codec.encode(to,rpc);
        if(closed.get() || !peer.slots.tryAcquire()) { dropped.incrementAndGet(); return; }
        sent.incrementAndGet();
        sentPayloadBytes.addAndGet(envelope.getSerializedSize()); // Serialized RPC attempts, excludes HTTP/2/TCP framing and retransmission.
        peer.stub.withDeadlineAfter(750,TimeUnit.MILLISECONDS).deliver(envelope,new StreamObserver<>() {
            @Override public void onNext(RaftWire.Receipt receipt) { }
            @Override public void onError(Throwable error) { failed.incrementAndGet(); peer.slots.release(); }
            @Override public void onCompleted() { peer.slots.release(); }
        });
    }
    public Metrics metrics() { return new Metrics(sent.get(),received.get(),failed.get(),dropped.get(),peers.values().stream().mapToInt(p->64-p.slots.availablePermits()).sum(),sentPayloadBytes.get(),receivedPayloadBytes.get()); }
    @Override public void close() {
        if(!closed.compareAndSet(false,true))return;
        server.shutdownNow(); peers.values().forEach(p->p.channel.shutdownNow());
        try {
            server.awaitTermination(3,TimeUnit.SECONDS);
            for(var peer:peers.values())peer.channel.awaitTermination(3,TimeUnit.SECONDS);
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
        callbacks.shutdownNow();
    }
}
