package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LabControllerTest {
    static class Backend implements LabBackend {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        boolean fail;
        public JsonNode snapshot(){return new ObjectMapper().createObjectNode().put("live",false);}
        public void perform(Action action,Consumer<Step> report) throws Exception {
            entered.countDown();release.await();
            report.accept(new Step("assertion","Checking result",false,"unknown"));
            if(fail)throw new AssertionError("No quorum; no success");
        }
        public JsonNode replay(int seed,int offset){return snapshot();}
        public JsonNode evidence(){return snapshot();}
        public void close(){release.countDown();}
    }
    @Test void serializesActionsAndKeepsActualAssertionFailure() throws Exception {
        var backend=new Backend();backend.fail=true;
        try(var controller=new LabController(backend)) {
            assertTrue(controller.submit(LabBackend.Action.DEMO));assertTrue(backend.entered.await(2,TimeUnit.SECONDS));
            assertFalse(controller.submit(LabBackend.Action.START));
            assertTrue(controller.state().path("busy").asBoolean());backend.release.countDown();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(controller.state().path("busy").asBoolean() && System.nanoTime()<deadline)Thread.sleep(5);
            assertFalse(controller.state().path("busy").asBoolean());
            assertEquals("FAILED",controller.state().path("phase").asText());
            assertTrue(controller.state().path("error").asText().contains("No quorum"));
            assertFalse(controller.state().path("steps").get(0).path("passed").asBoolean());
        }
    }
    @Test void completionAndReturnedStateAreIndependent() throws Exception {
        var backend=new Backend();backend.release.countDown();
        try(var controller=new LabController(backend)) {
            controller.submit(LabBackend.Action.START);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(controller.state().path("busy").asBoolean() && System.nanoTime()<deadline)Thread.sleep(5);
            assertEquals("DONE",controller.state().path("phase").asText());
            ((com.fasterxml.jackson.databind.node.ObjectNode)controller.state()).put("phase","tampered");
            assertEquals("DONE",controller.state().path("phase").asText());
        }
    }
    @Test void abruptBackendErrorIsNeverReportedAsDone() throws Exception {
        var backend=new Backend(){
            @Override public void perform(Action action,Consumer<Step> report){throw new LinkageError("Missing runtime dependency");}
        };
        try(var controller=new LabController(backend)) {
            controller.submit(LabBackend.Action.START);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(controller.state().path("busy").asBoolean() && System.nanoTime()<deadline)Thread.sleep(5);
            assertEquals("FAILED",controller.state().path("phase").asText());
            assertFalse(controller.state().path("error").asText().isBlank());
        }
    }
}
