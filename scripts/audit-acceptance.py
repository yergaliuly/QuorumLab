from pathlib import Path
import json, sys, xml.etree.ElementTree as E
if len(sys.argv)!=3:
    raise SystemExit('Usage: python3 scripts/audit-acceptance.py VERIFIED_SOURCE NEW_OUTPUT_JSON')
unit=docker=Path(sys.argv[1]).resolve(strict=True)
definitions={
'T-01':('test','RaftSimulationTest','electsOneStableLeaderAndHeartbeatsPreventFurtherTerms'),
'T-02':('test','RaftSimulationTest','splitSelfVotesResolveInLaterTermAfterNetworkHeals'),
'T-03':('test','ProcessClusterTest','threeJvmsKeepCommittedDataAcrossLeaderKillMajorityLossAndCompleteRestart'),
'T-04':('dockerTest','NetworkFaultIntegrationTest','minorityCannotConfirmReadsOrWritesAndOldSuffixIsRepaired'),
'T-05':('test','KvSimulationTest','twoUnavailableVotersCannotYieldSuccessfulMutationOrRead'),
'T-06':('test','ChaosRegressionTest','savedFullTraceReplaysExactlyOnThisBuild'),
'T-07':('dockerTest','NetworkFaultIntegrationTest','minorityCannotConfirmReadsOrWritesAndOldSuffixIsRepaired'),
'T-08':('test','ReplicationSimulationTest','figure8OldTermMajorityIsNotCommitAndCanBeReplaced'),
'T-09':('dockerTest','NetworkFaultIntegrationTest','lostCasResponseAndLeaderCrashStillReturnOriginalCachedSuccess'),
'T-10':('test','KvSimulationTest','lostCasMismatchResponseDoesNotExecuteCasAgain'),
'T-11':('dockerTest','NetworkFaultIntegrationTest','minorityCannotConfirmReadsOrWritesAndOldSuffixIsRepaired'),
'T-12':('test','FileWalLinuxTest','truncatesUncheckpointedTailButFailsOnCorruptionOfLastDurableRecord'),
'T-13':('test','FileWalTest','corruptionAnywhereInDurablePrefixFailsClosed'),
'T-14':('test','SnapshotCrashTest','processHaltDuring'),
'T-15':('dockerTest','NetworkFaultIntegrationTest','directedLossAndDelayRecoverThenLaggingNodeInstallsSnapshotAndAllRestart'),
'T-16':('test','ChaosRegressionTest','savedFullTraceReplaysExactlyOnThisBuild'),
'T-17':('dockerTest','DiskFullIntegrationTest','realEnospcFailsClosedAndHealthyMajorityContinues'),
'T-18':('test','ProcessClusterTest','threeJvmsKeepCommittedDataAcrossLeaderKillMajorityLossAndCompleteRestart'),
}
rows=[]
for scenario,(task,suite,method) in definitions.items():
    root=docker if task=='dockerTest' else unit
    reports=list(root.glob(f'*/build/test-results/{task}/TEST-*.{suite}.xml'))
    assert len(reports)==1,(scenario,reports)
    source_files=list(root.glob(f'*/src/test/java/**/{suite}.java'))
    assert len(source_files)==1 and method in source_files[0].read_text(),(scenario,'Missing source method')
    document=E.parse(reports[0]).getroot()
    cases=[c for c in document.findall('testcase') if c.get('name').startswith(method)]
    selection='method name'
    if not cases:
        # Gradle XML contains only display names like "[1] BUFFERED" for parameterized invocations.
        # Retain the entire passed suite, and explicitly preserve the source-method mapping separately.
        cases=document.findall('testcase')
        selection='whole passed suite; parameterized XML display names omit source method'
    assert cases,(scenario,method)
    assert all(not any(c.find(f) is not None for f in ('failure','error','skipped')) for c in cases),scenario
    row={'scenario':scenario,'snapshot':root.parent.name,'task':task,'suite':suite,'sourceMethod':method,'selection':selection,'passedInvocations':[c.get('name') for c in cases]}
    if scenario=='T-06':
        row['scope']='Saved seeds4/5 isolate the leader, wait for BUFFERED/FORCED before publication, crash, require UNKNOWN, restart/heal, then read. All ten exact replay invocations included below.'
        for seed,condition in [(4,'BUFFERED'),(5,'FORCED')]:
            saved=root/'quorum-simulator/src/test/resources/regressions'/f'seed-{seed}'
            assert condition in (saved/'scenario.json').read_text() and 'UNKNOWN' in (saved/'scenario.json').read_text()
    if scenario=='T-17':row['scope']='Actual2MiBtmpfs ENOSPC error handling; no tmpfs durability claim.'
    if scenario=='T-14':row['scope']='Whole suite includes20 actual process-halt cases (11 local creation +9 installation),11 injected I/O failures and1 ownership-lock case;32 is not a process-halt count.'
    rows.append(row)
output=Path(sys.argv[2])
assert not output.exists(), 'New output required'
output.write_text(json.dumps({'schema':1,'scope':'Executed T01-T18 evidence from one verified Linux source; benchmark, coverage and remote CI have separate gates','scenarios':rows},indent=2)+'\n')
print([(r['scenario'],len(r['passedInvocations'])) for r in rows])
