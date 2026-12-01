package io.github.yergaliuly.quorumlab.node;

import io.github.yergaliuly.quorumlab.storage.wal.FileWal;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.CRC32C;
import static java.nio.file.StandardOpenOption.*;

/** Exclusive WAL ownership plus a forced monotonic process incarnation, before any network activity. */
public final class NodeData implements AutoCloseable {
    private final FileWal wal;
    private final long incarnation;
    private NodeData(FileWal wal,long incarnation) { this.wal=wal;this.incarnation=incarnation; }
    public FileWal wal() { return wal; }
    public long incarnation() { return incarnation; }
    public static NodeData open(NodeConfig config) throws IOException {
        var root=config.dataDir(); createDirectoriesDurably(root);
        var path=root.resolve("wal"); var identity=root.resolve("identity");
        if(Files.exists(identity,LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path)) throw new IOException("Identity exists without WAL");
        boolean fresh=!Files.exists(path,LinkOption.NOFOLLOW_LINKS);
        if(fresh) { Files.createDirectory(path); forceDirectory(root); }
        FileWal wal=fresh?FileWal.create(path):FileWal.open(path);
        try {
            long previous=0;
            if(Files.exists(identity,LinkOption.NOFOLLOW_LINKS)) previous=read(identity,config);
            else if(wal.state().hardState().currentTerm()!=0 || !wal.state().entries().isEmpty()) throw new IOException("Missing identity for existing Raft history");
            long incarnation=Math.incrementExact(previous); write(root,config,incarnation);
            return new NodeData(wal,incarnation);
        } catch(IOException | RuntimeException failure) {
            try { wal.close(); } catch(IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }
    private static long read(Path path,NodeConfig config) throws IOException {
        byte[] bytes;
        try(var f=FileChannel.open(path,READ,LinkOption.NOFOLLOW_LINKS)) {
            long size=f.size(); if(size<16 || size>4096)throw new IOException("Invalid identity length");
            var b=ByteBuffer.allocate((int)size); while(b.hasRemaining())if(f.read(b)<0)throw new EOFException(); bytes=b.array();
        }
        var crc=new CRC32C();crc.update(bytes,0,bytes.length-4);
        if((int)crc.getValue()!=ByteBuffer.wrap(bytes,bytes.length-4,4).getInt())throw new IOException("Identity CRC32C mismatch");
        try(var in=new DataInputStream(new ByteArrayInputStream(bytes,0,bytes.length-4))) {
            if(in.readInt()!=0x514c4944 || in.readInt()!=1 || !in.readUTF().equals(config.clusterId()) || !in.readUTF().equals(config.self().value()))throw new IOException("Identity/version mismatch");
            if(!in.readUTF().equals(config.applicationId()))throw new IOException("State machine configuration mismatch");
            for(var id:config.members().keySet())if(!in.readUTF().equals(id.value()))throw new IOException("Membership identity mismatch");
            long counter=in.readLong(); if(counter<=0 || in.available()!=0)throw new IOException("Invalid incarnation metadata"); return counter;
        }
    }
    private static void write(Path root,NodeConfig config,long incarnation) throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)) {
            out.writeInt(0x514c4944);out.writeInt(1);out.writeUTF(config.clusterId());out.writeUTF(config.self().value());
            out.writeUTF(config.applicationId());
            for(var id:config.members().keySet())out.writeUTF(id.value());out.writeLong(incarnation);
            var crc=new CRC32C();crc.update(bytes.toByteArray());out.writeInt((int)crc.getValue());
        }
        var temporary=root.resolve("identity.tmp");
        try(var f=FileChannel.open(temporary,CREATE,TRUNCATE_EXISTING,WRITE,LinkOption.NOFOLLOW_LINKS)) {
            var b=ByteBuffer.wrap(bytes.toByteArray());while(b.hasRemaining())f.write(b); f.force(true);
        }
        Files.move(temporary,root.resolve("identity"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); forceDirectory(root);
    }
    private static void createDirectoriesDurably(Path path) throws IOException {
        if(Files.isDirectory(path))return;
        var parent=path.getParent();if(parent==null)throw new IOException("No directory parent");createDirectoriesDurably(parent);
        try { Files.createDirectory(path); } catch(FileAlreadyExistsException e) { if(!Files.isDirectory(path))throw e; }
        forceDirectory(path);forceDirectory(parent);
    }
    private static void forceDirectory(Path path) throws IOException { try(var f=FileChannel.open(path,READ)){f.force(true);} }
    @Override public void close() throws IOException { wal.close(); }
}
