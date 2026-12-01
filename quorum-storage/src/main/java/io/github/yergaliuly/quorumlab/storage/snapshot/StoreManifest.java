package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.zip.CRC32C;

/** Small checksummed pointer; filenames are derived or strictly validated, never arbitrary paths. */
record StoreManifest(String generation,Optional<SnapshotMetadata> snapshot) {
    static final byte[] MARKER={0x51,0x53,0x54,0x52,0,1};
    StoreManifest {
        Objects.requireNonNull(snapshot);
        if(!generation.matches("wal|wal-[a-f0-9]{32}"))throw new IllegalArgumentException("Invalid WAL generation");
        if(generation.equals("wal") && snapshot.isPresent())throw new IllegalArgumentException("Legacy WAL cannot have a snapshot");
    }
    byte[] encode()throws IOException {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        out.writeInt(0x51534d46);out.writeShort(1);out.writeUTF(generation);out.writeBoolean(snapshot.isPresent());
        if(snapshot.isPresent()) {
            var s=snapshot.orElseThrow();out.writeLong(s.lastIncluded().index());out.writeLong(s.lastIncluded().term());out.writeLong(s.length());out.writeUTF(s.sha256());
        }
        out.flush();var crc=new CRC32C();crc.update(bytes.toByteArray());out.writeInt((int)crc.getValue());out.flush();return bytes.toByteArray();
    }
    static StoreManifest decode(byte[] bytes)throws IOException {
        if(bytes.length<14 || bytes.length>512)throw new IOException("Invalid manifest length");
        var crc=new CRC32C();crc.update(bytes,0,bytes.length-4);
        if((int)crc.getValue()!=ByteBuffer.wrap(bytes,bytes.length-4,4).getInt())throw new IOException("Manifest CRC32C mismatch");
        var in=new DataInputStream(new ByteArrayInputStream(bytes,0,bytes.length-4));
        try {
            if(in.readInt()!=0x51534d46 || in.readUnsignedShort()!=1)throw new IOException("Unknown manifest format");
            String generation=in.readUTF();int flag=in.readUnsignedByte();if(flag>1)throw new IOException("Invalid manifest flag");
            Optional<SnapshotMetadata> snapshot=flag==0?Optional.empty():Optional.of(new SnapshotMetadata(new LogPosition(in.readLong(),in.readLong()),in.readLong(),in.readUTF()));
            var manifest=new StoreManifest(generation,snapshot);if(in.available()!=0)throw new IOException("Trailing manifest bytes");return manifest;
        } catch(IllegalArgumentException invalid){throw new IOException("Invalid manifest content",invalid);}
    }
}
