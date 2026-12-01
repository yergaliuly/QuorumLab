package io.github.yergaliuly.quorumlab.bench;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BenchMainTest {
    @Test void budgetCannotBeExceededByTheFinalCell() throws Exception {
        BenchMain.requireBudget(100,109,10);
        assertThrows(java.io.IOException.class,()->BenchMain.requireBudget(100,110,10));
        assertThrows(java.io.IOException.class,()->BenchMain.requireBudget(100,111,10));
    }
    @Test void newRunRefusesExistingOutputWithoutChangingIt(@TempDir Path directory) throws Exception {
        var existing=directory.resolve("prior-results");Files.createDirectory(existing);Files.writeString(existing.resolve("report.json"),"keep");
        assertThrows(FileAlreadyExistsException.class,()->BenchMain.createOutput(existing));
        assertEquals("keep",Files.readString(existing.resolve("report.json")));
        assertEquals(directory.resolve("new-results"),BenchMain.createOutput(directory.resolve("new-results")));
    }
    @Test void malformedArgumentsNeverStartACluster() {
        assertEquals(2,BenchMain.execute(new String[]{}));
        assertEquals(2,BenchMain.execute(new String[]{"--output","one","--output","two"}));
    }
}
