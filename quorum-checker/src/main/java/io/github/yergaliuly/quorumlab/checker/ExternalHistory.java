package io.github.yergaliuly.quorumlab.checker;

import java.util.*;

/** Portable history uses unique logical event positions, not wall-clock timestamps with ambiguous ties. */
public record ExternalHistory(int schema,int maxSessions,List<HistoryOperation> operations) {
    public static final int SCHEMA=1,MAX_OPERATIONS=100_000;
    public ExternalHistory {
        operations=List.copyOf(operations);
        if(schema!=SCHEMA || maxSessions<1 || maxSessions>1_000_000 || operations.size()>MAX_OPERATIONS)throw new IllegalArgumentException("Unsupported history schema/limits");
        var ids=new HashSet<Long>();var events=new HashSet<Long>();
        for(var operation:operations) {
            if(!ids.add(operation.id()) || !events.add(operation.invokedAt()) || operation.invokedAt()==Long.MAX_VALUE)throw new IllegalArgumentException("Duplicate ID/event or overflowing position");
            if(operation.completedAt().isPresent()) {
                long returned=operation.completedAt().getAsLong();
                if(returned<=operation.invokedAt() || returned==Long.MAX_VALUE || !events.add(returned))throw new IllegalArgumentException("Ambiguous/invalid completion event");
            }
        }
    }
}
