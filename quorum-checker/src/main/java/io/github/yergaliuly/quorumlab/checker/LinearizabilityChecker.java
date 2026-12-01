package io.github.yergaliuly.quorumlab.checker;

import io.github.yergaliuly.quorumlab.kv.*;
import java.util.*;

/** Bounded exhaustive checker for short histories. No calls to production KvStateMachine or CommandCodec. */
public final class LinearizabilityChecker {
    public enum Verdict { LINEARIZABLE, VIOLATION, INCONCLUSIVE }
    public record Result(Verdict verdict,List<Long> order,long exploredStates) {
        public Result { order=List.copyOf(order); }
    }
    private record Cell(Bytes value,long revision,boolean deleted) { }
    private record Session(long seq,KvCommand command,KvResult response) { }
    private record Model(Map<String,Cell> cells,Map<UUID,Session> sessions,long revision) {
        Model { cells=Map.copyOf(cells); sessions=Map.copyOf(sessions); }
    }
    private record SearchKey(long used,Model model) { }
    private final int maxSessions;
    private final long stateBudget;
    public LinearizabilityChecker(int maxSessions,long stateBudget) {
        if(maxSessions<1 || stateBudget<1)throw new IllegalArgumentException("Positive limits required");
        this.maxSessions=maxSessions; this.stateBudget=stateBudget;
    }
    public Result check(List<HistoryOperation> history) {
        var operations=List.copyOf(history);
        if(operations.stream().map(HistoryOperation::id).distinct().count()!=operations.size())throw new IllegalArgumentException("Duplicate operation ID");
        if(operations.size()>18)return new Result(Verdict.INCONCLUSIVE,List.of(),0);
        return new Search(operations).run();
    }
    private final class Search {
        private final List<HistoryOperation> operations;
        private final long[] before;
        private final SortedSet<Long> observedRevisions=new TreeSet<>();
        private final Set<SearchKey> rejected=new HashSet<>();
        private final List<Long> order=new ArrayList<>();
        private long required,explored;
        private boolean exhausted;
        Search(List<HistoryOperation> operations) {
            this.operations=operations; before=new long[operations.size()];
            for(int i=0;i<operations.size();i++) {
                var operation=operations.get(i);
                if(operation.result().isPresent()) { required|=1L<<i; observedRevisions.add(operation.result().get().revision()); }
                observedRevisions.add(operation.command().expectedRevision());
                for(int j=0;j<operations.size();j++)if(i!=j && operations.get(j).completedAt().isPresent()
                        && operations.get(j).completedAt().getAsLong()<=operation.invokedAt())before[i]|=1L<<j;
            }
        }
        Result run() {
            boolean found=visit(0,new Model(Map.of(),Map.of(),0));
            return new Result(found?Verdict.LINEARIZABLE:exhausted?Verdict.INCONCLUSIVE:Verdict.VIOLATION,found?order:List.of(),explored);
        }
        boolean visit(long used,Model model) {
            if(explored>=stateBudget) { exhausted=true; return false; } explored++;
            if((used&required)==required)return true; // Remaining unknown operations may be omitted.
            var key=new SearchKey(used,model); if(rejected.contains(key))return false;
            for(int i=0;i<operations.size();i++) {
                long bit=1L<<i; if((used&bit)!=0 || (before[i]&used)!=before[i])continue;
                for(Model next:successors(model,operations.get(i))) {
                    order.add(operations.get(i).id());
                    if(visit(used|bit,next))return true;
                    order.removeLast(); if(exhausted)return false;
                }
            }
            rejected.add(key); return false;
        }
        List<Model> successors(Model model,HistoryOperation operation) {
            KvCommand command=operation.command(); Cell cell=model.cells().get(command.key()); long revision=cell==null?0:cell.revision();
            if(command.operation()==KvCommand.Operation.GET) {
                var response=cell==null || cell.deleted()?KvResult.of(KvResult.Code.KEY_NOT_FOUND,revision)
                        :new KvResult(KvResult.Code.OK,Optional.of(cell.value()),revision);
                return matching(operation,response)?List.of(model):List.of();
            }
            var request=command.request().orElseThrow(); var session=model.sessions().get(request.clientId());
            KvResult immediate=null;
            if(session!=null) {
                if(request.sequence()<session.seq())immediate=KvResult.of(KvResult.Code.STALE_SEQUENCE,0);
                else if(request.sequence()==session.seq())immediate=command.equals(session.command())?session.response():KvResult.of(KvResult.Code.REQUEST_CONFLICT,0);
                else if(request.sequence()-session.seq()!=1)immediate=KvResult.of(KvResult.Code.OUT_OF_ORDER,0);
            } else if(request.sequence()!=1)immediate=KvResult.of(KvResult.Code.OUT_OF_ORDER,0);
            else if(model.sessions().size()>=maxSessions)immediate=KvResult.of(KvResult.Code.SESSION_LIMIT,0);
            if(immediate!=null)return matching(operation,immediate)?List.of(model):List.of();

            KvResult unchanged=null;
            if(command.operation()==KvCommand.Operation.CAS && command.expectedRevision()!=revision)unchanged=KvResult.of(KvResult.Code.CAS_MISMATCH,revision);
            else if(command.operation()==KvCommand.Operation.DELETE && (cell==null || cell.deleted()))unchanged=KvResult.of(KvResult.Code.KEY_NOT_FOUND,revision);
            if(unchanged!=null) {
                if(!matching(operation,unchanged))return List.of();
                return List.of(withSession(model,command,unchanged,model.cells(),model.revision()));
            }
            var candidates=new TreeSet<Long>();
            if(operation.result().isPresent())candidates.add(operation.result().get().revision());
            else {
                candidates.addAll(observedRevisions);
                if(model.revision()<Long.MAX_VALUE)candidates.add(model.revision()+1);
            }
            var successors=new ArrayList<Model>();
            for(long nextRevision:candidates) {
                if(nextRevision<=model.revision())continue;
                KvResult response=KvResult.of(KvResult.Code.OK,nextRevision);
                if(!matching(operation,response))continue;
                var cells=new HashMap<>(model.cells()); boolean deleted=command.operation()==KvCommand.Operation.DELETE;
                cells.put(command.key(),new Cell(deleted?Bytes.empty():command.value(),nextRevision,deleted));
                successors.add(withSession(model,command,response,cells,nextRevision));
            }
            return successors;
        }
        private Model withSession(Model model,KvCommand command,KvResult response,Map<String,Cell> cells,long revision) {
            var sessions=new HashMap<>(model.sessions()); var request=command.request().orElseThrow();
            sessions.put(request.clientId(),new Session(request.sequence(),command,response)); return new Model(cells,sessions,revision);
        }
        private boolean matching(HistoryOperation operation,KvResult expected) { return operation.result().isEmpty() || operation.result().get().equals(expected); }
    }
}
