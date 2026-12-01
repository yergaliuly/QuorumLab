package io.github.yergaliuly.quorumlab.node;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProcessMetricsTest {
    @Test void rssUsesResidentKilobytesAndUnavailableRemainsExplicit() {
        assertEquals(123*1024,ProcessMetrics.parseRss("VmSize:\t999999 kB\nVmRSS:\t123 kB\nVmSwap:\t0 kB\n"));
        assertEquals(-1,ProcessMetrics.parseRss("Name:\tjava\n"));
        assertEquals(-1,ProcessMetrics.parseRss("VmRSS:\tbad kB\n"));
        var actual=ProcessMetrics.sample();assertTrue(actual.heapUsedBytes()>0);assertTrue(actual.heapMaxBytes()>=actual.heapUsedBytes());assertTrue(actual.cpuNanos()>=-1);
    }
}
