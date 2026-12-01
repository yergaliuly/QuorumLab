package io.github.yergaliuly.quorumlab.bench;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BenchConfigTest {
    @Test void resumedMatrixIsAnExplicitOrderedSuffixWithNoMissingCells() {
        var full=BenchConfig.matrix(2000,5000,42);
        var rest=BenchConfig.select("full-from-30",2000,5000,42);
        assertEquals(full.subList(30,72),rest);
        assertEquals("c8-v65536-r0-none",rest.getFirst().name());
        assertEquals(full,BenchConfig.select("full-from-0",2000,5000,42));
        assertEquals(1,BenchConfig.select("full-from-71",2000,5000,42).size());
        for(String invalid:List.of("full-from--1","full-from-72","full-from-no","invalid"))
            assertThrows(IllegalArgumentException.class,()->BenchConfig.select(invalid,2000,5000,42));
    }
    @Test void fullMatrixHasExactlyEveryRequiredCombination() {
        var cells=BenchConfig.matrix(2000,5000,42);assertEquals(72,cells.size());assertEquals(72,new HashSet<>(cells).size());
        assertEquals(Set.of(1,8,32,64),cells.stream().map(BenchConfig::concurrency).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(128,1024,65536),cells.stream().map(BenchConfig::valueBytes).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(0,50,95),cells.stream().map(BenchConfig::readPercent).collect(java.util.stream.Collectors.toSet()));
    }
    @Test void rejectsUnboundedOrInvalidWorkload() {
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(0,128,50,false,2000,5000,1));
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(65,128,50,false,2000,5000,1));
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(1,65537,50,false,2000,5000,1));
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(1,128,101,false,2000,5000,1));
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(1,128,50,false,-1,5000,1));
        assertThrows(IllegalArgumentException.class,()->new BenchConfig(1,128,50,false,2000,0,1));
    }
}
