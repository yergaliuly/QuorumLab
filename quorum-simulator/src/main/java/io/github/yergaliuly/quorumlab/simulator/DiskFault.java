package io.github.yergaliuly.quorumlab.simulator;

/** One-shot outcome of the next WAL or snapshot publication; names specify what reaches stable state. */
public enum DiskFault { NONE,WRITE_FAILURE,ENOSPC,FORCED_PARTIAL_TAIL,FORCE_FAILURE_BEFORE,FORCE_FAILURE_AFTER,PUBLISH_FAILURE_BEFORE,PUBLISH_FAILURE_AFTER }
