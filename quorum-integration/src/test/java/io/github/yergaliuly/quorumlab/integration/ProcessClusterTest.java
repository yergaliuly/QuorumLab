package io.github.yergaliuly.quorumlab.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.checker.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
@Timeout(100)
class ProcessClusterTest {
    @TempDir Path directory;
    final Process[] processes=new Process[3];
    final String[] endpoints=new String[3];
    final List<HistoryOperation> history=new ArrayList<>();
    long clock;
    final ObjectMapper json=new ObjectMapper();
    HttpClient http;
    HttpClientTransport transport;
    @Test void threeJvmsKeepCommittedDataAcrossLeaderKillMajorityLossAndCompleteRestart() throws Exception {
        configure();
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();var adapter=new HttpClientTransport(Duration.ofSeconds(3))) {
            http=client;transport=adapter;
            try {
                for(int i=0;i<3;i++)start(i);
                int leader=leader();var id=UUID.randomUUID();var first=commit(KvCommand.put(id,1,"k",Bytes.copyOf(new byte[]{7})));
                assertEquals(KvResult.Code.OK,first.code());assertValue(commit(KvCommand.get("k")),7);
                byte[] largeBytes=new byte[65536];Arrays.fill(largeBytes,(byte)127);var large=Bytes.copyOf(largeBytes);
                assertEquals(KvResult.Code.OK,commit(KvCommand.put(UUID.randomUUID(),1,"large",large)).code());
                kill(leader);int replacement=leader();assertNotEquals(leader,replacement);
                assertValue(commit(KvCommand.get("k")),7);assertEquals(first,commit(KvCommand.put(id,1,"k",Bytes.copyOf(new byte[]{7}))));
                assertEquals(KvResult.Code.OK,commit(KvCommand.cas(id,2,"k",first.revision(),Bytes.copyOf(new byte[]{8}))).code());
                assertEquals(KvResult.Code.OK,commit(KvCommand.delete(id,3,"k")).code());
                assertEquals(KvResult.Code.KEY_NOT_FOUND,commit(KvCommand.get("k")).code());
                var lastCommand=KvCommand.put(id,4,"k",Bytes.copyOf(new byte[]{9}));var last=commit(lastCommand);
                int other=0;while(other==leader || other==replacement)other++;kill(other);
                var uncertain=KvCommand.put(UUID.randomUUID(),1,"uncertain",Bytes.empty());long invoked=++clock;
                var response=transport.send(endpoints[replacement],Bytes.copyOf(CommandCodec.encode(uncertain)));
                assertInstanceOf(ClientReply.Retry.class,response,"One voter cannot acknowledge a write");
                if(((ClientReply.Retry)response).reason()==ClientReply.Reason.OUTCOME_UNKNOWN)history.add(HistoryOperation.pending(history.size(),invoked,uncertain));
                start(leader);start(other);assertValue(commit(KvCommand.get("k")),9);
                assertTrue(json.readTree(status(leader)).get("incarnation").asLong()>=2);
                for(int i=0;i<3;i++)kill(i);
                for(int i=0;i<3;i++)start(i);
                assertValue(commit(KvCommand.get("k")),9);assertEquals(last,commit(lastCommand));
                assertEquals(large,commit(KvCommand.get("large")).value().orElseThrow());
                assertEquals(KvResult.Code.CAS_MISMATCH,commit(KvCommand.cas(id,5,"k",first.revision(),Bytes.empty())).code());
                var checked=new LinearizabilityChecker(100_000,2_000_000).check(history);
                assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,checked.verdict(),checked.toString());
            } finally { for(int i=0;i<3;i++)kill(i); }
        }
    }
    KvResult commit(KvCommand command) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        while(System.nanoTime()<end) {
            int target=leader();long invoked=++clock;var reply=transport.send(endpoints[target],Bytes.copyOf(CommandCodec.encode(command)));
            if(reply instanceof ClientReply.Completed done) { history.add(HistoryOperation.completed(history.size(),invoked,++clock,command,done.result()));return done.result(); }
            if(((ClientReply.Retry)reply).reason()==ClientReply.Reason.OUTCOME_UNKNOWN)history.add(HistoryOperation.pending(history.size(),invoked,command));
            Thread.sleep(30);
        }
        throw new AssertionError("No committed response for "+command.operation());
    }
    @Test void separateJvmsTransferCompactedSnapshotThenRecoverCachedCasAndTombstone()throws Exception {
        configure();
        for(int i=0;i<3;i++) {
            var path=directory.resolve("n"+i+".properties");var p=new Properties();try(var reader=Files.newBufferedReader(path)){p.load(reader);}p.setProperty("snapshotEntries","6");
            try(var writer=Files.newBufferedWriter(path)){p.store(writer,"Snapshot integration");}
        }
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();var adapter=new HttpClientTransport(Duration.ofSeconds(3))) {
            http=client;transport=adapter;
            try {
                for(int i=0;i<3;i++)start(i);int current=leader(),lagging=(current+1)%3;kill(lagging);
                var id=UUID.randomUUID();var put=commit(KvCommand.put(id,1,"key",Bytes.copyOf(new byte[]{7})));
                var cas=KvCommand.cas(id,2,"key",put.revision(),Bytes.copyOf(new byte[]{8}));var cached=commit(cas);
                var deleted=commit(KvCommand.delete(UUID.randomUUID(),1,"key"));
                var large=Bytes.copyOf(new byte[65536]);for(int i=0;i<2;i++)commit(KvCommand.put(UUID.randomUUID(),1,"large"+i,large));
                var churn=UUID.randomUUID();for(int i=1;i<=6;i++)commit(KvCommand.put(churn,i,"counter",Bytes.copyOf(new byte[]{(byte)i})));
                awaitField(current,"snapshotIndex",6);long committed=json.readTree(status(current)).get("commitIndex").asLong();
                start(lagging);awaitField(lagging,"snapshotInstalledCount",1);awaitField(lagging,"lastApplied",committed);
                assertTrue(json.readTree(status(lagging)).get("snapshotReceivedBytes").asLong()>65536);
                for(int i=0;i<3;i++)kill(i);for(int i=0;i<3;i++)start(i);
                assertEquals(cached,commit(cas));var missing=commit(KvCommand.get("key"));
                assertEquals(KvResult.Code.KEY_NOT_FOUND,missing.code());assertEquals(deleted.revision(),missing.revision());
                assertEquals(large,commit(KvCommand.get("large1")).value().orElseThrow());
                var checked=new LinearizabilityChecker(100_000,2_000_000).check(history);
                assertEquals(LinearizabilityChecker.Verdict.LINEARIZABLE,checked.verdict(),checked.toString());
            } finally {for(int i=0;i<3;i++)kill(i);}
        }
    }
    void awaitField(int node,String field,long minimum)throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        while(System.nanoTime()<end){try{if(json.readTree(status(node)).path(field).asLong()>=minimum)return;}catch(IOException ignored){}Thread.sleep(30);}
        fail("Field "+field+" did not reach "+minimum+": "+status(node));
    }
    int leader() throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
        while(System.nanoTime()<end) {
            for(int i=0;i<3;i++)if(processes[i]!=null && processes[i].isAlive()) {
                try { if("LEADER".equals(json.readTree(status(i)).path("role").asText()))return i; } catch(IOException ignored) {}
            }
            Thread.sleep(40);
        }
        var logs=new StringBuilder();for(int i=0;i<3;i++){var path=directory.resolve("n"+i+".log");if(Files.exists(path))logs.append(Files.readString(path));}
        throw new AssertionError("No leader. Logs: "+logs);
    }
    String status(int i) throws IOException,InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(endpoints[i]+"/v1/status")).timeout(Duration.ofMillis(600)).GET().build(),HttpResponse.BodyHandlers.ofString()).body();
    }
    void start(int i) throws IOException {
        var executable=Path.of(System.getProperty("quorumlab.nodeHome"),"bin","quorum-node");
        processes[i]=new ProcessBuilder(executable.toString(),directory.resolve("n"+i+".properties").toString()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(directory.resolve("n"+i+".log").toFile())).start();
    }
    void kill(int i) throws InterruptedException {
        if(processes[i]!=null){processes[i].destroyForcibly();assertTrue(processes[i].waitFor(5,TimeUnit.SECONDS));processes[i]=null;}
    }
    void configure() throws IOException {
        var p=new Properties();p.setProperty("clusterId","process-test");p.setProperty("voters","n0,n1,n2");p.setProperty("requestTimeoutMillis","1200");
        p.setProperty("minElectionMillis","800");p.setProperty("maxElectionMillis","1600");
        var reserved=new ArrayList<ServerSocket>();
        try {
            for(int i=0;i<3;i++) {
                var peer=new ServerSocket(0);var api=new ServerSocket(0);reserved.add(peer);reserved.add(api);
                p.setProperty("peer.n"+i,"127.0.0.1:"+peer.getLocalPort());endpoints[i]="http://127.0.0.1:"+api.getLocalPort();p.setProperty("http.n"+i,endpoints[i]);
            }
            for(int i=0;i<3;i++){p.setProperty("nodeId","n"+i);p.setProperty("dataDir",directory.resolve("data-n"+i).toString());try(var writer=Files.newBufferedWriter(directory.resolve("n"+i+".properties"))){p.store(writer,"Isolated process test");}}
        } finally {for(var socket:reserved)socket.close();}
    }
    static void assertValue(KvResult result,int value) {assertEquals(KvResult.Code.OK,result.code());assertEquals(Bytes.copyOf(new byte[]{(byte)value}),result.value().orElseThrow());}
}
