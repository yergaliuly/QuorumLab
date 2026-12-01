package io.github.yergaliuly.quorumlab.client;

import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.util.*;

/** One serial session. An uncertain request remains pending; retry never allocates a new sequence. */
public final class KvClient {
    private final UUID clientId;
    private final List<String> endpoints;
    private final ClientTransport transport;
    private long nextSequence=1;
    private int endpointIndex;
    private KvCommand pending;
    private Bytes pendingBytes;
    private boolean inFlight;

    public KvClient(UUID clientId,List<String> endpoints,ClientTransport transport) {
        this.clientId=Objects.requireNonNull(clientId,"clientId"); this.endpoints=List.copyOf(endpoints);
        this.transport=Objects.requireNonNull(transport,"transport");
        if(this.endpoints.isEmpty() || this.endpoints.stream().anyMatch(String::isBlank)
                || new HashSet<>(this.endpoints).size()!=this.endpoints.size())throw new IllegalArgumentException("Endpoints must be nonempty and distinct");
    }
    public synchronized long nextSequence() { return nextSequence; }
    public synchronized Optional<KvCommand> pending() { return Optional.ofNullable(pending); }
    public synchronized ClientReply put(String key,Bytes value,int attempts) { return begin(KvCommand.put(clientId,nextSequence,key,value),attempts); }
    public synchronized ClientReply delete(String key,int attempts) { return begin(KvCommand.delete(clientId,nextSequence,key),attempts); }
    public synchronized ClientReply cas(String key,long revision,Bytes value,int attempts) { return begin(KvCommand.cas(clientId,nextSequence,key,revision,value),attempts); }
    public synchronized ClientReply get(String key,int attempts) { return begin(KvCommand.get(key),attempts); }
    public synchronized ClientReply retry(int attempts) {
        validateAttempts(attempts);
        if(inFlight || pending==null)throw new IllegalStateException("Retry requires one idle pending request");
        return transmit(attempts);
    }
    private ClientReply begin(KvCommand command,int attempts) {
        validateAttempts(attempts);
        if(inFlight || pending!=null)throw new IllegalStateException("Resolve the pending request before starting another operation");
        pending=command; pendingBytes=Bytes.copyOf(CommandCodec.encode(command)); return transmit(attempts);
    }
    private ClientReply transmit(int attempts) {
        inFlight=true;
        try {
            ClientReply latest=new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty());
            for(int attempt=0;attempt<attempts;attempt++) {
                try { latest=Objects.requireNonNull(transport.send(endpoints.get(endpointIndex),pendingBytes),"transport reply"); }
                catch(IOException uncertain) { latest=new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty()); }
                if(latest instanceof ClientReply.Completed completed) {
                    if(pending.operation()==KvCommand.Operation.GET || completed.result().code().consumesSequence()) {
                        if(pending.request().isPresent())nextSequence=Math.incrementExact(nextSequence);
                        pending=null; pendingBytes=null;
                    }
                    return latest;
                }
                var retry=(ClientReply.Retry)latest;
                int hinted=retry.leaderHint().map(endpoints::indexOf).orElse(-1);
                endpointIndex=hinted>=0?hinted:(endpointIndex+1)%endpoints.size();
            }
            return latest;
        } finally { inFlight=false; }
    }
    private static void validateAttempts(int attempts) { if(attempts<1)throw new IllegalArgumentException("Attempts must be positive"); }
}
