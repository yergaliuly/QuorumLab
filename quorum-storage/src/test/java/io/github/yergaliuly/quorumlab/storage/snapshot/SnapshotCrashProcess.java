package io.github.yergaliuly.quorumlab.storage.snapshot;

import io.github.yergaliuly.quorumlab.core.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.nio.file.*;
import java.util.*;

/** Real child JVM halts without running finally/close; the host OS and page cache remain alive. */
public final class SnapshotCrashProcess {
    public static void main(String[] arguments)throws Exception {
        var root=Path.of(arguments[0]);
        if(arguments[1].equals("probeLock")) {
            try(var ignored=SnapshotStore.open(root)){Runtime.getRuntime().halt(75);}
            catch(java.io.IOException locked){Runtime.getRuntime().halt(74);}return;
        }
        var stop=SnapshotStore.Phase.valueOf(arguments[1]);
        try(var store=SnapshotStore.open(root,phase->{if(phase==stop)Runtime.getRuntime().halt(73);})) {
            var kv=new KvStateMachine(10,store.image());
            for(var entry:store.state().log())if(entry.index()<=store.state().hardState().commitIndex())kv.apply(entry);
            if(arguments[2].equals("save"))store.save(new LogPosition(3,2),kv.image());
            else {
                var bytes=Files.readAllBytes(root.getParent().resolve("transfer.bin"));
                var decoded=SnapshotFormat.read(new java.io.ByteArrayInputStream(bytes));
                store.stage(decoded.metadata(),0,bytes);
                store.installStaged(decoded.metadata(),new HardState(3,Optional.of(new NodeId("a")),3),List.of(new LogEntry(4,3,LogEntry.Type.NO_OP,new byte[0])));
            }
        }
        throw new AssertionError("Crash boundary not reached: "+stop);
    }
}
