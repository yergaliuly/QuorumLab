package io.github.yergaliuly.quorumlab.simulator;

import io.github.yergaliuly.quorumlab.core.*;
import java.io.IOException;
import java.util.function.Consumer;

/** Application adapter used by the lab; captures/restores the same bytes as the real runtime. */
public interface SnapshotApplication extends Consumer<LogEntry> {
    byte[] capture(LogPosition boundary)throws IOException;
    void restore(byte[] bytes)throws IOException;
}
