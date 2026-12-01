package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.CRC32C;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotFormatTest {
    final UUID id=new UUID(0,1);
    final KvCommand original=KvCommand.put(id,1,"a",Bytes.copyOf(new byte[]{0,-1}));
    KvImage image() {
        return new KvImage(10,Map.of("a",new KvImage.Cell(original.value(),5,false),"z",new KvImage.Cell(Bytes.empty(),9,true)),
                Map.of(id,new KvImage.Session(1,CommandCodec.hash(original),KvResult.of(KvResult.Code.OK,5))));
    }
    byte[] encoded() throws IOException {var bytes=new ByteArrayOutputStream();SnapshotFormat.write(bytes,new LogPosition(10,3),image());return bytes.toByteArray();}
    @Test void emptyGoldenVectorIncludesCrcAndSha256() throws Exception {
        var bytes=new ByteArrayOutputStream();var metadata=SnapshotFormat.write(bytes,new LogPosition(7,2),new KvImage(7,Map.of(),Map.of()));
        assertEquals("51534e50000100000000000000070000000000000002000000000000000016affb48",HexFormat.of().formatHex(bytes.toByteArray()));
        assertEquals(34,metadata.length());assertEquals("c5c8af832927ea723461aea21ae83cef2f87b69066d54dfaed0071f8c998225d",metadata.sha256());
        assertEquals(metadata,SnapshotFormat.read(new ByteArrayInputStream(bytes.toByteArray())).metadata());
    }
    @Test void roundTripRetainsTombstoneRevisionAndDedupResult() throws Exception {
        var decoded=SnapshotFormat.read(new ByteArrayInputStream(encoded()));assertEquals(image(),decoded.image());
        var restored=new KvStateMachine(10,decoded.image());
        var duplicate=restored.apply(new LogEntry(11,3,LogEntry.Type.COMMAND,CommandCodec.encode(original))).orElseThrow();
        assertEquals(KvResult.of(KvResult.Code.OK,5),duplicate);assertEquals(5,restored.image().cells().get("a").revision());
        var mismatch=restored.apply(new LogEntry(12,3,LogEntry.Type.COMMAND,CommandCodec.encode(KvCommand.cas(id,2,"z",0,Bytes.empty())))).orElseThrow();
        assertEquals(KvResult.of(KvResult.Code.CAS_MISMATCH,9),mismatch);
    }
    @Test void everyTruncationAndSingleByteCorruptionIsRejected() throws Exception {
        var good=encoded();
        for(int size=0;size<good.length;size++){var prefix=Arrays.copyOf(good,size);assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(prefix)),"prefix "+size);}
        for(int i=0;i<good.length;i++){var bad=good.clone();bad[i]^=1;assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(bad)),"byte "+i);}
        assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(Arrays.copyOf(good,good.length+1))));
    }
    @Test void semanticAndAllocationBoundsAreCheckedEvenWithValidCrc() throws Exception {
        for(int field:new int[]{22,26}) {
            var bad=encoded();ByteBuffer.wrap(bad).putInt(field,Integer.MAX_VALUE);seal(bad);
            assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(bad)));
        }
        var invalidUtf8=encoded();invalidUtf8[32]=(byte)255;seal(invalidUtf8);
        assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(invalidUtf8)));
        var invalidFlag=encoded();invalidFlag[41]=2;seal(invalidFlag);
        assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(invalidFlag)));
        var oversized=encoded();ByteBuffer.wrap(oversized).putInt(42,65537);seal(oversized);
        assertThrows(IOException.class,()->SnapshotFormat.read(new ByteArrayInputStream(oversized)));
    }
    @Test void maximumValueAndUnicodeKeyRoundTripWithoutClosingOwnedStreams() throws Exception {
        var bytes=new ByteArrayOutputStream(){@Override public void close(){fail("Codec does not own output");}};
        var image=new KvImage(1,Map.of("курс/USD",new KvImage.Cell(Bytes.copyOf(new byte[65536]),1,false)),Map.of());
        SnapshotFormat.write(bytes,new LogPosition(1,1),image);
        var input=new ByteArrayInputStream(bytes.toByteArray()){@Override public void close(){fail("Codec does not own input");}};
        assertEquals(image,SnapshotFormat.read(input).image());
    }
    @Test void boundaryMismatchFailsBeforeWritingAnything() {
        var bytes=new ByteArrayOutputStream();assertThrows(IllegalArgumentException.class,()->SnapshotFormat.write(bytes,new LogPosition(9,3),image()));assertEquals(0,bytes.size());
    }
    static void seal(byte[] bytes) {var crc=new CRC32C();crc.update(bytes,0,bytes.length-4);ByteBuffer.wrap(bytes).putInt(bytes.length-4,(int)crc.getValue());}
}
