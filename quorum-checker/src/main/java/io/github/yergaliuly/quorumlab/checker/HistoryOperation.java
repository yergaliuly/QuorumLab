package io.github.yergaliuly.quorumlab.checker;

import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;

/** Unknown outcomes stay open: a timeout does not bound the operation's possible completion time. */
public record HistoryOperation(long id,long invokedAt,OptionalLong completedAt,KvCommand command,Optional<KvResult> result) {
    public HistoryOperation {
        Objects.requireNonNull(completedAt,"completedAt"); Objects.requireNonNull(command,"command"); Objects.requireNonNull(result,"result");
        if(id<0 || invokedAt<0 || completedAt.isPresent()!=result.isPresent()
                || (completedAt.isPresent() && completedAt.getAsLong()<invokedAt))throw new IllegalArgumentException("Invalid history interval");
    }
    public static HistoryOperation completed(long id,long start,long end,KvCommand command,KvResult result) {
        return new HistoryOperation(id,start,OptionalLong.of(end),command,Optional.of(result));
    }
    public static HistoryOperation pending(long id,long start,KvCommand command) {
        return new HistoryOperation(id,start,OptionalLong.empty(),command,Optional.empty());
    }
}
