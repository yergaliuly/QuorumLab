package io.github.yergaliuly.quorumlab.simulator;

/** Probabilities are integer basis points (10000 = certainty); bounds use virtual nanoseconds. */
public record NetworkProfile(int dropBasisPoints,int duplicateBasisPoints,long minDelayNanos,long maxDelayNanos) {
    public NetworkProfile {
        if(dropBasisPoints<0 || dropBasisPoints>10000 || duplicateBasisPoints<0 || duplicateBasisPoints>10000
                || minDelayNanos<0 || maxDelayNanos<minDelayNanos || maxDelayNanos>1_000_000_000_000L)throw new IllegalArgumentException("Invalid network profile");
    }
}
