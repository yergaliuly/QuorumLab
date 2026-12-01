package io.github.yergaliuly.quorumlab.kv;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record KvCommand(Operation operation,String key,Bytes value,long expectedRevision,Optional<RequestId> request) {
    public static final int MAX_KEY_BYTES=256, MAX_VALUE_BYTES=65536;
    public enum Operation { GET, PUT, DELETE, CAS }
    public record RequestId(UUID clientId,long sequence) {
        public RequestId {
            Objects.requireNonNull(clientId,"clientId");
            if(sequence<=0)throw new IllegalArgumentException("Sequence must be positive");
        }
    }
    public KvCommand {
        Objects.requireNonNull(operation,"operation"); Objects.requireNonNull(value,"value"); Objects.requireNonNull(request,"request");
        CommandCodec.keyBytes(key);
        if(value.size()>MAX_VALUE_BYTES || expectedRevision<0 || (operation!=Operation.CAS && expectedRevision!=0)
                || ((operation==Operation.GET || operation==Operation.DELETE) && value.size()!=0)
                || (operation==Operation.GET)!=request.isEmpty())throw new IllegalArgumentException("Invalid command fields");
    }
    public static KvCommand get(String key) { return new KvCommand(Operation.GET,key,Bytes.empty(),0,Optional.empty()); }
    public static KvCommand put(UUID id,long seq,String key,Bytes value) { return mutation(Operation.PUT,id,seq,key,value,0); }
    public static KvCommand delete(UUID id,long seq,String key) { return mutation(Operation.DELETE,id,seq,key,Bytes.empty(),0); }
    public static KvCommand cas(UUID id,long seq,String key,long revision,Bytes value) { return mutation(Operation.CAS,id,seq,key,value,revision); }
    private static KvCommand mutation(Operation op,UUID id,long seq,String key,Bytes value,long revision) {
        return new KvCommand(op,key,value,revision,Optional.of(new RequestId(id,seq)));
    }
}
