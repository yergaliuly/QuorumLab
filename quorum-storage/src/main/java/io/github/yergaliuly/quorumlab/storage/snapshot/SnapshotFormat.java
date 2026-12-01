package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Canonical streaming image v1. CRC covers the body; SHA-256 covers body plus CRC trailer. */
public final class SnapshotFormat {
    private static final int MAGIC=0x51534e50,VERSION=1;
    public record Decoded(SnapshotMetadata metadata,KvImage image) {}
    private SnapshotFormat() {}
    public static SnapshotMetadata write(OutputStream destination,LogPosition included,KvImage image) throws IOException {
        Objects.requireNonNull(destination);Objects.requireNonNull(included);Objects.requireNonNull(image);
        if(included.index()==0 || image.lastApplied()!=included.index() || image.cells().size()>included.index() || image.sessions().size()>included.index())throw new IllegalArgumentException("Snapshot/image boundary mismatch");
        var count=new LimitedOutput(destination);var hash=sha256();var crc=new CRC32C();
        var out=new DataOutputStream(new CheckedOutputStream(new DigestOutputStream(count,hash),crc));
        out.writeInt(MAGIC);out.writeShort(VERSION);out.writeLong(included.index());out.writeLong(included.term());
        out.writeInt(image.cells().size());out.writeInt(image.sessions().size());
        for(var entry:image.cells().entrySet()) {
            byte[] key=entry.getKey().getBytes(StandardCharsets.UTF_8);var cell=entry.getValue();
            out.writeShort(key.length);out.write(key);out.writeLong(cell.revision());out.writeByte(cell.deleted()?1:0);
            out.writeInt(cell.value().size());out.write(cell.value().toArray());
        }
        for(var entry:image.sessions().entrySet()) {
            var id=entry.getKey();var session=entry.getValue();
            out.writeLong(id.getMostSignificantBits());out.writeLong(id.getLeastSignificantBits());out.writeLong(session.sequence());out.write(session.hash().toArray());
            out.writeByte(switch(session.result().code()){case OK->0;case KEY_NOT_FOUND->1;case CAS_MISMATCH->2;default->throw new IllegalArgumentException("Uncacheable result");});
            out.writeLong(session.result().revision());
        }
        int checksum=(int)crc.getValue();out.writeInt(checksum);out.flush();
        return new SnapshotMetadata(included,count.count,HexFormat.of().formatHex(hash.digest()));
    }
    public static Decoded read(InputStream source) throws IOException {
        Objects.requireNonNull(source);
        var count=new LimitedInput(source);var hash=sha256();var crc=new CRC32C();
        var in=new DataInputStream(new CheckedInputStream(new DigestInputStream(count,hash),crc));
        try {
            if(in.readInt()!=MAGIC || in.readUnsignedShort()!=VERSION)throw new SnapshotFormatException("Unknown snapshot format");
            var included=new LogPosition(in.readLong(),in.readLong());if(included.index()==0)throw new SnapshotFormatException("Empty snapshot boundary");
            int cells=count(in.readInt(),included.index(),16),sessions=count(in.readInt(),included.index(),65);
            var values=new TreeMap<String,KvImage.Cell>();String previousKey=null;
            for(int i=0;i<cells;i++) {
                int length=in.readUnsignedShort();if(length<1 || length>KvCommand.MAX_KEY_BYTES)throw new SnapshotFormatException("Invalid key length");
                String key=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes(in,length))).toString();
                if(previousKey!=null && previousKey.compareTo(key)>=0)throw new SnapshotFormatException("Keys must be distinct and ordered");previousKey=key;
                long revision=in.readLong();int deleted=in.readUnsignedByte();if(deleted>1)throw new SnapshotFormatException("Invalid tombstone flag");
                int valueLength=in.readInt();if(valueLength<0 || valueLength>KvCommand.MAX_VALUE_BYTES)throw new SnapshotFormatException("Invalid value length");
                values.put(key,new KvImage.Cell(Bytes.copyOf(bytes(in,valueLength)),revision,deleted==1));
            }
            var clients=new TreeMap<UUID,KvImage.Session>();UUID previousId=null;
            for(int i=0;i<sessions;i++) {
                var id=new UUID(in.readLong(),in.readLong());
                if(previousId!=null && previousId.compareTo(id)>=0)throw new SnapshotFormatException("Sessions must be distinct and ordered");previousId=id;
                long sequence=in.readLong();var payloadHash=Bytes.copyOf(bytes(in,32));
                var code=switch(in.readUnsignedByte()){case 0->KvResult.Code.OK;case 1->KvResult.Code.KEY_NOT_FOUND;case 2->KvResult.Code.CAS_MISMATCH;default->throw new SnapshotFormatException("Invalid cached result code");};
                clients.put(id,new KvImage.Session(sequence,payloadHash,KvResult.of(code,in.readLong())));
            }
            int actual=(int)crc.getValue();if(in.readInt()!=actual)throw new SnapshotFormatException("Snapshot CRC32C mismatch");
            if(in.read()!=-1)throw new SnapshotFormatException("Trailing snapshot bytes");
            var image=new KvImage(included.index(),values,clients);
            return new Decoded(new SnapshotMetadata(included,count.count,HexFormat.of().formatHex(hash.digest())),image);
        } catch(IllegalArgumentException | EOFException | CharacterCodingException invalid) { throw new SnapshotFormatException("Invalid snapshot content",invalid); }
    }
    private static int count(int count,long index,int minimumBytes) throws IOException {
        if(count<0 || count>index || count>SnapshotMetadata.MAX_BYTES/minimumBytes)throw new SnapshotFormatException("Invalid snapshot count");return count;
    }
    private static byte[] bytes(DataInputStream in,int length) throws IOException {var bytes=new byte[length];in.readFully(bytes);return bytes;}
    private static MessageDigest sha256() {try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static final class LimitedOutput extends FilterOutputStream {
        long count;
        LimitedOutput(OutputStream out){super(out);}
        private void reserve(int length) throws IOException {if(length>SnapshotMetadata.MAX_BYTES-count)throw new SnapshotFormatException("Snapshot exceeds size bound");count+=length;}
        @Override public void write(int value)throws IOException{reserve(1);out.write(value);}
        @Override public void write(byte[] bytes,int offset,int length)throws IOException{reserve(length);out.write(bytes,offset,length);}
    }
    private static final class LimitedInput extends FilterInputStream {
        long count;
        LimitedInput(InputStream in){super(in);}
        private void consumed(int length)throws IOException{if(length>0){count+=length;if(count>SnapshotMetadata.MAX_BYTES)throw new SnapshotFormatException("Snapshot exceeds size bound");}}
        @Override public int read()throws IOException{int value=in.read();if(value!=-1)consumed(1);return value;}
        @Override public int read(byte[] bytes,int offset,int length)throws IOException{int n=in.read(bytes,offset,length);consumed(n);return n;}
    }
}
