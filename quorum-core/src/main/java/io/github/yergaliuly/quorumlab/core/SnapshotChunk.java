package io.github.yergaliuly.quorumlab.core;

import java.util.*;
import java.util.zip.CRC32C;

/** Immutable bounded wire chunk. A bad checksum is rejectable input, not a storage failure. */
public record SnapshotChunk(SnapshotMetadata metadata,long offset,byte[] bytes,int crc32c) {
    public SnapshotChunk {
        Objects.requireNonNull(metadata);Objects.requireNonNull(bytes);
        if(bytes.length==0 || bytes.length>SnapshotMetadata.MAX_CHUNK_BYTES || offset<0 || offset>metadata.length()-bytes.length)throw new IllegalArgumentException("Invalid snapshot chunk bounds");
        bytes=bytes.clone();
    }
    public static SnapshotChunk of(SnapshotMetadata metadata,long offset,byte[] bytes){return new SnapshotChunk(metadata,offset,bytes,checksum(bytes));}
    @Override public byte[] bytes(){return bytes.clone();}
    public long endOffset(){return offset+bytes.length;}
    public boolean last(){return endOffset()==metadata.length();}
    public boolean validChecksum(){return crc32c==checksum(bytes);}
    private static int checksum(byte[] bytes){var crc=new CRC32C();crc.update(bytes);return (int)crc.getValue();}
    @Override public boolean equals(Object other){return other instanceof SnapshotChunk c && metadata.equals(c.metadata) && offset==c.offset && crc32c==c.crc32c && Arrays.equals(bytes,c.bytes);}
    @Override public int hashCode(){return Objects.hash(metadata,offset,crc32c,Arrays.hashCode(bytes));}
    @Override public String toString(){return "SnapshotChunk[index="+metadata.lastIncluded().index()+", offset="+offset+", bytes="+bytes.length+"]";}
}
