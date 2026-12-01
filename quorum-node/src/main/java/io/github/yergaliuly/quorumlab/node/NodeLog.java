package io.github.yergaliuly.quorumlab.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;

final class NodeLog {
    private static final ObjectMapper JSON=new ObjectMapper();
    static void event(String node,String event,Map<String,?> fields) {
        var data=new LinkedHashMap<String,Object>();data.put("timestamp",Instant.now().toString());data.put("nodeId",node);data.put("event",event);data.putAll(fields);
        try { System.out.println(JSON.writeValueAsString(data)); }
        catch(java.io.IOException failure) { throw new IllegalStateException("Cannot encode structured log",failure); }
    }
}
