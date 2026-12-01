package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.client.ClientReply;
import io.github.yergaliuly.quorumlab.kv.*;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

@EnabledOnOs(OS.LINUX)
class NodeRuntimeTest {
    @TempDir Path directory;
    @Test void realWalAndNetworkCommitDedupFailoverNoQuorumAndRestart() throws Exception {
        var configs=configs();var nodes=new NodeRuntime[3];
        try {
            for(int i=0;i<3;i++) { nodes[i]=new NodeRuntime(configs.get(i));nodes[i].start(); }
            int leader=leader(nodes); var id=UUID.randomUUID(); var put=KvCommand.put(id,1,"key",Bytes.copyOf(new byte[]{7}));
            var first=success(nodes[leader],put); assertEquals(KvResult.Code.OK,first.code());
            assertEquals(first,success(nodes[leader],put));
            nodes[leader].close();nodes[leader]=null; int replacement=leader(nodes);
            assertEquals(Bytes.copyOf(new byte[]{7}),success(nodes[replacement],KvCommand.get("key")).value().orElseThrow());
            int other=0;while(other==leader || other==replacement)other++;
            nodes[other].close();nodes[other]=null;
            var unknown=nodes[replacement].submit(KvCommand.put(UUID.randomUUID(),1,"key",Bytes.copyOf(new byte[]{8}))).get(8,TimeUnit.SECONDS);
            assertInstanceOf(ClientReply.Retry.class,unknown,"A single node cannot acknowledge a write");
            for(int i=0;i<3;i++)if(nodes[i]!=null){nodes[i].close();nodes[i]=null;}
            for(int i=0;i<3;i++){nodes[i]=new NodeRuntime(configs.get(i));nodes[i].start();}
            int restarted=leader(nodes);
            assertEquals(first,success(nodes[restarted],put),"Session result survives full restart");
            var value=success(nodes[restarted],KvCommand.get("key")).value().orElseThrow();
            assertTrue(value.equals(Bytes.copyOf(new byte[]{7})) || value.equals(Bytes.copyOf(new byte[]{8})),"Unknown write may commit later");
        } finally { for(var node:nodes)if(node!=null)node.close(); }
    }
    static KvResult success(NodeRuntime node,KvCommand command) throws Exception {
        long end=System.nanoTime()+Duration.ofSeconds(12).toNanos();
        while(System.nanoTime()<end) {
            var response=node.submit(command).get(8,TimeUnit.SECONDS);
            if(response instanceof ClientReply.Completed done)return done.result(); Thread.sleep(20);
        }
        fail("No committed result: "+node.status());return null;
    }
    static int leader(NodeRuntime[] nodes) throws Exception {
        long end=System.nanoTime()+Duration.ofSeconds(15).toNanos();
        while(System.nanoTime()<end) {
            for(int i=0;i<nodes.length;i++)if(nodes[i]!=null && "LEADER".equals(nodes[i].status().get("role")))return i;
            Thread.sleep(20);
        }
        fail("No leader");return -1;
    }
    List<NodeConfig> configs() throws Exception {
        var p=NodeConfigTest.properties(directory.resolve("node")); var ports=new HashSet<Integer>();
        for(int i=1;i<=3;i++)for(var kind:List.of("peer","http")) {
            int port;do{try(var socket=new ServerSocket(0)){port=socket.getLocalPort();}}while(!ports.add(port));
            p.setProperty(kind+".n"+i,(kind.equals("http")?"http://":"")+"127.0.0.1:"+port);
        }
        p.setProperty("requestTimeoutMillis","1000");p.setProperty("minElectionMillis","700");p.setProperty("maxElectionMillis","1400");
        var configs=new ArrayList<NodeConfig>();
        for(int i=1;i<=3;i++){p.setProperty("nodeId","n"+i);p.setProperty("dataDir",directory.resolve("node"+i).toString());configs.add(NodeConfig.from(p));}
        return configs;
    }
}
