package io.github.yergaliuly.quorumlab.bench;

import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.integration.lab.ClientHistory;
import io.github.yergaliuly.quorumlab.kv.*;
import java.net.URI;
import java.time.Duration;
import java.util.*;

/** Real SDK session: retries retain canonical bytes and sequence, and each logical call gets one history interval. */
public final class BenchSession {
    private final UUID id;
    private final int number;
    private final ClientHistory history;
    private final KvClient client;
    private final long attemptNanos;
    private int attempts;
    private String endpoint="";
    public BenchSession(UUID id,int number,List<String> endpoints,ClientTransport transport,ClientHistory history,Duration attemptDeadline) {
        for(String endpoint:endpoints) {
            var uri=URI.create(endpoint);
            if(!"http".equals(uri.getScheme()) || uri.getHost()==null || !uri.getPath().isEmpty() || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null)throw new IllegalArgumentException("Invalid HTTP base endpoint");
        }
        this.id=id;this.number=number;this.history=history;attemptNanos=attemptDeadline.toNanos();
        if(attemptNanos<=0)throw new IllegalArgumentException("Invalid attempt deadline");
        client=new KvClient(id,endpoints,(target,bytes)->{attempts++;endpoint=target;return transport.send(target,bytes);});
    }
    public OperationSample execute(boolean read,String key,Bytes value,String phase,Duration budget) throws InterruptedException {
        if(client.pending().isPresent())throw new IllegalStateException("Unresolved request; cannot advance the client");
        if(budget.toNanos()<attemptNanos)throw new IllegalArgumentException("Budget must cover an attempt");
        var command=read?KvCommand.get(key):KvCommand.put(id,client.nextSequence(),key,value);
        attempts=0;endpoint="";long start=System.nanoTime(),end=start+budget.toNanos(),operation=history.begin(command);
        var reply=read?client.get(key,1):client.put(key,value,1);
        while(reply instanceof ClientReply.Retry && end-System.nanoTime()>attemptNanos) {
            Thread.sleep(10);
            if(end-System.nanoTime()<attemptNanos)break;
            reply=client.retry(1);
        }
        String outcome="UNKNOWN",code="";long revision=0;
        if(reply instanceof ClientReply.Completed done) {
            history.complete(operation,done.result());code=done.result().code().name();revision=done.result().revision();
            outcome=done.result().code()==KvResult.Code.OK || (read && done.result().code()==KvResult.Code.KEY_NOT_FOUND)?"OK":"REJECTED";
        }
        return new OperationSample(operation,number,phase,command.operation().name(),start,System.nanoTime(),attempts,outcome,code,revision,endpoint);
    }
}
