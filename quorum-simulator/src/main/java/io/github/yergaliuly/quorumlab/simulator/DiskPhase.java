package io.github.yergaliuly.quorumlab.simulator;

/** Observable model boundaries; PUBLISHED is durable even if its core completion is still queued. */
public enum DiskPhase { IDLE,QUEUED,BUFFERED,FORCED,PUBLISHED,RESTORING,FAILED }
