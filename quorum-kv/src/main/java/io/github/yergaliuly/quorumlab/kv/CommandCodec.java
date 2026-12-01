package io.github.yergaliuly.quorumlab.kv;

import java.nio.*;
import java.nio.charset.*;
import java.security.*;
import java.util.*;

/** Versioned canonical bytes for WAL payloads and dedup identity, not a network authentication scheme. */
public final class CommandCodec {
    private static final int MAGIC=0x51434d44, VERSION=1;
    public static final int MAX_ENCODED_BYTES=12+24+KvCommand.MAX_KEY_BYTES+KvCommand.MAX_VALUE_BYTES+8;
    private CommandCodec() { }
    static byte[] keyBytes(String key) {
        Objects.requireNonNull(key,"key");
        try {
            var encoded=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(key));
            if(encoded.remaining()==0 || encoded.remaining()>KvCommand.MAX_KEY_BYTES)throw new IllegalArgumentException("Key must contain 1..256 UTF-8 bytes");
            byte[] bytes=new byte[encoded.remaining()]; encoded.get(bytes); return bytes;
        } catch(CharacterCodingException invalid) { throw new IllegalArgumentException("Invalid Unicode key",invalid); }
    }
    public static byte[] encode(KvCommand command) {
        Objects.requireNonNull(command,"command"); byte[] key=keyBytes(command.key());
        int size=12+key.length+command.value().size()+(command.request().isPresent()?24:0)+(command.operation()==KvCommand.Operation.CAS?8:0);
        var output=ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        output.putInt(MAGIC).put((byte)VERSION).put((byte)command.operation().ordinal());
        command.request().ifPresent(request->output.putLong(request.clientId().getMostSignificantBits())
                .putLong(request.clientId().getLeastSignificantBits()).putLong(request.sequence()));
        output.putShort((short)key.length).put(key).putInt(command.value().size()).put(command.value().toArray());
        if(command.operation()==KvCommand.Operation.CAS)output.putLong(command.expectedRevision());
        return output.array();
    }
    public static KvCommand decode(byte[] bytes) {
        Objects.requireNonNull(bytes,"bytes");
        if(bytes.length>MAX_ENCODED_BYTES)throw new IllegalArgumentException("Oversized command");
        try {
            var input=ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
            if(input.getInt()!=MAGIC || Byte.toUnsignedInt(input.get())!=VERSION)throw new IllegalArgumentException("Unknown command magic/version");
            int code=Byte.toUnsignedInt(input.get());
            if(code>=KvCommand.Operation.values().length)throw new IllegalArgumentException("Unknown operation");
            var operation=KvCommand.Operation.values()[code];
            Optional<KvCommand.RequestId> request=Optional.empty();
            if(operation!=KvCommand.Operation.GET)request=Optional.of(new KvCommand.RequestId(new UUID(input.getLong(),input.getLong()),input.getLong()));
            int keyLength=Short.toUnsignedInt(input.getShort());
            if(keyLength==0 || keyLength>KvCommand.MAX_KEY_BYTES || keyLength>input.remaining())throw new IllegalArgumentException("Invalid key length");
            var keyBuffer=input.slice(); keyBuffer.limit(keyLength);
            String key=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(keyBuffer).toString(); input.position(input.position()+keyLength);
            int valueLength=input.getInt();
            if(valueLength<0 || valueLength>KvCommand.MAX_VALUE_BYTES || valueLength>input.remaining())throw new IllegalArgumentException("Invalid value length");
            byte[] value=new byte[valueLength]; input.get(value);
            long revision=operation==KvCommand.Operation.CAS?input.getLong():0;
            if(input.hasRemaining())throw new IllegalArgumentException("Trailing command bytes");
            return new KvCommand(operation,key,Bytes.copyOf(value),revision,request);
        } catch(BufferUnderflowException | CharacterCodingException invalid) {
            throw new IllegalArgumentException("Incomplete or malformed command",invalid);
        }
    }
    public static Bytes hash(KvCommand command) {
        try { return Bytes.copyOf(MessageDigest.getInstance("SHA-256").digest(encode(command))); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException("JDK must provide SHA-256",impossible); }
    }
}
