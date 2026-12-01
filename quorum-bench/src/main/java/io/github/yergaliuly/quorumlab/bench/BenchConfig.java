package io.github.yergaliuly.quorumlab.bench;

import java.util.*;

public record BenchConfig(int concurrency,int valueBytes,int readPercent,boolean leaderFailure,long warmupMillis,long durationMillis,long seed) {
    public BenchConfig {
        if(concurrency<1 || concurrency>64 || valueBytes<1 || valueBytes>65536 || readPercent<0 || readPercent>100
                || warmupMillis<0 || warmupMillis>60_000 || durationMillis<100 || durationMillis>60_000)throw new IllegalArgumentException("Invalid bounded workload");
    }
    public static List<BenchConfig> matrix(long warmup,long duration,long seed) {
        var cells=new ArrayList<BenchConfig>();
        for(int clients:new int[]{1,8,32,64})for(int value:new int[]{128,1024,65536})for(int reads:new int[]{0,50,95})for(boolean fault:new boolean[]{false,true})
            cells.add(new BenchConfig(clients,value,reads,fault,warmup,duration,seed));return List.copyOf(cells);
    }
    /** A suffix is a new campaign with its own output; it never changes an earlier incomplete run. */
    public static List<BenchConfig> select(String matrix,long warmup,long duration,long seed) {
        if(matrix.startsWith("full-from-")) {
            int offset=Integer.parseInt(matrix.substring("full-from-".length()));
            if(offset<0 || offset>=72)throw new IllegalArgumentException("Matrix offset must be0..71");
            return matrix(warmup,duration,seed).subList(offset,72);
        }
        return switch(matrix) {
            case "full" -> matrix(warmup,duration,seed);
            case "smoke" -> List.of(new BenchConfig(8,128,50,false,warmup,duration,seed));
            case "target" -> List.of(new BenchConfig(32,1024,0,false,warmup,duration,seed));
            case "fault-smoke" -> List.of(new BenchConfig(8,128,50,true,warmup,duration,seed));
            default -> throw new IllegalArgumentException("matrix must be full, full-from-N, smoke, fault-smoke or target");
        };
    }
    public String name(){return "c"+concurrency+"-v"+valueBytes+"-r"+readPercent+"-"+(leaderFailure?"leader-failure":"none");}
}
