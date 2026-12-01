package io.github.yergaliuly.quorumlab.bench;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BenchReportTest {
    @Test void countsActualWindowSuccessesAndExposesUnknownsAndDrainSeparately() {
        var rows=List.of(sample(1,"MEASURE","PUT",100,300,2,"OK"),sample(2,"MEASURE","GET",200,400,1,"OK"),
                sample(3,"MEASURE","PUT",300,1100,4,"UNKNOWN"),sample(4,"MEASURE","PUT",400,1200,1,"OK"),
                sample(5,"WARMUP","PUT",0,50,1,"OK"));
        var report=BenchReport.summarize(rows,100,1100);
        assertEquals(1,report.writes());assertEquals(1,report.reads());assertEquals(1,report.unknown());assertEquals(1,report.drainedSuccesses());
        assertEquals(4,report.retries());assertEquals(1_000_000.0,report.writesPerSecond());assertEquals(1_000_000.0,report.readsPerSecond());
        assertEquals(800,report.p95Nanos(),"Drain latency is retained rather than censoring slow operations");
        assertThrows(IllegalArgumentException.class,()->BenchReport.summarize(rows,100,100));
    }
    @Test void quantilesUseNearestRankAndEmptyIsUnavailable() {
        var values=new ArrayList<Long>();for(long i=100;i>=1;i--)values.add(i);
        assertEquals(50,BenchReport.quantile(values,0.5));assertEquals(95,BenchReport.quantile(values,0.95));assertEquals(99,BenchReport.quantile(values,0.99));
        assertEquals(-1,BenchReport.quantile(List.of(),0.95));
    }
    private static OperationSample sample(long id,String phase,String operation,long start,long end,int attempts,String outcome) {
        return new OperationSample(id,0,phase,operation,start,end,attempts,outcome,outcome.equals("OK")?"OK":"",0,"http://127.0.0.1:1");
    }
}
