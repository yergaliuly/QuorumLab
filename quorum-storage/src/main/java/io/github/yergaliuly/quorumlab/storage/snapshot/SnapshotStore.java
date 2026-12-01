package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import io.github.yergaliuly.quorumlab.storage.wal.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.StandardOpenOption.*;

/** One durable manifest selects an immutable snapshot and a mutable WAL generation. Linux local FS only. */
public final class SnapshotStore implements AutoCloseable {
    private static final Set<Path> JVM_OWNERS=Collections.synchronizedSet(new HashSet<>());
    private static final String MANIFEST="state.manifest",MARKER="store.format",LOCK=".store.lock";
    enum Phase { SNAPSHOT_WRITTEN,SNAPSHOT_FORCED,SNAPSHOT_RENAMED,SNAPSHOT_DIRECTORY_FORCED,WAL_PREPARED,
        MANIFEST_WRITTEN,MANIFEST_FORCED,MANIFEST_RENAMED,MANIFEST_DIRECTORY_FORCED,OLD_GENERATION_CLOSED,CLEANUP_FINISHED }
    @FunctionalInterface interface Observer { void reached(Phase phase)throws IOException; }
    public record StageResult(boolean accepted,long nextOffset,boolean complete) {}
    private final Path root;
    private final FileChannel owner;
    private final Observer observer;
    private final WalMetrics walMetrics=new WalMetrics();
    private FileWal wal;
    private StoreManifest manifest;
    private KvImage image=KvImage.empty();
    private FileChannel incoming;
    private SnapshotMetadata incomingMetadata;
    private long incomingOffset;
    private KvImage incomingImage;
    private boolean failed,closed;

