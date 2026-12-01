package io.github.yergaliuly.quorumlab.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.*;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.*;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit dockerTest gate: Docker absence is a failure, never a silent skip. */
@Tag("docker")
@Timeout(180)
class DockerClusterTest {
    final List<GenericContainer<?>> nodes=new ArrayList<>();
    final boolean[] active=new boolean[3];
    final ObjectMapper json=new ObjectMapper();
    @Test void isolatedContainersSurviveKillAndWholeClusterRestart() throws Exception {
        try(var network=Network.newNetwork();
            var http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
            var transport=new HttpClientTransport(Duration.ofSeconds(5))) {
            try {
                for(int i=0;i<3;i++) {
                    var node=new GenericContainer<>(System.getProperty("quorumlab.dockerImage"))
                            .withNetwork(network).withNetworkAliases("n"+i).withExposedPorts(8101)
                            .withCreateContainerCmdModifier(cmd->cmd.getHostConfig().withPortBindings(new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1",0),ExposedPort.tcp(8101))).withCapDrop(Capability.ALL))
                            .withCopyToContainer(Transferable.of(config(i)),"/opt/quorumlab/node.properties")
                            .waitingFor(Wait.forHttp("/v1/status").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(35)));
                    nodes.add(node);node.start();active[i]=true;
                }
                int leader=leader(http);var id=UUID.randomUUID();var command=KvCommand.put(id,1,"docker/key",Bytes.copyOf(new byte[]{42}));
                var first=commit(http,transport,command);assertEquals(KvResult.Code.OK,first.code());
                kill(leader);int replacement=leader(http);assertNotEquals(leader,replacement);
                ProcessClusterTest.assertValue(commit(http,transport,KvCommand.get("docker/key")),42);
                int other=0;while(other==leader || other==replacement)other++;kill(other);
                var noQuorum=transport.send(endpoint(replacement),Bytes.copyOf(CommandCodec.encode(KvCommand.put(UUID.randomUUID(),1,"unknown",Bytes.empty()))));
                assertInstanceOf(ClientReply.Retry.class,noQuorum);
                restart(leader);restart(other);
                assertEquals(first,commit(http,transport,command));
                for(int i=0;i<3;i++)kill(i);
                for(int i=0;i<3;i++)restart(i);
                ProcessClusterTest.assertValue(commit(http,transport,KvCommand.get("docker/key")),42);
                assertEquals(first,commit(http,transport,command));
                int diskLeader=leader(http);
                assertEquals(0,nodes.get(diskLeader).execInContainer("chmod","a-w","/var/lib/quorumlab/node/wal").getExitCode());
                var diskFailure=transport.send(endpoint(diskLeader),Bytes.copyOf(CommandCodec.encode(KvCommand.put(UUID.randomUUID(),1,"disk-failure",Bytes.empty()))));
                assertInstanceOf(ClientReply.Retry.class,diskFailure,"Failed persistence cannot release success");
                var failedStatus=http.send(HttpRequest.newBuilder(URI.create(endpoint(diskLeader)+"/v1/status")).timeout(Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.ofString());
                var diagnostic=json.readTree(failedStatus.body());
                assertEquals("FAILED",diagnostic.path("role").asText());assertTrue(diagnostic.path("walFailures").asLong()>0);
                assertTrue(diagnostic.path("failure").asText().contains("Persistence outcome unknown"));
                ProcessClusterTest.assertValue(commit(http,transport,KvCommand.get("docker/key")),42);
                for(var node:nodes)assertTrue(node.getDockerClient().inspectContainerCmd(node.getContainerId()).exec().getConfig().getUser().equals("10001:10001"));
            } catch(Throwable failure) {
                for(var node:nodes)try{System.err.println(node.getLogs());}catch(RuntimeException ignored){}
                throw failure;
            } finally { for(var node:nodes)node.close(); }
        }
    }
    private int leader(HttpClient http) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(System.nanoTime()<end) {
            for(int i=0;i<3;i++)if(active[i])try {
                var response=http.send(HttpRequest.newBuilder(URI.create(endpoint(i)+"/v1/status")).timeout(Duration.ofMillis(700)).GET().build(),HttpResponse.BodyHandlers.ofString());
                if(json.readTree(response.body()).path("role").asText().equals("LEADER"))return i;
            }catch(java.io.IOException ignored){}
            Thread.sleep(40);
        }
        throw new AssertionError("No Docker leader");
    }
    private KvResult commit(HttpClient http,HttpClientTransport transport,KvCommand command) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(18);
        while(System.nanoTime()<end) {
            var reply=transport.send(endpoint(leader(http)),Bytes.copyOf(CommandCodec.encode(command)));
            if(reply instanceof ClientReply.Completed done)return done.result();Thread.sleep(30);
        }
        throw new AssertionError("No Docker commitment");
    }
    private String endpoint(int i) {
        var node=nodes.get(i);var bindings=node.getDockerClient().inspectContainerCmd(node.getContainerId()).exec().getNetworkSettings().getPorts().getBindings();
        return "http://127.0.0.1:"+bindings.get(ExposedPort.tcp(8101))[0].getHostPortSpec();
    }
    private void kill(int i) { var node=nodes.get(i);node.getDockerClient().killContainerCmd(node.getContainerId()).exec();active[i]=false; }
    private void restart(int i) { var node=nodes.get(i);node.getDockerClient().startContainerCmd(node.getContainerId()).exec();active[i]=true; }
    private static String config(int i) {
        return "clusterId=docker-test\nnodeId=n"+i+"\nvoters=n0,n1,n2\ndataDir=/var/lib/quorumlab/node\nbindHost=0.0.0.0\nisolatedNetwork=true\nrequestTimeoutMillis=1500\nminElectionMillis=800\nmaxElectionMillis=1600\n"
                +"peer.n0=n0:7101\npeer.n1=n1:7101\npeer.n2=n2:7101\nhttp.n0=http://n0:8101\nhttp.n1=http://n1:8101\nhttp.n2=http://n2:8101\n";
    }
}
