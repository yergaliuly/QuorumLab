package io.github.yergaliuly.quorumlab.storage.snapshot;

import java.io.IOException;

/** Invalid input is rejectable; a genuine disk IOException must instead stop storage use. */
public final class SnapshotFormatException extends IOException {
    public SnapshotFormatException(String message) { super(message); }
    public SnapshotFormatException(String message,Throwable cause) { super(message,cause); }
}
