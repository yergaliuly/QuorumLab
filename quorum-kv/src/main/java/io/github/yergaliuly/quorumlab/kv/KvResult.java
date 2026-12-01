package io.github.yergaliuly.quorumlab.kv;

import java.util.Objects;
import java.util.Optional;

public record KvResult(Code code,Optional<Bytes> value,long revision) {
    public enum Code {
        OK, KEY_NOT_FOUND, CAS_MISMATCH, STALE_SEQUENCE, OUT_OF_ORDER, REQUEST_CONFLICT, SESSION_LIMIT;
        public boolean consumesSequence() { return this==OK || this==KEY_NOT_FOUND || this==CAS_MISMATCH; }
    }
    public KvResult {
        Objects.requireNonNull(code,"code"); Objects.requireNonNull(value,"value");
        if(revision<0 || (code!=Code.OK && value.isPresent()) || (!code.consumesSequence() && revision!=0)) {
            throw new IllegalArgumentException("Invalid result");
        }
    }
    public static KvResult of(Code code,long revision) { return new KvResult(code,Optional.empty(),revision); }
}
