package io.github.yergaliuly.quorumlab.integration.lab;

import io.github.yergaliuly.quorumlab.checker.*;
import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;

/** One logical clock across all client threads; timeouts leave the interval open. */
public final class ClientHistory {
    @FunctionalInterface public interface Call<T> { T send(KvCommand command) throws Exception; }
    private final int maxSessions;
    private long event;
    private final List<HistoryOperation> operations=new ArrayList<>();
    public ClientHistory(int maxSessions) { this.maxSessions=maxSessions;new ExternalHistory(1,maxSessions,List.of()); }
    public synchronized long begin(KvCommand command) {
        long id=operations.size();operations.add(HistoryOperation.pending(id,++event,command));return id;
    }
    public synchronized void complete(long id,KvResult result) {
        var pending=operations.get(Math.toIntExact(id));
        if(pending.result().isPresent())throw new IllegalStateException("Operation already completed");
        operations.set((int)id,HistoryOperation.completed(id,pending.invokedAt(),++event,pending.command(),result));
    }
    public KvResult commit(KvCommand command,Call<KvResult> call) throws Exception {
        long id=begin(command);var result=call.send(command);complete(id,result);return result;
    }
    public ClientReply attempt(KvCommand command,Call<ClientReply> call) throws Exception {
        long id=begin(command);var reply=call.send(command);
        if(reply instanceof ClientReply.Completed done)complete(id,done.result());return reply;
    }
    public synchronized ExternalHistory snapshot() { return new ExternalHistory(1,maxSessions,List.copyOf(operations)); }
}
