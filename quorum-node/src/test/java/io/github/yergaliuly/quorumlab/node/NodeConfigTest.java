package io.github.yergaliuly.quorumlab.node;

import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NodeConfigTest {
    static Properties properties(Path data) {
        var p=new Properties(); p.setProperty("clusterId","lab"); p.setProperty("nodeId","n1"); p.setProperty("dataDir",data.toString());
        p.setProperty("voters","n1,n2,n3");
        for(int i=1;i<=3;i++) { p.setProperty("peer.n"+i,"127.0.0.1:"+(7100+i)); p.setProperty("http.n"+i,"http://127.0.0.1:"+(8100+i)); }
        return p;
    }
    @Test void parsesDefaultsAndFixedMembership() {
        var c=NodeConfig.from(properties(Path.of("build/data").toAbsolutePath()));
        assertEquals(3,c.members().size()); assertEquals(75,c.heartbeatMillis()); assertEquals("n1",c.self().value());
        assertTrue(c.dataDir().isAbsolute()); assertEquals(7101,c.peerBind().getPort());
        assertEquals(10_000,c.snapshotEntries());assertEquals(16*1024*1024,c.snapshotBytes());
    }
    @Test void rejectsTyposWrongMembershipDuplicatePortsAndPublicBindWithoutOptIn() {
        for(var change:new String[][]{{"nodeId","n4"},{"voters","n1,n2"},{"peer.n2","127.0.0.1:7101"},
                {"http.n2","http://127.0.0.1:7101"},{"heartbeatMillis","400"},{"bindHost","0.0.0.0"},
                {"queueCapacity","0"},{"maxPending","-1"},{"maxSessions","0"},{"snapshotEntries","0"},{"snapshotBytes","65535"},{"unknownOption","x"}}) {
            var p=properties(Path.of("build/data").toAbsolutePath()); p.setProperty(change[0],change[1]);
            assertThrows(IllegalArgumentException.class,()->NodeConfig.from(p),change[0]);
        }
        var p=properties(Path.of("build/data").toAbsolutePath()); p.setProperty("bindHost","0.0.0.0");p.setProperty("isolatedNetwork","true");
        assertEquals("0.0.0.0",NodeConfig.from(p).peerBind().getHostString());
    }
}
