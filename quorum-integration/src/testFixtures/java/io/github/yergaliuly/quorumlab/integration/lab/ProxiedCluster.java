package io.github.yergaliuly.quorumlab.integration.lab;

import com.fasterxml.jackson.databind.*;
import com.github.dockerjava.api.model.*;
import io.github.yergaliuly.quorumlab.checker.ExternalHistoryCodec;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.testcontainers.containers.*;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/** Test-only owner of an isolated three-voter lab. Peer sockets are never published to the host. */
public final class ProxiedCluster implements AutoCloseable {
    public static final String PROXY_IMAGE="ghcr.io/shopify/toxiproxy:2.13.0@sha256:5d3dae09bc185dcc5ff6cf43abf6062a4a720aff0c4306a471e773acdcd107aa";
    public static final int MAX_SESSIONS=1000;
    private static final ObjectMapper JSON=new ObjectMapper();
    private final Network network=Network.newNetwork();
    private final List<GenericContainer<?>> nodes=new ArrayList<>();
    private final boolean[] active=new boolean[3];
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
    private final HttpClientTransport transport=new HttpClientTransport(Duration.ofSeconds(4));
    private final Path reports;
    private GenericContainer<?> proxy;
    private String control;
    private boolean closed;
    @FunctionalInterface public interface Condition { boolean ready() throws Exception; }

