package io.github.yergaliuly.quorumlab.kv;

import java.util.Arrays;
import java.util.Objects;

/** Immutable byte value with content equality. Never exposes its backing array. */
public final class Bytes {
    private static final Bytes EMPTY=new Bytes(new byte[0]);
    private final byte[] data;
    private Bytes(byte[] data) { this.data=data; }
    public static Bytes empty() { return EMPTY; }
    public static Bytes copyOf(byte[] data) { Objects.requireNonNull(data,"data"); return data.length==0?EMPTY:new Bytes(data.clone()); }
    public byte[] toArray() { return data.clone(); }
    public int size() { return data.length; }
    @Override public boolean equals(Object other) { return other instanceof Bytes bytes && Arrays.equals(data,bytes.data); }
    @Override public int hashCode() { return Arrays.hashCode(data); }
    @Override public String toString() { return "Bytes[length="+data.length+"]"; }
}
