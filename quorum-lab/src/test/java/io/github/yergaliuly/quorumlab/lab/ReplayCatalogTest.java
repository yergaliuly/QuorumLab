package io.github.yergaliuly.quorumlab.lab;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReplayCatalogTest {
    @Test void realRegressionReplaysAndPagePreservesOriginalPayload() throws Exception {
        var catalog=new ReplayCatalog(Path.of(System.getProperty("quorumlab.regressions")));
        var result=catalog.verify(0);assertTrue(result.path("matches").asBoolean(),result.toString());
        assertEquals("MATCH / PASS",result.path("detail").asText());
        var page=catalog.page(0,0);assertEquals(0,page.path("offset").asInt());
        assertEquals(200,page.path("events").size());assertEquals("note",page.path("events").get(0).path("kind").asText());
        assertEquals(200,catalog.page(0,200).path("events").get(0).path("sequence").asInt());
        assertTrue(catalog.page(0,1_000_000).path("events").isEmpty());
        assertThrows(IllegalArgumentException.class,()->catalog.page(10,0));
    }
}
