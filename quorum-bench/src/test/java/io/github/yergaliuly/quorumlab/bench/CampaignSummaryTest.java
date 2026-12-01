package io.github.yergaliuly.quorumlab.bench;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CampaignSummaryTest {
    @Test void incompleteOrUncheckedCellsCanNeverBeComplete() {
        assertEquals("INCOMPLETE",CampaignSummary.status(72,List.of("Ok"),true));
        assertEquals("INCOMPLETE",CampaignSummary.status(2,List.of("Ok","Unknown"),true));
        assertEquals("INCOMPLETE",CampaignSummary.status(2,List.of("Ok","Illegal"),true));
        assertEquals("RUNNING",CampaignSummary.status(2,List.of("Ok","Ok"),false));
        assertEquals("COMPLETE",CampaignSummary.status(2,List.of("Ok","Ok"),true));
    }
}
