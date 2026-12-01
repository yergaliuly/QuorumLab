package io.github.yergaliuly.quorumlab.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.yergaliuly.quorumlab.core.RaftNodeTest.*;

class SnapshotCoreTest {
    static SnapshotMetadata snapshot(long index,long term){return new SnapshotMetadata(new LogPosition(index,term),100,"a".repeat(64));}
    static LogEntry entry(long index,long term){return new LogEntry(index,term,LogEntry.Type.NO_OP,new byte[0]);}
    static RaftNode node(long commit,LogEntry... suffix) {
        return new RaftNode(config(1),new RaftState(new HardState(4,Optional.empty(),commit),List.of(suffix),Optional.of(snapshot(100,3))),(a,b)->a);
    }
    static RaftRpc.AppendEntries append(long prev,long prevTerm,long commit,LogEntry... entries) {
        return new RaftRpc.AppendEntries(4,new OperationId(9,1),prev,prevTerm,List.of(entries),commit);
    }
    @Test void restoredImageIsAlreadyAppliedAndOnlyCommittedSuffixIsReplayed() {
        var node=node(101,entry(101,4),entry(102,4));
        var apply=one(node.step(new RaftEvent.Start()),Effect.ApplyCommittedEntries.class);
        assertEquals(100,node.status().lastApplied());assertEquals(List.of(entry(101,4)),apply.entries());
        node.step(new RaftEvent.ApplyCompleted(apply.id()));assertEquals(101,node.status().lastApplied());
    }
    @Test void appendAtSnapshotBoundaryPersistsGlobalIndexesAndKeepsDescriptor() {
        var node=node(100);node.step(new RaftEvent.Start());var request=append(100,3,101,entry(101,4));
        var write=one(node.step(rpc(B,request)),Effect.PersistBatch.class);assertEquals(List.of(entry(101,4)),write.entries());
        var saved=complete(node,write);assertEquals(Optional.of(snapshot(100,3)),node.durableState().snapshot());
        assertEquals(101,((RaftRpc.AppendResponse)one(saved,Effect.SendRpc.class).rpc()).matchIndex());
        assertEquals(List.of(entry(101,4)),one(saved,Effect.ApplyCommittedEntries.class).entries());
    }
    @Test void repairsOnlyUncommittedSuffixUsingGlobalTruncationIndex() {
        var node=node(100,entry(101,3),entry(102,3));node.step(new RaftEvent.Start());
        var write=one(node.step(rpc(B,append(100,3,101,entry(101,4)))),Effect.PersistBatch.class);
        assertEquals(101,write.truncateFromIndex());assertEquals(List.of(entry(101,4)),node.log());
        complete(node,write);assertEquals(100,node.durableState().base().index());assertEquals(101,node.durableState().lastLogIndex());
    }
    @Test void electionAndNewLeaderNoopUseGlobalLastLogPosition() {
        var node=node(100,entry(101,4));var timer=one(node.step(new RaftEvent.Start()),Effect.ScheduleTimer.class);
        var refused=one(node.step(rpc(B,new RaftRpc.RequestVote(4,1,4))),Effect.SendRpc.class);
        assertEquals(new RaftRpc.VoteResponse(4,false),refused.rpc());
        var requests=complete(node,one(node.step(fire(timer)),Effect.PersistBatch.class));
        assertTrue(sends(requests).stream().allMatch(e->e.rpc().equals(new RaftRpc.RequestVote(5,101,4))));
        var elected=node.step(rpc(B,new RaftRpc.VoteResponse(5,true)));var write=one(elected,Effect.PersistBatch.class);
        assertEquals(List.of(entry(102,5)),write.entries());var replication=complete(node,write);
        assertTrue(sends(replication).stream().allMatch(e->((RaftRpc.AppendEntries)e.rpc()).prevLogIndex()==101));
        assertEquals(new Effect.ProposalQueued(103,5),one(node.step(new RaftEvent.Propose(new byte[]{1})),Effect.ProposalQueued.class));
    }
    @Test void appendBeforeCompactedBoundaryGivesHintWithoutInventingAMatch() {
        var node=node(100);node.step(new RaftEvent.Start());
        var response=(RaftRpc.AppendResponse)one(node.step(rpc(B,append(50,2,50))),Effect.SendRpc.class).rpc();
        assertFalse(response.success());assertEquals(0,response.matchIndex());assertEquals(101,response.nextIndexHint());
        assertEquals(RaftNode.Role.FOLLOWER,node.status().role());
    }
    @Test void localPublicationWaitsForApplyAndBlocksWritesUntilDurableCompletion() {
        var node=node(101,entry(101,4));var apply=one(node.step(new RaftEvent.Start()),Effect.ApplyCommittedEntries.class);
        assertTrue(node.step(new RaftEvent.RequestSnapshot()).isEmpty());
        node.step(new RaftEvent.ApplyCompleted(apply.id()));var save=one(node.step(new RaftEvent.RequestSnapshot()),Effect.CreateSnapshot.class);
        assertEquals(new LogPosition(101,4),save.included());
        assertTrue(node.step(rpc(B,append(101,4,102,entry(102,4)))).stream().noneMatch(Effect.PersistBatch.class::isInstance));
        assertEquals(100,node.durableState().base().index());
        assertTrue(node.step(new RaftEvent.SnapshotCreated(new OperationId(99,1),snapshot(101,4))).isEmpty());
        node.step(new RaftEvent.SnapshotCreated(save.id(),snapshot(101,4)));
        assertEquals(101,node.durableState().base().index());assertEquals(101,node.status().lastApplied());assertTrue(node.log().isEmpty());
    }
    @Test void higherTermDuringLocalPublicationIsPersistedAfterTheSnapshot() {
        var node=node(101,entry(101,4));var apply=one(node.step(new RaftEvent.Start()),Effect.ApplyCommittedEntries.class);node.step(new RaftEvent.ApplyCompleted(apply.id()));
        var save=one(node.step(new RaftEvent.RequestSnapshot()),Effect.CreateSnapshot.class);
        var higher=node.step(rpc(B,new RaftRpc.RequestVote(5,101,4)));noSends(higher);
        assertTrue(higher.stream().noneMatch(Effect.PersistBatch.class::isInstance));
        var write=one(node.step(new RaftEvent.SnapshotCreated(save.id(),snapshot(101,4))),Effect.PersistBatch.class);
        assertEquals(5,write.state().currentTerm());assertEquals(101,node.durableState().base().index());
        assertEquals(new RaftRpc.VoteResponse(5,true),one(complete(node,write),Effect.SendRpc.class).rpc());
    }
    static RaftRpc.InstallSnapshot install(long term,long sequence,SnapshotMetadata metadata,long offset,int bytes) {
        return new RaftRpc.InstallSnapshot(term,new OperationId(9,sequence),SnapshotChunk.of(metadata,offset,new byte[bytes]));
    }
    @Test void followerStagesChunksButOnlyAcknowledgesInstallationAfterDurableRestore() {
        var node=node(100,entry(101,4),entry(102,4));node.step(new RaftEvent.Start());var metadata=snapshot(101,4);
        var first=install(4,1,metadata,0,50);var stage=one(node.step(rpc(B,first)),Effect.StageSnapshotChunk.class);
        var receipt=(RaftRpc.SnapshotResponse)one(node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,50,false)),Effect.SendRpc.class).rpc();
        assertTrue(receipt.accepted());assertFalse(receipt.installed());assertEquals(100,node.status().lastApplied());
        var last=install(4,2,metadata,50,50);stage=one(node.step(rpc(B,last)),Effect.StageSnapshotChunk.class);
        var effects=node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,100,true));noSends(effects);
        var publish=one(effects,Effect.InstallSnapshot.class);assertEquals(List.of(entry(102,4)),publish.state().log());
        assertEquals(100,node.durableState().base().index());assertEquals(100,node.status().lastApplied());
        var done=node.step(new RaftEvent.SnapshotInstalled(publish.id()));
        var ack=(RaftRpc.SnapshotResponse)one(done,Effect.SendRpc.class).rpc();assertTrue(ack.installed());assertEquals(100,ack.nextOffset());
        assertEquals(101,node.status().lastApplied());assertEquals(101,node.durableState().hardState().commitIndex());
    }
    @Test void conflictingUncommittedSuffixIsDiscardedAndStaleSnapshotCannotRollBack() {
        var node=node(100,entry(101,3),entry(102,3));node.step(new RaftEvent.Start());
        var stage=one(node.step(rpc(B,install(4,1,snapshot(101,4),0,100))),Effect.StageSnapshotChunk.class);
        var publish=one(node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,100,true)),Effect.InstallSnapshot.class);assertTrue(publish.state().log().isEmpty());
        node.step(new RaftEvent.SnapshotInstalled(publish.id()));
        var stale=node.step(rpc(B,install(4,2,snapshot(99,2),0,100)));
        assertTrue(((RaftRpc.SnapshotResponse)one(stale,Effect.SendRpc.class).rpc()).installed());
        assertEquals(101,node.status().lastApplied());assertTrue(stale.stream().noneMatch(Effect.StageSnapshotChunk.class::isInstance));
    }
    @Test void higherTermDuringInstallCancelsOldReplyButKeepsInstalledState() {
        var node=node(100);node.step(new RaftEvent.Start());
        var stage=one(node.step(rpc(B,install(4,1,snapshot(101,4),0,100))),Effect.StageSnapshotChunk.class);
        var publish=one(node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,100,true)),Effect.InstallSnapshot.class);
        noSends(node.step(rpc(C,new RaftRpc.RequestVote(5,102,4))));
        var effects=node.step(new RaftEvent.SnapshotInstalled(publish.id()));noSends(effects);
        assertEquals(101,node.status().lastApplied());var write=one(effects,Effect.PersistBatch.class);assertEquals(5,write.state().currentTerm());assertEquals(101,write.state().commitIndex());
        assertTrue(sends(complete(node,write)).stream().noneMatch(e->e.rpc() instanceof RaftRpc.SnapshotResponse));
    }
    @Test void invalidChunkChecksumDoesNoIoAndMatchingStorageFailureStopsNode() {
        var node=node(100);node.step(new RaftEvent.Start());var good=install(4,1,snapshot(101,4),0,100);
        var bad=new RaftRpc.InstallSnapshot(4,good.requestId(),new SnapshotChunk(good.chunk().metadata(),0,new byte[100],good.chunk().crc32c()^1));
        var refused=node.step(rpc(B,bad));assertTrue(refused.stream().noneMatch(Effect.StageSnapshotChunk.class::isInstance));
        assertFalse(((RaftRpc.SnapshotResponse)one(refused,Effect.SendRpc.class).rpc()).accepted());
        var stage=one(node.step(rpc(B,good)),Effect.StageSnapshotChunk.class);
        assertTrue(node.step(new RaftEvent.SnapshotFailed(new OperationId(99,1),"stale")).isEmpty());
        noSends(node.step(new RaftEvent.SnapshotFailed(stage.id(),"ENOSPC")));assertEquals(RaftNode.Role.FAILED,node.status().role());
    }
    @Test void leaderReadsSnapshotAfterBacktrackingAndAdvancesMatchOnlyOnFinalAck() {
        var node=node(100);var timer=one(node.step(new RaftEvent.Start()),Effect.ScheduleTimer.class);
        complete(node,one(node.step(fire(timer)),Effect.PersistBatch.class));var elected=node.step(rpc(B,new RaftRpc.VoteResponse(5,true)));
        var heartbeat=one(elected,Effect.ScheduleTimer.class);var messages=complete(node,one(elected,Effect.PersistBatch.class));
        var request=(RaftRpc.AppendEntries)sends(messages).stream().filter(e->e.to().equals(B)).findFirst().orElseThrow().rpc();
        var read=one(node.step(rpc(B,new RaftRpc.AppendResponse(5,request.requestId(),false,0))),Effect.ReadSnapshotChunk.class);
        assertEquals(0,node.status().progress().get(B).matchIndex());
        var sent=node.step(new RaftEvent.SnapshotChunkRead(read.id(),SnapshotChunk.of(read.metadata(),0,new byte[50])));
        var chunk=(RaftRpc.InstallSnapshot)one(sent,Effect.SendRpc.class).rpc();
        assertTrue(sends(node.step(fire(heartbeat))).stream().anyMatch(e->e.to().equals(B) && e.rpc().equals(chunk)));
        var second=one(node.step(rpc(B,new RaftRpc.SnapshotResponse(5,chunk.requestId(),true,50,false))),Effect.ReadSnapshotChunk.class);
        assertEquals(50,second.offset());assertEquals(0,node.status().progress().get(B).matchIndex());
        var lastChunk=(RaftRpc.InstallSnapshot)one(node.step(new RaftEvent.SnapshotChunkRead(second.id(),SnapshotChunk.of(second.metadata(),50,new byte[50]))),Effect.SendRpc.class).rpc();
        node.step(rpc(B,new RaftRpc.SnapshotResponse(5,lastChunk.requestId(),true,100,true)));
        assertEquals(100,node.status().progress().get(B).matchIndex());assertEquals(101,node.status().progress().get(B).nextIndex());
    }
    @Test void voteFreshnessWaitsForInstallingPrefixInsteadOfUsingOldInMemoryLog() {
        var node=node(100);node.step(new RaftEvent.Start());
        var stage=one(node.step(rpc(B,install(4,1,snapshot(101,4),0,100))),Effect.StageSnapshotChunk.class);
        var publish=one(node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,100,true)),Effect.InstallSnapshot.class);
        var candidate=new RaftRpc.RequestVote(5,100,4);noSends(node.step(rpc(C,candidate)));
        assertTrue(node.status().hardState().votedFor().isEmpty(),"Cannot vote using a prefix being replaced");
        var term=one(node.step(new RaftEvent.SnapshotInstalled(publish.id())),Effect.PersistBatch.class);
        assertTrue(term.state().votedFor().isEmpty());noSends(complete(node,term));
        assertEquals(new RaftRpc.VoteResponse(5,false),one(node.step(rpc(C,candidate)),Effect.SendRpc.class).rpc());
    }
    @Test void installationRestoreFailureReleasesNoFinalAcknowledgement() {
        var node=node(100);node.step(new RaftEvent.Start());
        var stage=one(node.step(rpc(B,install(4,1,snapshot(101,4),0,100))),Effect.StageSnapshotChunk.class);
        var publish=one(node.step(new RaftEvent.SnapshotChunkStaged(stage.id(),true,100,true)),Effect.InstallSnapshot.class);
        noSends(node.step(new RaftEvent.SnapshotFailed(publish.id(),"Restore rejected image")));
        assertEquals(RaftNode.Role.FAILED,node.status().role());assertEquals(100,node.status().lastApplied());
        assertTrue(node.step(new RaftEvent.SnapshotInstalled(publish.id())).isEmpty());
    }
    @Test void newCheckpointCancelsOldReadsAndTheirLateFailures() {
        var node=node(100);var timer=one(node.step(new RaftEvent.Start()),Effect.ScheduleTimer.class);
        complete(node,one(node.step(fire(timer)),Effect.PersistBatch.class));var elected=node.step(rpc(B,new RaftRpc.VoteResponse(5,true)));
        var messages=complete(node,one(elected,Effect.PersistBatch.class));
        var b=(RaftRpc.AppendEntries)sends(messages).stream().filter(e->e.to().equals(B)).findFirst().orElseThrow().rpc();
        var c=(RaftRpc.AppendEntries)sends(messages).stream().filter(e->e.to().equals(C)).findFirst().orElseThrow().rpc();
        var oldRead=one(node.step(rpc(B,new RaftRpc.AppendResponse(5,b.requestId(),false,0))),Effect.ReadSnapshotChunk.class);
        var committed=complete(node,one(node.step(rpc(C,new RaftRpc.AppendResponse(5,c.requestId(),true,101))),Effect.PersistBatch.class));
        node.step(new RaftEvent.ApplyCompleted(one(committed,Effect.ApplyCommittedEntries.class).id()));
        var save=one(node.step(new RaftEvent.RequestSnapshot()),Effect.CreateSnapshot.class);
        var next=node.step(new RaftEvent.SnapshotCreated(save.id(),snapshot(101,5)));
        assertFalse(next.stream().filter(Effect.ReadSnapshotChunk.class::isInstance).map(Effect.ReadSnapshotChunk.class::cast).anyMatch(r->r.id().equals(oldRead.id())));
        assertTrue(node.step(new RaftEvent.SnapshotChunkRead(oldRead.id(),SnapshotChunk.of(oldRead.metadata(),0,new byte[100]))).isEmpty());
        assertTrue(node.step(new RaftEvent.SnapshotFailed(oldRead.id(),"Old file removed")).isEmpty());
        assertEquals(RaftNode.Role.LEADER,node.status().role());assertEquals(101,node.durableState().base().index());
    }
    @Test void chunkOwnsBytesAndRejectsInvalidBoundariesWithoutTrustingChecksum() {
        var bytes=new byte[]{7,8};var metadata=new SnapshotMetadata(new LogPosition(10,2),2,"a".repeat(64));var chunk=SnapshotChunk.of(metadata,0,bytes);
        bytes[0]=0;chunk.bytes()[0]=0;assertArrayEquals(new byte[]{7,8},chunk.bytes());assertTrue(chunk.validChecksum());assertTrue(chunk.last());
        assertThrows(IllegalArgumentException.class,()->SnapshotChunk.of(metadata,1,new byte[2]));
        assertThrows(IllegalArgumentException.class,()->SnapshotChunk.of(metadata,0,new byte[0]));
        assertThrows(IllegalArgumentException.class,()->new RaftRpc.SnapshotResponse(1,new OperationId(1,1),false,0,true));
        assertThrows(IllegalArgumentException.class,()->new RaftRpc.AppendResponse(1,new OperationId(1,1),true,10,11));
    }
}
