package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HttpApiTest {
    @Test void sdkUsesActualHttpAndStatusDoesNotSubmitRaftCommands() throws Exception {
        var config=config();var received=new AtomicReference<KvCommand>();
        try(var api=new HttpApi(config,command->{received.set(command);return CompletableFuture.completedFuture(new ClientReply.Completed(KvResult.of(KvResult.Code.OK,7)));},()->Map.of("role","LEADER","term",2));
            var transport=new HttpClientTransport(Duration.ofSeconds(2));var http=HttpClient.newHttpClient()) {
            api.start();String base=config.members().get(config.self()).http().toString();var id=UUID.randomUUID();
            var command=KvCommand.put(id,1,"курс/USD+%",Bytes.copyOf(new byte[]{0,-1}));
            assertEquals(new ClientReply.Completed(KvResult.of(KvResult.Code.OK,7)),transport.send(base,Bytes.copyOf(CommandCodec.encode(command))));
            assertEquals(command,received.get());received.set(null);
            var status=http.send(HttpRequest.newBuilder(URI.create(base+"/v1/status")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,status.statusCode());assertTrue(status.body().contains("LEADER"));assertNull(received.get());
            var metrics=http.send(HttpRequest.newBuilder(URI.create(base+"/metrics")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,metrics.statusCode());assertTrue(metrics.body().contains("quorumlab_term 2"));
        }
    }
    @Test void invalidInputNeverReachesRaftAndTimeoutIsUnknown() throws Exception {
        var config=config();var called=new AtomicReference<KvCommand>();
        try(var api=new HttpApi(config,command->{called.set(command);return new CompletableFuture<>();},()->Map.of());var http=HttpClient.newHttpClient()) {
            api.start();String base=config.members().get(config.self()).http().toString();
            var bad=http.send(HttpRequest.newBuilder(URI.create(base+"/v1/kv/k")).PUT(HttpRequest.BodyPublishers.ofString("{}" )).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(400,bad.statusCode());assertNull(called.get());
            var timeout=http.send(HttpRequest.newBuilder(URI.create(base+"/v1/kv/k")).GET().build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(504,timeout.statusCode());assertTrue(timeout.body().contains("OUTCOME_UNKNOWN"));assertNotNull(called.get());
        }
    }
    private static NodeConfig config() throws Exception {
        var p=NodeConfigTest.properties(Path.of("build/http-test").toAbsolutePath());int port;try(var socket=new java.net.ServerSocket(0)){port=socket.getLocalPort();}
        p.setProperty("http.n1","http://127.0.0.1:"+port);p.setProperty("requestTimeoutMillis","100");return NodeConfig.from(p);
    }
}
