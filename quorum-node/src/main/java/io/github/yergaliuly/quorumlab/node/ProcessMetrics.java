package io.github.yergaliuly.quorumlab.node;

import java.io.IOException;
import java.nio.file.*;

/** OS observations live in the adapter; RaftCore never reads a clock or /proc. -1 means unavailable. */
final class ProcessMetrics {
    record Sample(long cpuNanos,long rssBytes,long heapUsedBytes,long heapMaxBytes) {}
    static Sample sample() {
        long rss=-1;
        try{rss=parseRss(Files.readString(Path.of("/proc/self/status")));}catch(IOException ignored){}
        var runtime=Runtime.getRuntime();
        return new Sample(ProcessHandle.current().info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(-1L),rss,runtime.totalMemory()-runtime.freeMemory(),runtime.maxMemory());
    }
    static long parseRss(String status) {
        for(String line:status.split("\n"))if(line.startsWith("VmRSS:")) {
            String[] fields=line.trim().split("\\s+");
            try {if(fields.length==3 && fields[2].equals("kB")){long kb=Long.parseLong(fields[1]);if(kb>=0)return Math.multiplyExact(kb,1024);}}catch(NumberFormatException|ArithmeticException ignored){}
        }
        return -1;
    }
}
