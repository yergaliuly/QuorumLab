package io.github.yergaliuly.quorumlab.core;

import java.util.Objects;

/** Immutable reference to validated snapshot bytes; the core never opens the file itself. */
public record SnapshotMetadata(LogPosition lastIncluded,long length,String sha256) {
    public static final long MAX_BYTES=512L*1024*1024;
    public static final int MAX_CHUNK_BYTES=64*1024;
    public SnapshotMetadata {
        Objects.requireNonNull(lastIncluded,"lastIncluded");Objects.requireNonNull(sha256,"sha256");
        if(lastIncluded.index()==0 || length<=0 || length>MAX_BYTES || !sha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid snapshot descriptor");
    }
}
