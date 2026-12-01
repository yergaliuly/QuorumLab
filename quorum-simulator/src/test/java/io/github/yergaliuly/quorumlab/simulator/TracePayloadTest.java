package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.Bytes;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TracePayloadTest {
    @Test void sameLengthCommandsAndChunksRemainDistinguishable() {
        assertNotEquals(CanonicalTrace.json(new LogEntry(1,1,LogEntry.Type.COMMAND,new byte[]{1,2})),CanonicalTrace.json(new LogEntry(1,1,LogEntry.Type.COMMAND,new byte[]{1,3})));
        var metadata=new SnapshotMetadata(new LogPosition(1,1),2,"0".repeat(64));
        var a=CanonicalTrace.json(SnapshotChunk.of(metadata,0,new byte[]{1,2}));
        var b=CanonicalTrace.json(SnapshotChunk.of(metadata,0,new byte[]{1,3}));
        assertNotEquals(a,b);assertTrue(a.contains("AQI="));
        assertTrue(CanonicalTrace.json(Bytes.copyOf(new byte[]{1,2})).contains("AQI="));
    }
    @Test void mapAndSetIterationOrderCannotChangeCanonicalRepresentation() {
        var a=new LinkedHashMap<String,Object>();a.put("b",Set.of(2,1));a.put("a",OptionalLong.of(3));
        var b=new LinkedHashMap<String,Object>();b.put("a",OptionalLong.of(3));b.put("b",new LinkedHashSet<>(List.of(1,2)));
        assertEquals(CanonicalTrace.json(a),CanonicalTrace.json(b));
        assertThrows(IllegalArgumentException.class,()->CanonicalTrace.json(new Object()));
    }
    @Test void recordedPayloadIsFrozenAndRecorderBudgetFailsExplicitly() {
        var recorder=new TraceRecorder(2);byte[] bytes={1,2};recorder.add(0,-1,"x","a",bytes);bytes[0]=7;
        assertTrue(recorder.entries().getFirst().payload().contains("AQI="));
        recorder.add(0,0,"y","a",Map.of());
        assertThrows(IllegalStateException.class,()->recorder.add(1,1,"z","a",Map.of()));
        assertThrows(UnsupportedOperationException.class,()->recorder.entries().clear());
    }
}
