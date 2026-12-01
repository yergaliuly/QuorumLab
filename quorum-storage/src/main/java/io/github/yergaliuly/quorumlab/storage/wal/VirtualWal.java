package io.github.yergaliuly.quorumlab.storage.wal;

import io.github.yergaliuly.quorumlab.core.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

/**
 * Explicit byte-level durability model, not a filesystem emulator. Writes, WAL force and durable
 * checkpoint publication are separate actions; recovery decodes only the published prefix.
 * A driver owns scheduling, failures and completion delivery. This class never calls the core.
 */
public final class VirtualWal {
    private final WalCodec codec=new WalCodec();
    private final Optional<SnapshotMetadata> snapshot;
    private byte[] buffered,forced;
    private int checkpoint;
    private WalState recovered;
    private RaftState state;
    private Operation pending;
    private boolean failed;
    private static final class Operation {
        final OperationId id;
        final byte[] bytes;
        int written;
        Operation(OperationId id,byte[] bytes){this.id=id;this.bytes=bytes;}
    }
    public VirtualWal(RaftState initial) {
        Objects.requireNonNull(initial);snapshot=initial.snapshot();
        var records=new ArrayList<WalRecord>();records.add(new WalRecord.SetHardState(initial.hardState().currentTerm(),initial.hardState().votedFor()));
        for(var entry:initial.log())records.add(append(entry));records.add(new WalRecord.SetCommitIndex(initial.hardState().commitIndex()));
        recovered=WalState.initial(initial.base()).apply(records);state=asRaft(recovered);
        buffered=encode(records);forced=buffered.clone();checkpoint=forced.length;
    }
    public void begin(Effect.PersistBatch batch) {
        ready();Objects.requireNonNull(batch);if(pending!=null)throw new IllegalStateException("Virtual WAL operation already pending");
        var records=new ArrayList<WalRecord>();records.add(new WalRecord.SetHardState(batch.state().currentTerm(),batch.state().votedFor()));
        if(batch.truncateFromIndex()>0)records.add(new WalRecord.TruncateSuffix(batch.truncateFromIndex()));
        for(var entry:batch.entries())records.add(append(entry));records.add(new WalRecord.SetCommitIndex(batch.state().commitIndex()));
        recovered.apply(records); // Validate before changing even volatile bytes; never trust this result on recovery.
        pending=new Operation(batch.id(),encode(records));
    }
    /** Returns true when the complete batch has reached the volatile buffer. */
    public boolean write(OperationId id,int maximumBytes) {
        ready();if(maximumBytes<=0)throw new IllegalArgumentException("Positive write limit required");var operation=operation(id);
        int count=Math.min(maximumBytes,operation.bytes.length-operation.written),oldLength=buffered.length;
        var next=Arrays.copyOf(buffered,Math.addExact(oldLength,count));
        System.arraycopy(operation.bytes,operation.written,next,oldLength,count);buffered=next;operation.written+=count;
        return operation.written==operation.bytes.length;
    }
    /** A partial or full tail can be forced without becoming the published recovery boundary. */
    public void force(OperationId id){ready();operation(id);forced=buffered.clone();}
    public void publish(OperationId id)throws IOException {
        ready();var operation=operation(id);
        if(operation.written!=operation.bytes.length || forced.length!=buffered.length)throw new IllegalStateException("Publication requires a complete forced WAL batch");
        try {
            var next=decode(forced.length); // Decode actual bytes instead of returning begin()'s expected state.
            recovered=next;state=asRaft(next);checkpoint=forced.length;pending=null;
        } catch(IOException invalid){failed=true;throw invalid;}
    }
    /** Power-loss model: volatile buffer is lost; only the published forced prefix is authoritative. */
    public RaftState recover()throws IOException {
        try {
            var next=decode(checkpoint);recovered=next;state=asRaft(next);
            forced=Arrays.copyOf(forced,checkpoint);buffered=forced.clone();pending=null;failed=false;return state;
        } catch(IOException invalid){failed=true;throw invalid;}
    }
    public RaftState state(){ready();return state;}
    public long bufferedBytes(){return buffered.length;}
    public long forcedBytes(){return forced.length;}
    public long checkpointBytes(){return checkpoint;}
    /** Explicit corruption injection for recovery tests, never used by the live storage adapter. */
    public void corruptForcedByte(int offset,byte xor) {
        ready();if(offset<0 || offset>=forced.length || xor==0)throw new IllegalArgumentException("Invalid corruption offset/mask");forced[offset]^=xor;
    }
    private Operation operation(OperationId id) {
        if(pending==null || !pending.id.equals(id))throw new IllegalStateException("Stale or absent virtual WAL operation");return pending;
    }
    private void ready(){if(failed)throw new IllegalStateException("Virtual WAL failed; recover before use");}
    private byte[] encode(List<WalRecord> records){var bytes=new ByteArrayOutputStream();for(var record:records)bytes.writeBytes(codec.encode(record));return bytes.toByteArray();}
    private static WalRecord.AppendEntry append(LogEntry entry){return new WalRecord.AppendEntry(entry.index(),entry.term(),WalRecord.EntryType.valueOf(entry.type().name()),entry.command());}
    private RaftState asRaft(WalState wal){return snapshot.map(wal::toRaftState).orElseGet(wal::toRaftState);}
    private WalState decode(int end)throws IOException {
        if(end<0 || end>forced.length)throw new WalRecoveryException("Virtual checkpoint exceeds forced WAL");
        var input=ByteBuffer.wrap(forced,0,end);var builder=new WalState.Builder(WalState.initial(snapshot.map(SnapshotMetadata::lastIncluded).orElse(LogPosition.empty())));
        try {
            while(input.hasRemaining())builder.apply(codec.decode(input).orElseThrow(()->new WalRecoveryException("Partial frame in published virtual WAL prefix")));
            return builder.snapshot();
        } catch(WalFormatException | IllegalArgumentException invalid){throw new WalRecoveryException("Corrupt published virtual WAL prefix",invalid);}
    }
}
