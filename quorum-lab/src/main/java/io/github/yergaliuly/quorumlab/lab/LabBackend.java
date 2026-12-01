package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.Consumer;

/** Showcase-only capabilities. No user-supplied commands, filenames, or container identifiers. */
public interface LabBackend extends AutoCloseable {
    enum Action { START, PUT, GET, KILL_LEADER, ISOLATE_LEADER, HEAL, RESTART_ALL, CHECK, REPLAY, DEMO }
    record Step(String id,String title,boolean passed,String detail) {}
    JsonNode snapshot();
    void perform(Action action,Consumer<Step> report) throws Exception;
    JsonNode replay(int seed,int offset) throws Exception;
    JsonNode evidence() throws Exception;
    @Override void close() throws Exception;
}
