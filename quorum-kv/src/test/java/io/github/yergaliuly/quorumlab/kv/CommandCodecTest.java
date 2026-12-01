package io.github.yergaliuly.quorumlab.kv;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

class CommandCodecTest {
    static final UUID CLIENT=new UUID(1,2);
    @Test void getHasStableGoldenEncodingAndMutationRoundtrips() {
        assertEquals("51434d44010000017800000000",HexFormat.of().formatHex(CommandCodec.encode(KvCommand.get("x"))));
        var commands=List.of(KvCommand.get("ключ"),KvCommand.put(CLIENT,1,"a",Bytes.copyOf(new byte[]{0,1,-1})),
                KvCommand.delete(CLIENT,2,"a"),KvCommand.cas(CLIENT,3,"a",8,Bytes.empty()));
        for(var command:commands) {
            assertEquals(command,CommandCodec.decode(CommandCodec.encode(command)));
            assertEquals(32,CommandCodec.hash(command).size());
        }
        assertNotEquals(CommandCodec.hash(commands.get(1)),CommandCodec.hash(KvCommand.put(CLIENT,1,"a",Bytes.empty())));
    }
    @Test void bytesOwnInputAndOutputAndCompareContents() {
        byte[] input={1,2}; var value=Bytes.copyOf(input); input[0]=3; value.toArray()[1]=4;
        assertEquals(Bytes.copyOf(new byte[]{1,2}),value); assertEquals(value.hashCode(),Bytes.copyOf(new byte[]{1,2}).hashCode());
    }
    @Test void keyLimitsCountUtf8BytesAndRejectInvalidUnicode() {
        assertDoesNotThrow(()->KvCommand.get("é".repeat(128)));
        assertThrows(IllegalArgumentException.class,()->KvCommand.get("é".repeat(129)));
        assertThrows(IllegalArgumentException.class,()->KvCommand.get(""));
        assertThrows(IllegalArgumentException.class,()->KvCommand.get("\ud800"));
        assertDoesNotThrow(()->KvCommand.put(CLIENT,1,"x",Bytes.copyOf(new byte[65536])));
        assertThrows(IllegalArgumentException.class,()->KvCommand.put(CLIENT,1,"x",Bytes.copyOf(new byte[65537])));
        assertThrows(IllegalArgumentException.class,()->KvCommand.put(CLIENT,0,"x",Bytes.empty()));
        assertThrows(IllegalArgumentException.class,()->KvCommand.cas(CLIENT,1,"x",-1,Bytes.empty()));
    }
    @Test void allIncompletePrefixesAndTrailingBytesAreRejected() {
        byte[] encoded=CommandCodec.encode(KvCommand.cas(CLIENT,3,"x",2,Bytes.copyOf(new byte[]{7})));
        for(int i=0;i<encoded.length;i++) { int end=i; assertThrows(IllegalArgumentException.class,()->CommandCodec.decode(Arrays.copyOf(encoded,end))); }
        assertThrows(IllegalArgumentException.class,()->CommandCodec.decode(Arrays.copyOf(encoded,encoded.length+1)));
    }
    @Test void rejectsMagicVersionOperationMalformedUtf8AndOversizeLengthsBeforeAllocation() {
        byte[] encoded=CommandCodec.encode(KvCommand.get("x"));
        for(int offset:List.of(0,4,5)) {
            byte[] broken=encoded.clone(); broken[offset]=(byte)0xff;
            assertThrows(IllegalArgumentException.class,()->CommandCodec.decode(broken));
        }
        byte[] malformed=encoded.clone(); malformed[8]=(byte)0xff;
        assertThrows(IllegalArgumentException.class,()->CommandCodec.decode(malformed));
        byte[] oversized=encoded.clone(); ByteBuffer.wrap(oversized).putInt(9,Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,()->CommandCodec.decode(oversized));
    }
}
