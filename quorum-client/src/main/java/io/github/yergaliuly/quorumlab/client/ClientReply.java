package io.github.yergaliuly.quorumlab.client;

import io.github.yergaliuly.quorumlab.kv.KvResult;
import java.util.Objects;
import java.util.Optional;

/** A Completed result has passed quorum and local application; admission is never Completed. */
public sealed interface ClientReply {
    enum Reason { NOT_LEADER, BUSY, NO_QUORUM, OUTCOME_UNKNOWN }
    record Completed(KvResult result) implements ClientReply {
        public Completed { Objects.requireNonNull(result,"result"); }
    }
    record Retry(Reason reason,Optional<String> leaderHint) implements ClientReply {
        public Retry {
            Objects.requireNonNull(reason,"reason"); Objects.requireNonNull(leaderHint,"leaderHint");
            if(leaderHint.filter(String::isBlank).isPresent())throw new IllegalArgumentException("Blank leader hint");
        }
    }
}
