package io.github.yergaliuly.quorumlab.lab;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LabHttpServerTest {
    @TempDir Path dist;
    LabController controller;LabHttpServer server;
    final HttpClient client=HttpClient.newHttpClient();
    @BeforeEach void start() throws Exception {
        Files.writeString(dist.resolve("index.html"),"<h1>QuorumLab</h1>");
        controller=new LabController(new LabControllerTest.Backend());server=new LabHttpServer(0,dist,controller);server.start();
    }
    @AfterEach void close() throws Exception {server.close();controller.close();}
    HttpResponse<String> send(String path,String body,String origin,boolean header) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(server.origin()+path));
        if(body!=null)request.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if(origin!=null)request.header("Origin",origin);if(header)request.header("X-QuorumLab-Control","1");
        return client.send(request.build(),HttpResponse.BodyHandlers.ofString());
    }
    @Test void servesRealStaticFileWithSecurityHeaders() throws Exception {
        var response=send("/",null,null,false);assertEquals(200,response.statusCode());
        assertTrue(response.body().contains("QuorumLab"));
        assertTrue(response.headers().firstValue("Content-Security-Policy").orElseThrow().contains("default-src 'self'"));
        assertEquals("nosniff",response.headers().firstValue("X-Content-Type-Options").orElseThrow());
    }
    @Test void rejectsForeignOriginAndMissingControlHeader() throws Exception {
        assertEquals(403,send("/api/action","{\"action\":\"START\"}","https://evil.example",true).statusCode());
        assertEquals(403,send("/api/action","{\"action\":\"START\"}",null,false).statusCode());
        assertEquals(403,send("/api/state",null,"null",false).statusCode());
    }
    @Test void validatesActionAndBodyBeforeScheduling() throws Exception {
        for(String body:new String[]{"{}","{\"action\":\"exec\"}","{\"action\":\"START\",\"path\":\"/tmp\"}",
                "{\"action\":\"START\",\"action\":\"DEMO\"}","{\"action\":\"START\"}{}"})
            assertEquals(400,send("/api/action",body,null,true).statusCode(),body);
        assertEquals(413,send("/api/action","x".repeat(4097),null,true).statusCode());
        assertEquals(202,send("/api/action","{\"action\":\"START\"}",server.origin(),true).statusCode());
        assertEquals(409,send("/api/action","{\"action\":\"DEMO\"}",null,true).statusCode());
    }
    @Test void rejectsInvalidReplayCoordinatesAndTraversal() throws Exception {
        for(String path:new String[]{"/api/replay?seed=-1&offset=0","/api/replay?seed=10&offset=0",
                "/api/replay?seed=0&offset=-1","/api/replay?seed=0&seed=1&offset=0","/api/state?x=1"})
            assertEquals(400,send(path,null,null,false).statusCode(),path);
        assertEquals(404,send("/%2e%2e/LICENSE",null,null,false).statusCode());
    }
}
