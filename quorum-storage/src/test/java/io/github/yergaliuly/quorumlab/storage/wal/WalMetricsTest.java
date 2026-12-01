package io.github.yergaliuly.quorumlab.storage.wal;

import io.github.yergaliuly.quorumlab.core.LogPosition;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WalMetricsTest {
    @Test void histogramKeepsAllObservationsAndExplicitPowerOfTwoBounds() {
        var histogram=new LatencyHistogram();
        for(long value:new long[]{0,1,2,3,4,100})histogram.record(value,true);
        histogram.record(8,false);var snapshot=histogram.snapshot();
        assertEquals(7,snapshot.count());assertEquals(1,snapshot.failures());assertEquals(118,snapshot.totalNanos());assertEquals(100,snapshot.maxNanos());
        assertEquals(2,snapshot.buckets().get(0));assertEquals(1,snapshot.buckets().get(1));assertEquals(2,snapshot.buckets().get(2));
        assertEquals(1,snapshot.buckets().get(3));assertEquals(1,snapshot.buckets().get(7));
        assertEquals(7,snapshot.buckets().stream().mapToLong(Long::longValue).sum());
        histogram.record(16,true);assertEquals(7,snapshot.count());assertThrows(IllegalArgumentException.class,()->histogram.record(-1,true));
    }
    @Test @EnabledOnOs(OS.LINUX)
    void recordsRealWritesAndEveryFileAndDirectoryForce(@TempDir Path directory) throws Exception {
        var metrics=new WalMetrics();var record=new WalRecord.SetHardState(1,Optional.empty());
        try(var wal=FileWal.create(directory,LogPosition.empty(),metrics)) {
            var before=metrics.snapshot();wal.persist(List.of(record));var after=metrics.snapshot();
            assertEquals(2,after.fileForce().count()-before.fileForce().count());
            assertEquals(1,after.directoryForce().count()-before.directoryForce().count());
            assertEquals(new WalCodec().encode(record).length+WalMetadata.CHECKPOINT_BYTES,after.writtenBytes()-before.writtenBytes());
            assertEquals(0,after.fileForce().failures());assertEquals(0,after.directoryForce().failures());
        }
        try(var wal=FileWal.open(directory,LogPosition.empty(),metrics)) {assertEquals(1,wal.state().hardState().currentTerm());}
        assertTrue(metrics.snapshot().readBytes()>0);
        var handle=new NioWalIo(directory,metrics).open(FileWal.SEGMENT,false);handle.close();
        assertThrows(java.io.IOException.class,handle::force);assertEquals(1,metrics.snapshot().fileForce().failures());
    }
}