    private SnapshotStore(Path root,FileChannel owner,Observer observer){this.root=root;this.owner=owner;this.observer=observer;}
    public static SnapshotStore open(Path directory)throws IOException {return open(directory,phase->{});}
    static SnapshotStore open(Path directory,Observer observer)throws IOException {
        var root=directory.toRealPath();
        if(root.getParent()==null || !Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw new IOException("Expected existing non-root store directory");
        // A rejected same-JVM opener must not open/close the inode: POSIX locks are process-scoped.
        if(!JVM_OWNERS.add(root))throw new IOException("Store already locked");
        FileChannel owner=null;SnapshotStore store=null;
        try {
            owner=FileChannel.open(root.resolve(LOCK),CREATE,READ,WRITE,LinkOption.NOFOLLOW_LINKS);
            if(owner.tryLock()==null)throw new IOException("Store already locked");
            store=new SnapshotStore(root,owner,Objects.requireNonNull(observer));store.recover();return store;
        } catch(IOException | RuntimeException | Error failure) {
            if(store!=null)closeSuppressed(store,failure);
            else {if(owner!=null)closeSuppressed(owner,failure);if(owner==null || !owner.isOpen())JVM_OWNERS.remove(root);}
            if(failure instanceof OverlappingFileLockException)throw new IOException("Store already locked",failure);
            throw failure;
        }
    }
    private void recover()throws IOException {
        boolean marked=exists(MARKER);
        if(marked && !Arrays.equals(readSmall(root.resolve(MARKER),StoreManifest.MARKER.length),StoreManifest.MARKER))throw new IOException("Unknown store format marker");
        if(exists(MANIFEST)) {
            manifest=StoreManifest.decode(readSmall(root.resolve(MANIFEST),512));
            if(manifest.snapshot().isPresent()) {
                var expected=manifest.snapshot().orElseThrow();var decoded=decode(snapshotPath(expected));
                if(!decoded.metadata().equals(expected))throw new IOException("Active snapshot descriptor mismatch");image=decoded.image();
            }
            var generation=root.resolve(manifest.generation());requireDirectory(generation);
            wal=FileWal.open(generation,manifest.snapshot().map(SnapshotMetadata::lastIncluded).orElse(LogPosition.empty()),walMetrics);
        } else {
            if(marked)throw new IOException("Initialized store has no manifest");
            try(var children=Files.list(root)) {
                if(children.anyMatch(p->{String n=p.getFileName().toString();return !Set.of(LOCK,"wal","identity","identity.tmp","state.manifest.tmp").contains(n);}))
                    throw new IOException("Ambiguous store without manifest");
            }
            var legacy=root.resolve("wal");
            if(Files.exists(legacy,LinkOption.NOFOLLOW_LINKS)) {requireDirectory(legacy);wal=FileWal.open(legacy,LogPosition.empty(),walMetrics);}
            else {
                if(exists("identity") || exists("identity.tmp"))throw new IOException("Identity exists without WAL");
                Files.createDirectory(legacy);forceDirectory(root);wal=FileWal.create(legacy,LogPosition.empty(),walMetrics);
            }
            manifest=new StoreManifest("wal",Optional.empty());writeManifest(manifest,false);
        }
        // Anchor the observed rename before deleting any old generation, including after a process crash.
        forceDirectory(root);
        if(!marked) {
            writeForced(root.resolve("store.format.tmp"),StoreManifest.MARKER);
            move(root.resolve("store.format.tmp"),root.resolve(MARKER));forceDirectory(root);
        }
        cleanup();
    }
    public synchronized FileWal wal(){ready();return wal;}
    public WalMetrics.Snapshot walMetrics(){return walMetrics.snapshot();}
    public synchronized KvImage image(){ready();return image;}
    public synchronized RaftState state(){ready();return manifest.snapshot().map(s->wal.state().toRaftState(s)).orElseGet(()->wal.state().toRaftState());}

    /** Captures only an applied, committed boundary, preserving the entire later suffix and vote. */
    public synchronized SnapshotMetadata save(LogPosition included,KvImage captured)throws IOException {
        ready();var before=state();Objects.requireNonNull(captured);
        if(included.index()<=before.base().index() || included.index()>before.hardState().commitIndex()
                || included.term()!=before.termAt(included.index()) || included.index()!=captured.lastApplied())throw new IllegalArgumentException("Invalid committed snapshot boundary");
        var suffix=before.log().stream().filter(e->e.index()>included.index()).toList();
        try {
            var temporary=root.resolve("snapshot.tmp");SnapshotMetadata metadata;
            try(var channel=FileChannel.open(temporary,CREATE_NEW,WRITE,LinkOption.NOFOLLOW_LINKS)) {
                var out=new BufferedOutputStream(Channels.newOutputStream(channel),64*1024);
                metadata=SnapshotFormat.write(out,included,captured);out.flush();observer.reached(Phase.SNAPSHOT_WRITTEN);
                channel.force(true);observer.reached(Phase.SNAPSHOT_FORCED);
            }
            publish(temporary,metadata,captured,before.hardState(),suffix);return metadata;
        } catch(IOException failure){failed=true;throw failure;}
    }

    /** A chunk receipt only stages bytes. Completion is still not an installed snapshot. */
    public synchronized StageResult stage(SnapshotMetadata metadata,long offset,byte[] bytes)throws IOException {
        ready();Objects.requireNonNull(metadata);Objects.requireNonNull(bytes);
        if(bytes.length==0 || bytes.length>SnapshotMetadata.MAX_CHUNK_BYTES || offset<0 || offset>metadata.length()-bytes.length)throw new IllegalArgumentException("Invalid snapshot chunk bounds");
        try {
            if(!metadata.equals(incomingMetadata)) {
                if(offset!=0)return new StageResult(false,0,false);
                resetIncoming();incomingMetadata=metadata;
                incoming=FileChannel.open(root.resolve("incoming.tmp"),CREATE_NEW,READ,WRITE,LinkOption.NOFOLLOW_LINKS);
            }
            if(offset<incomingOffset) {
                if(offset+bytes.length>incomingOffset)return new StageResult(false,incomingOffset,false);
                if(!Arrays.equals(bytes,readBytes(incoming,offset,bytes.length))) {resetIncoming();return new StageResult(false,0,false);}
                return new StageResult(true,incomingOffset,incomingImage!=null);
            }
            if(offset!=incomingOffset)return new StageResult(false,incomingOffset,incomingImage!=null);
            writeFully(incoming,ByteBuffer.wrap(bytes),offset);incomingOffset+=bytes.length;
            if(incomingOffset==metadata.length()) {
                incoming.force(true);
                try {
                    var decoded=decode(root.resolve("incoming.tmp"));
                    if(!decoded.metadata().equals(metadata))throw new SnapshotFormatException("Transferred snapshot descriptor mismatch");
                    incomingImage=decoded.image();
                } catch(SnapshotFormatException invalid){resetIncoming();return new StageResult(false,0,false);}
            }
            return new StageResult(true,incomingOffset,incomingImage!=null);
        } catch(IOException failure){failed=true;throw failure;}
    }

    /** Called only after the core chooses the retained suffix and a nondecreasing durable HardState. */
    public synchronized void installStaged(SnapshotMetadata metadata,HardState hardState,List<LogEntry> suffix)throws IOException {
        ready();var before=state().hardState();var target=new RaftState(hardState,suffix,Optional.of(metadata));
        if(!metadata.equals(incomingMetadata) || incomingImage==null)throw new IllegalArgumentException("Snapshot not fully staged");
        if(hardState.currentTerm()<before.currentTerm() || (hardState.currentTerm()==before.currentTerm() && before.votedFor().isPresent() && !hardState.votedFor().equals(before.votedFor()))
                || hardState.commitIndex()!=metadata.lastIncluded().index() || hardState.commitIndex()<=before.commitIndex())throw new IllegalArgumentException("Installation would change durable vote or regress committed history");
        try {
            incoming.close();incoming=null;
            publish(root.resolve("incoming.tmp"),metadata,incomingImage,target.hardState(),target.log());
            incomingMetadata=null;incomingImage=null;incomingOffset=0;
        } catch(IOException failure){failed=true;throw failure;}
    }

    /** Disk worker serializes reads and publication. Verify the full active digest at each transfer start. */
    public synchronized byte[] readChunk(SnapshotMetadata metadata,long offset)throws IOException {
        ready();if(!manifest.snapshot().equals(Optional.of(metadata)) || offset<0 || offset>=metadata.length())throw new IllegalArgumentException("Inactive snapshot or invalid offset");
        try {
            var path=snapshotPath(metadata);
            if(offset==0)verifyDigest(path,metadata);
            try(var channel=FileChannel.open(path,READ,LinkOption.NOFOLLOW_LINKS)) {
                if(channel.size()!=metadata.length())throw new IOException("Snapshot size changed");
                return readBytes(channel,offset,(int)Math.min(SnapshotMetadata.MAX_CHUNK_BYTES,metadata.length()-offset));
            }
        } catch(IOException failure){failed=true;throw failure;}
    }
    private void publish(Path temporary,SnapshotMetadata metadata,KvImage captured,HardState hardState,List<LogEntry> suffix)throws IOException {
        move(temporary,snapshotPath(metadata));observer.reached(Phase.SNAPSHOT_RENAMED);
        forceDirectory(root);observer.reached(Phase.SNAPSHOT_DIRECTORY_FORCED);
        var next=new StoreManifest("wal-"+UUID.randomUUID().toString().replace("-",""),Optional.of(metadata));
        var directory=Files.createDirectory(root.resolve(next.generation()));FileWal nextWal=null;
        try {
            nextWal=FileWal.create(directory,metadata.lastIncluded(),walMetrics);
            var records=new ArrayList<WalRecord>();records.add(new WalRecord.SetHardState(hardState.currentTerm(),hardState.votedFor()));
            for(var entry:suffix)records.add(new WalRecord.AppendEntry(entry.index(),entry.term(),WalRecord.EntryType.valueOf(entry.type().name()),entry.command()));
            records.add(new WalRecord.SetCommitIndex(hardState.commitIndex()));nextWal.persist(records);
            forceDirectory(root);observer.reached(Phase.WAL_PREPARED);
            writeManifest(next,true);
            var previous=wal;wal=nextWal;nextWal=null;manifest=next;image=captured;
            previous.close();observer.reached(Phase.OLD_GENERATION_CLOSED);
            cleanup();observer.reached(Phase.CLEANUP_FINISHED);
        } catch(IOException | RuntimeException | Error failure) {if(nextWal!=null)closeSuppressed(nextWal,failure);throw failure;}
    }
    private void writeManifest(StoreManifest next,boolean notify)throws IOException {
        try(var channel=FileChannel.open(root.resolve("state.manifest.tmp"),CREATE,TRUNCATE_EXISTING,WRITE,LinkOption.NOFOLLOW_LINKS)) {
            writeFully(channel,ByteBuffer.wrap(next.encode()),0);if(notify)observer.reached(Phase.MANIFEST_WRITTEN);
            channel.force(true);if(notify)observer.reached(Phase.MANIFEST_FORCED);
        }
        move(root.resolve("state.manifest.tmp"),root.resolve(MANIFEST));if(notify)observer.reached(Phase.MANIFEST_RENAMED);
        forceDirectory(root);if(notify)observer.reached(Phase.MANIFEST_DIRECTORY_FORCED);
    }
    private void cleanup()throws IOException {
        try(var children=Files.list(root)) {
            for(var path:children.toList()) {
                String name=path.getFileName().toString();
                if(name.matches("wal|wal-[a-f0-9]{32}") && !name.equals(manifest.generation()))deleteGeneration(path);
                else if(name.matches("snapshot-[a-f0-9]{64}\\.bin") && !manifest.snapshot().map(s->snapshotPath(s).equals(path)).orElse(false))Files.delete(path);
                else if(Set.of("snapshot.tmp","state.manifest.tmp","store.format.tmp").contains(name) || (name.equals("incoming.tmp") && incoming==null))Files.deleteIfExists(path);
            }
        }
        forceDirectory(root);
    }
    private void deleteGeneration(Path directory)throws IOException {
        requireDirectory(directory);
        try(var files=Files.list(directory)) {
            var paths=files.toList();
            for(var path:paths)if(!Set.of("writer.lock","checkpoint","checkpoint.tmp","wal-0000000000000001.log").contains(path.getFileName().toString()) || Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Unexpected file in obsolete WAL generation");
            for(var path:paths)Files.delete(path);
        }
        Files.delete(directory);
    }
    private void resetIncoming()throws IOException {
        if(incoming!=null){incoming.close();incoming=null;}
        Files.deleteIfExists(root.resolve("incoming.tmp"));incomingMetadata=null;incomingOffset=0;incomingImage=null;
    }
    private Path snapshotPath(SnapshotMetadata metadata){return root.resolve("snapshot-"+metadata.sha256()+".bin");}
    private boolean exists(String name){return Files.exists(root.resolve(name),LinkOption.NOFOLLOW_LINKS);}
    private void ready(){if(closed || failed)throw new IllegalStateException("Store closed or failed; reopen for authoritative state");}
    private static void requireDirectory(Path path)throws IOException {if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Missing or unsafe WAL directory");}
    private static SnapshotFormat.Decoded decode(Path path)throws IOException {
        try(var in=new BufferedInputStream(Files.newInputStream(path,READ,LinkOption.NOFOLLOW_LINKS),64*1024)){return SnapshotFormat.read(in);}
    }
    private static void verifyDigest(Path path,SnapshotMetadata metadata)throws IOException {
        try {
            var hash=MessageDigest.getInstance("SHA-256");long length=0;
            try(var in=Files.newInputStream(path,READ,LinkOption.NOFOLLOW_LINKS)) {
                var buffer=new byte[64*1024];int count;while((count=in.read(buffer))!=-1){length+=count;if(length>metadata.length())throw new IOException("Snapshot exceeds expected length");hash.update(buffer,0,count);}
            }
            if(length!=metadata.length() || !HexFormat.of().formatHex(hash.digest()).equals(metadata.sha256()))throw new IOException("Snapshot digest mismatch");
        } catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static byte[] readSmall(Path path,int limit)throws IOException {
        try(var channel=FileChannel.open(path,READ,LinkOption.NOFOLLOW_LINKS)) {
            long size=channel.size();if(size>limit)throw new IOException("Metadata exceeds size limit");return readBytes(channel,0,(int)size);
        }
    }
    private static byte[] readBytes(FileChannel channel,long position,int size)throws IOException {
        var bytes=ByteBuffer.allocate(size);int idle=0;
        while(bytes.hasRemaining()) {int n=channel.read(bytes,position+bytes.position());if(n<0)throw new EOFException();if(n==0 && ++idle>16)throw new IOException("Read made no progress");if(n>0)idle=0;}
        return bytes.array();
    }
    private static void writeFully(FileChannel channel,ByteBuffer bytes,long position)throws IOException {
        int idle=0;while(bytes.hasRemaining()){int n=channel.write(bytes,position+bytes.position());if(n==0 && ++idle>16)throw new IOException("Write made no progress");if(n>0)idle=0;}
    }
    private static void writeForced(Path path,byte[] bytes)throws IOException {
        try(var channel=FileChannel.open(path,CREATE,TRUNCATE_EXISTING,WRITE,LinkOption.NOFOLLOW_LINKS)){writeFully(channel,ByteBuffer.wrap(bytes),0);channel.force(true);}
    }
    private static void move(Path from,Path to)throws IOException {Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
    private static void forceDirectory(Path path)throws IOException {try(var channel=FileChannel.open(path,READ)){channel.force(true);}}
    private static void closeSuppressed(AutoCloseable resource,Throwable failure){try{resource.close();}catch(Exception close){failure.addSuppressed(close);}}
    @Override public synchronized void close()throws IOException {
        if(closed)return;closed=true;IOException failure=null;
        for(AutoCloseable resource:new AutoCloseable[]{incoming,wal,owner})if(resource!=null)try{resource.close();}catch(Exception close){if(failure==null)failure=new IOException("Store close failed",close);else failure.addSuppressed(close);}
        if(!owner.isOpen())JVM_OWNERS.remove(root);if(failure!=null)throw failure;
    }
}