    private ProxiedCluster(String name) throws IOException {
        if(!name.matches("[a-z0-9-]{1,60}"))throw new IllegalArgumentException("Invalid run name");
        Path root=Path.of(System.getProperty("quorumlab.networkReports","build/reports/network")).toAbsolutePath();
        Files.createDirectories(root);reports=Files.createTempDirectory(root,name+"-");
    }
    public static ProxiedCluster start(String name,boolean smallDataFilesystem) throws Exception {
        return start(name,smallDataFilesystem,10);
    }
    public static ProxiedCluster start(String name,boolean smallDataFilesystem,int snapshotEntries) throws Exception {
        if(snapshotEntries<1 || snapshotEntries>1_000_000)throw new IllegalArgumentException("Invalid snapshot threshold");
        var cluster=new ProxiedCluster(name);
        try { cluster.startNodes(smallDataFilesystem,snapshotEntries);return cluster; }
        catch(Exception|Error failure) {try{cluster.close();}catch(Exception cleanup){failure.addSuppressed(cleanup);}throw failure;}
    }
    private void startNodes(boolean small,int snapshotEntries) throws Exception {
        proxy=new GenericContainer<>(PROXY_IMAGE).withNetwork(network).withNetworkAliases("toxiproxy").withExposedPorts(8474,9100)
                .withCreateContainerCmdModifier(cmd->cmd.getHostConfig().withPortBindings(binding(8474),binding(9100)).withCapDrop(Capability.ALL))
                .waitingFor(Wait.forHttp("/version").forPort(8474).forStatusCode(200).withStartupTimeout(Duration.ofSeconds(30)));
        proxy.start();control=endpoint(proxy,8474);
        for(int from=0;from<3;from++)for(int to=0;to<3;to++)if(from!=to)
            api("POST","/proxies",Map.of("name",link(from,to),"listen","0.0.0.0:"+port(from,to),"upstream","n"+to+":7101","enabled",true));
        String clusterId="fault-"+UUID.randomUUID();
        for(int i=0;i<3;i++) {
            String configuration=config(i,clusterId,snapshotEntries);Files.writeString(reports.resolve("n"+i+".properties"),configuration);
            var node=new GenericContainer<>(System.getProperty("quorumlab.dockerImage","quorumlab:local"))
                    .withNetwork(network).withNetworkAliases("n"+i).withExposedPorts(8101)
                    .withCreateContainerCmdModifier(cmd->cmd.getHostConfig().withPortBindings(binding(8101)).withCapDrop(Capability.ALL))
                    .withCopyToContainer(Transferable.of(configuration),"/opt/quorumlab/node.properties")
                    .waitingFor(Wait.forHttp("/v1/status").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(40)));
            if(small)node.withTmpFs(Map.of("/var/lib/quorumlab/node","rw,size=2m,uid=10001,gid=10001,mode=700"));
            nodes.add(node);node.start();active[i]=true;
        }
        event("started",Map.of("smallTmpfs",small,"proxyImage",PROXY_IMAGE));leader();
    }
    public List<Map<String,Object>> containers() {
        var result=new ArrayList<Map<String,Object>>();
        for(int i=0;i<nodes.size();i++) {
            var node=nodes.get(i);var info=node.getDockerClient().inspectContainerCmd(node.getContainerId()).exec();
            result.add(Map.of("node",i,"containerId",node.getContainerId(),"imageId",info.getImageId(),"user",info.getConfig().getUser(),"http",endpoint(i)));
        }
        return List.copyOf(result);
    }
    public Path reports() {return reports;}
    public String endpoint(int node){return endpoint(nodes.get(index(node)),8101);}
    public JsonNode status(int node) throws Exception {
        var response=http.send(HttpRequest.newBuilder(URI.create(endpoint(node)+"/v1/status")).timeout(Duration.ofMillis(900)).GET().build(),HttpResponse.BodyHandlers.ofByteArray());
        if(response.statusCode()!=200)throw new IOException("Status HTTP "+response.statusCode());return JSON.readTree(response.body());
    }
    public int leader(int... excluded) throws Exception {return leaderUntil(System.nanoTime()+TimeUnit.SECONDS.toNanos(25),excluded);}
    private int leaderUntil(long end,int... excluded) throws Exception {
        while(System.nanoTime()<end) {
            for(int i=0;i<3;i++)if(active[i] && !contains(excluded,i))try {
                if(status(i).path("role").asText().equals("LEADER"))return i;
            }catch(IOException ignored){}
            Thread.sleep(40);
        }
        throw new AssertionError("No available leader; artifacts "+reports);
    }
    public ClientReply send(int node,KvCommand command) throws IOException {return sendEndpoint(endpoint(node),command);}
    public ClientReply sendEndpoint(String endpoint,KvCommand command) throws IOException {return transport.send(endpoint,Bytes.copyOf(CommandCodec.encode(command)));}
    public String blockClientResponses(int node) throws Exception {
        index(node);
        api("POST","/proxies",Map.of("name","client-reply","listen","0.0.0.0:9100","upstream","n"+node+":8101","enabled",true));
        api("POST","/proxies/client-reply/toxics",Map.of("name","drop-response","type","timeout","stream","downstream","toxicity",1.0,"attributes",Map.of("timeout",0)));
        event("client-response-loss",Map.of("node",node));return endpoint(proxy,9100);
    }
    public KvResult commit(KvCommand command,int... excluded) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(System.nanoTime()<end) {
            int leader=leaderUntil(end,excluded);
            try {if(send(leader,command) instanceof ClientReply.Completed done)return done.result();}catch(IOException ignored){}
            Thread.sleep(40); // Retry the exact same UUID/sequence/bytes after an unknown result.
        }
        throw new AssertionError("No commitment; artifacts "+reports);
    }
    public void await(String description,Condition condition) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(System.nanoTime()<end){try{if(condition.ready())return;}catch(IOException ignored){}Thread.sleep(50);}
        throw new AssertionError("Timed out: "+description+"; artifacts "+reports);
    }
    public JsonNode proxy(int from,int to) throws Exception {return api("GET","/proxies/"+link(from,to),null);}
    public void cut(int from,int to) throws Exception {
        if(api("POST","/proxies/"+link(from,to),Map.of("enabled",false)).path("enabled").asBoolean(true))throw new IOException("Proxy remained enabled");
        event("cut",Map.of("from",from,"to",to));
    }
    public void isolate(int node) throws Exception {index(node);for(int other=0;other<3;other++)if(other!=node){cut(node,other);cut(other,node);}}
    public void heal() throws Exception {api("POST","/reset",Map.of());event("heal",Map.of());}
    public void latency(int from,int to,int millis) throws Exception {
        if(millis<1 || millis>10_000)throw new IllegalArgumentException("Invalid latency");
        toxic(from,to,"latency",Map.of("latency",millis,"jitter",0));
    }
    /** Toxiproxy drops stream chunks; this is not a measurement of kernel/IP packet loss. */
    public void packetLoss(int from,int to,double fraction) throws Exception {
        if(!Double.isFinite(fraction) || fraction<=0 || fraction>1)throw new IllegalArgumentException("Invalid loss");
        toxic(from,to,"packet_loss",Map.of("loss_rate",fraction,"correlation",0));
    }
    private void toxic(int from,int to,String type,Map<String,?> attributes) throws Exception {
        var response=api("POST","/proxies/"+link(from,to)+"/toxics",Map.of("name",type,"type",type,"stream","upstream","toxicity",1.0,"attributes",attributes));
        if(!response.path("type").asText().equals(type))throw new IOException("Toxic not installed");
        event(type,Map.of("from",from,"to",to,"attributes",attributes));
    }
    public void kill(int node) throws IOException {
        var container=nodes.get(index(node));container.getDockerClient().killContainerCmd(container.getContainerId()).exec();active[node]=false;event("kill",Map.of("node",node));
    }
    public void restart(int node) throws IOException {
        var container=nodes.get(index(node));container.getDockerClient().startContainerCmd(container.getContainerId()).exec();active[node]=true;event("restart",Map.of("node",node));
    }
    public String fillDataFilesystem(int node) throws Exception {
        var result=nodes.get(index(node)).execInContainer("sh","-c","dd if=/dev/zero of=/var/lib/quorumlab/node/enospc-fixture bs=4096 count=1024 2>&1");
        String diagnostic=result.getStdout()+result.getStderr();Files.writeString(reports.resolve("enospc.log"),diagnostic);
        if(result.getExitCode()==0 || !diagnostic.contains("No space left on device"))throw new IOException("Expected actual ENOSPC: "+diagnostic);
        event("enospc",Map.of("node",node,"exitCode",result.getExitCode()));return diagnostic;
    }
    public void saveHistory(String name,ClientHistory history) throws IOException {Files.write(reports.resolve(safeName(name)+".history.json"),ExternalHistoryCodec.encode(history.snapshot()));}
    public JsonNode checkHistory(String name,ClientHistory history) throws Exception {
        name=safeName(name);saveHistory(name,history);
        Path checker=Path.of(Objects.requireNonNull(System.getProperty("quorumlab.externalChecker"),"External checker required"));
        if(!checker.isAbsolute() || !Files.isExecutable(checker))throw new IOException("External checker missing: "+checker);
        Path report=reports.resolve(name+".report.json");
        var process=new ProcessBuilder(checker.toString(),"--history",reports.resolve(name+".history.json").toString(),"--report",report.toString(),"--html",reports.resolve(name+".html").toString(),"--timeout-ms","5000")
                .redirectOutput(reports.resolve(name+".stdout.json").toFile()).redirectError(reports.resolve(name+".stderr.log").toFile()).start();
        if(!process.waitFor(10,TimeUnit.SECONDS)){process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);throw new AssertionError("Checker process exceeded deadline; "+reports);}
        if(process.exitValue()!=0)throw new AssertionError("Independent history check failed; "+report);
        var result=JSON.readTree(Files.readAllBytes(report));
        if(!result.path("verdict").asText().equals("Ok"))throw new AssertionError("Checker did not return Ok: "+report);
        return result;
    }
    private JsonNode api(String method,String path,Object body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(control+path)).timeout(Duration.ofSeconds(3));
        if(body==null)builder.method(method,HttpRequest.BodyPublishers.noBody());
        else builder.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
        var response=http.send(builder.build(),HttpResponse.BodyHandlers.ofByteArray());
        if(response.statusCode()<200 || response.statusCode()>=300)throw new IOException("Toxiproxy "+method+" "+path+": "+response.statusCode()+" "+new String(response.body(),java.nio.charset.StandardCharsets.UTF_8));
        return response.body().length==0?JSON.nullNode():JSON.readTree(response.body());
    }
    private synchronized void event(String kind,Map<String,?> details) throws IOException {
        Files.writeString(reports.resolve("faults.jsonl"),JSON.writeValueAsString(Map.of("kind",kind,"nanoTime",System.nanoTime(),"details",details))+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    private static String config(int self,String clusterId,int snapshotEntries) {
        var out=new StringBuilder("clusterId="+clusterId+"\nnodeId=n"+self+"\nvoters=n0,n1,n2\ndataDir=/var/lib/quorumlab/node\nbindHost=0.0.0.0\nisolatedNetwork=true\nrequestTimeoutMillis=1500\nminElectionMillis=800\nmaxElectionMillis=1600\nmaxSessions="+MAX_SESSIONS+"\nsnapshotEntries="+snapshotEntries+"\n");
        for(int target=0;target<3;target++)out.append("peer.n").append(target).append('=').append(target==self?"n"+target+":7101":"toxiproxy:"+port(self,target)).append('\n');
        for(int target=0;target<3;target++)out.append("http.n").append(target).append("=http://n").append(target).append(":8101\n");return out.toString();
    }
    private static int index(int node){if(node<0 || node>2)throw new IllegalArgumentException("Invalid node");return node;}
    private static String link(int from,int to){index(from);index(to);if(from==to)throw new IllegalArgumentException("No self link");return "n"+from+"-n"+to;}
    private static int port(int from,int to){return 8666+from*3+to;}
    private static boolean contains(int[] values,int value){for(int candidate:values)if(candidate==value)return true;return false;}
    private static String safeName(String name){if(!name.matches("[a-z0-9-]{1,80}"))throw new IllegalArgumentException("Invalid artifact name");return name;}
    private static PortBinding binding(int port){return new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1",0),ExposedPort.tcp(port));}
    private static String endpoint(GenericContainer<?> node,int port) {
        var bindings=node.getDockerClient().inspectContainerCmd(node.getContainerId()).exec().getNetworkSettings().getPorts().getBindings();
        return "http://127.0.0.1:"+bindings.get(ExposedPort.tcp(port))[0].getHostPortSpec();
    }
    @Override public void close() throws Exception {
        if(closed)return;closed=true;Exception failure=null;
        for(int i=0;i<nodes.size();i++) {var node=nodes.get(i);
            try {Files.writeString(reports.resolve("n"+i+".log"),node.getLogs());if(active[i])Files.write(reports.resolve("n"+i+".status.json"),JSON.writeValueAsBytes(status(i)));}catch(Exception e){Files.writeString(reports.resolve("n"+i+".diagnostic.txt"),e.toString());}
            try{node.close();}catch(Exception e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        }
        if(proxy!=null){try{Files.writeString(reports.resolve("toxiproxy.log"),proxy.getLogs());proxy.close();}catch(Exception e){if(failure==null)failure=e;else failure.addSuppressed(e);}}
        try{network.close();}catch(Exception e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        transport.close();http.shutdownNow();System.out.println("QuorumLab network artifacts: "+reports);
        if(failure!=null)throw failure;
    }
}
