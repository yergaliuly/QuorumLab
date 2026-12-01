package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.core.NodeId;
import io.github.yergaliuly.quorumlab.transport.EnvelopeCodec;
import java.net.*;
import java.nio.file.Path;
import java.util.*;

/** Explicit three-voter configuration. Addresses may change; logical membership cannot. */
public record NodeConfig(String clusterId,NodeId self,Map<NodeId,Member> members,Path dataDir,String bindHost,
                         boolean isolatedNetwork,long heartbeatMillis,long minElectionMillis,long maxElectionMillis,
                         long requestTimeoutMillis,int queueCapacity,int maxPending,int maxSessions,int snapshotEntries,int snapshotBytes) {
    public record Member(InetSocketAddress peer,URI http) {}
    public NodeConfig {
        EnvelopeCodec.validateId(clusterId,128);
        var sorted=new TreeMap<NodeId,Member>(Comparator.comparing(NodeId::value)); sorted.putAll(members); members=Collections.unmodifiableMap(sorted);
        if(members.size()!=3 || !members.containsKey(self)) throw new IllegalArgumentException("Exactly three voters including self required");
        dataDir=dataDir.toAbsolutePath().normalize(); if(dataDir.getParent()==null) throw new IllegalArgumentException("Data directory cannot be a filesystem root");
        if(!isolatedNetwork && !Set.of("127.0.0.1","localhost","::1").contains(bindHost)) throw new IllegalArgumentException("Non-loopback bind requires isolatedNetwork=true");
        if(heartbeatMillis<10 || minElectionMillis<=heartbeatMillis || maxElectionMillis<=minElectionMillis || maxElectionMillis>60_000
                || requestTimeoutMillis<100 || requestTimeoutMillis>120_000 || queueCapacity<16 || queueCapacity>65536
                || maxPending<1 || maxPending>65536 || maxSessions<1 || maxSessions>1_000_000
                || snapshotEntries<1 || snapshotEntries>1_000_000 || snapshotBytes<65536 || snapshotBytes>512*1024*1024) throw new IllegalArgumentException("Invalid timing or capacity");
        var used=new HashSet<String>();
        for(var e:members.entrySet()) {
            EnvelopeCodec.validateId(e.getKey().value(),64); var m=e.getValue();
            if(m.peer().getPort()<1 || !used.add(m.peer().getHostString().toLowerCase(Locale.ROOT)+":"+m.peer().getPort())) throw new IllegalArgumentException("Invalid or duplicate peer endpoint");
            var u=m.http();
            if(!"http".equals(u.getScheme()) || u.getHost()==null || u.getPort()<1 || u.getPort()>65535 || u.getUserInfo()!=null
                    || u.getRawQuery()!=null || u.getRawFragment()!=null || !u.getPath().isEmpty()
                    || !used.add(u.getHost().toLowerCase(Locale.ROOT)+":"+u.getPort())) throw new IllegalArgumentException("Invalid or duplicate HTTP endpoint");
        }
    }
    public InetSocketAddress peerBind() { return new InetSocketAddress(bindHost,members.get(self).peer().getPort()); }
    public InetSocketAddress httpBind() { return new InetSocketAddress(bindHost,members.get(self).http().getPort()); }
    public String applicationId() { return "kv-v1/max-sessions="+maxSessions; }
    public static NodeConfig from(Properties p) {
        var names=required(p,"voters").split(",",-1); var members=new LinkedHashMap<NodeId,Member>();
        var known=new HashSet<>(Set.of("clusterId","nodeId","voters","dataDir","bindHost","isolatedNetwork","heartbeatMillis","minElectionMillis","maxElectionMillis","requestTimeoutMillis","queueCapacity","maxPending","maxSessions","snapshotEntries","snapshotBytes"));
        for(var name:names) {
            var id=new NodeId(name.trim()); known.add("peer."+id.value());known.add("http."+id.value());
            var peer=URI.create("http://"+required(p,"peer."+id.value()));
            if(peer.getHost()==null || peer.getPort()<1 || peer.getPort()>65535 || !peer.getPath().isEmpty() || peer.getRawQuery()!=null || peer.getRawFragment()!=null || peer.getUserInfo()!=null) throw new IllegalArgumentException("Invalid peer address");
            if(members.put(id,new Member(InetSocketAddress.createUnresolved(peer.getHost(),peer.getPort()),URI.create(required(p,"http."+id.value()))))!=null) throw new IllegalArgumentException("Duplicate voter");
        }
        if(!known.containsAll(p.stringPropertyNames()))throw new IllegalArgumentException("Unknown configuration property");
        String isolated=p.getProperty("isolatedNetwork","false"); if(!Set.of("true","false").contains(isolated))throw new IllegalArgumentException("Invalid boolean");
        return new NodeConfig(required(p,"clusterId"),new NodeId(required(p,"nodeId")),members,Path.of(required(p,"dataDir")),p.getProperty("bindHost","127.0.0.1"),Boolean.parseBoolean(isolated),
                number(p,"heartbeatMillis",75),number(p,"minElectionMillis",400),number(p,"maxElectionMillis",800),number(p,"requestTimeoutMillis",3000),
                number(p,"queueCapacity",8192),number(p,"maxPending",1024),number(p,"maxSessions",100_000),number(p,"snapshotEntries",10_000),number(p,"snapshotBytes",16*1024*1024));
    }
    private static String required(Properties p,String key) { var v=p.getProperty(key); if(v==null || v.isBlank()) throw new IllegalArgumentException("Missing "+key); return v; }
    private static int number(Properties p,String key,int fallback) { return Integer.parseInt(p.getProperty(key,Integer.toString(fallback))); }
}
