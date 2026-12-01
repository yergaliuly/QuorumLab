package io.github.yergaliuly.quorumlab.lab;

import java.nio.file.*;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.yergaliuly.quorumlab.lab.LabJson.JSON;

@Tag("docker")
class DockerLabBackendTest {
    @TempDir Path temp;
    @Test @Timeout(240) void fullDemoThroughHttpPreservesDataAndChecksActualHistory() throws Exception {
        Files.writeString(temp.resolve("index.html"),"QuorumLab integration test");
        Path reports=Path.of("build/reports/showcase").toAbsolutePath();Files.createDirectories(reports);
        Path output=Files.createTempDirectory(reports,"demo-");
        var backend=new DockerLabBackend(Path.of(System.getProperty("quorumlab.regressions")),
                Path.of(System.getProperty("quorumlab.evidence")),output,"integration-test");
        try(var controller=new LabController(backend);var server=new LabHttpServer(0,temp,controller)) {
            server.start();var http=HttpClient.newHttpClient();
            var started=http.send(HttpRequest.newBuilder(URI.create(server.origin()+"/api/action"))
                    .header("Content-Type","application/json").header("X-QuorumLab-Control","1")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"action\":\"DEMO\"}")).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(202,started.statusCode());
            com.fasterxml.jackson.databind.JsonNode state;long deadline=System.nanoTime()+Duration.ofSeconds(200).toNanos();
            do {
                Thread.sleep(100);
                state=JSON.readTree(http.send(HttpRequest.newBuilder(URI.create(server.origin()+"/api/state")).GET().build(),HttpResponse.BodyHandlers.ofString()).body());
            } while(state.path("busy").asBoolean() && System.nanoTime()<deadline);
            assertEquals("DONE",state.path("phase").asText(),state.toPrettyString());
            assertEquals("Ok",state.path("lab").path("checker").path("verdict").asText());
            assertEquals("MATCH / PASS",state.path("lab").path("replay").path("detail").asText());
            assertEquals(3,state.path("lab").path("nodes").size());
            assertEquals(15,state.path("steps").size());
            for(var step:state.path("steps"))assertTrue(step.path("passed").asBoolean(),step.toString());
            var result=JSON.readTree(output.resolve("demo-result.json").toFile());assertEquals("PASS",result.path("outcome").asText());
            assertTrue(Files.size(output.resolve("history.json"))>100);
            assertEquals("200",state.path("lab").path("lastValue").asText());
            // A checker report is evidence for one exact history, not future manual requests.
            var afterRead=action(http,server.origin(),"GET");
            assertEquals(9,afterRead.path("lab").path("history").size());
            assertEquals("NOT_RUN",afterRead.path("lab").path("checker").path("verdict").asText(),
                    "A new operation must invalidate the previous history verdict");
            assertEquals(afterRead.path("lab").path("checker"),JSON.readTree(output.resolve("checker.json").toFile()));
            assertEquals(io.github.yergaliuly.quorumlab.simulator.BuildFingerprint.sha256(Files.readAllBytes(output.resolve("history.json"))),
                    afterRead.path("lab").path("checker").path("historySha256").asText());
            var afterCheck=action(http,server.origin(),"CHECK");
            assertEquals("Ok",afterCheck.path("lab").path("checker").path("verdict").asText());
            assertEquals(9,afterCheck.path("lab").path("checker").path("operations").asInt());
        }
    }
    private static com.fasterxml.jackson.databind.JsonNode action(HttpClient client,String origin,String action) throws Exception {
        var response=client.send(HttpRequest.newBuilder(URI.create(origin+"/api/action"))
                .header("Content-Type","application/json").header("X-QuorumLab-Control","1")
                .POST(HttpRequest.BodyPublishers.ofString("{\"action\":\""+action+"\"}")).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(202,response.statusCode());
        long deadline=System.nanoTime()+Duration.ofSeconds(20).toNanos();
        com.fasterxml.jackson.databind.JsonNode result;
        do {
            Thread.sleep(100);
            result=JSON.readTree(client.send(HttpRequest.newBuilder(URI.create(origin+"/api/state")).GET().build(),HttpResponse.BodyHandlers.ofString()).body());
        } while(result.path("busy").asBoolean() && System.nanoTime()<deadline);
        assertEquals("DONE",result.path("phase").asText(),result.toString());
        return result;
    }
}
