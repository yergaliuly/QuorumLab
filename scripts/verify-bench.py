#!/usr/bin/env python3
"""Independently recompute Java reports from raw CSV/history/metrics and verify artifact digests. Stdlib only."""
import base64
import csv
import hashlib
import json
import math
from pathlib import Path
import sys

def require(condition, message):
    if not condition:
        raise ValueError(message)

def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def same(actual, expected, field):
    require(actual == expected, f'{field}: reported {actual}, raw {expected}')

def quantile(values, fraction):
    return sorted(values)[math.ceil(fraction * len(values)) - 1] if values else -1

def matrix_names():
    return [f'c{c}-v{v}-r{r}-{f}' for c in (1,8,32,64) for v in (128,1024,65536)
            for r in (0,50,95) for f in ('none','leader-failure')]

def expected_names(mode):
    if mode == 'full':
        return matrix_names()
    if mode.startswith('full-from-'):
        offset = int(mode[len('full-from-'):])
        require(0 <= offset < 72, 'Invalid matrix offset')
        return matrix_names()[offset:]
    return {'smoke':['c8-v128-r50-none'], 'fault-smoke':['c8-v128-r50-leader-failure'],
            'target':['c32-v1024-r0-none']}[mode]

def verify(directory, allow_incomplete=False):
    directory = directory.resolve(strict=True)
    for line in (directory / 'artifacts.sha256').read_text().splitlines():
        expected, relative = line.split('  ', 1)
        path = (directory / relative).resolve(strict=True)
        require(path.is_relative_to(directory), 'Artifact escapes run directory')
        same(digest(path), expected, relative + ' SHA256')
    summary = json.loads((directory / 'summary.json').read_text())
    aggregate = not (directory/'manifest.json').exists() and 'provenance' in summary
    if aggregate:
        require(not allow_incomplete, 'An aggregate is verified only after full completion')
        manifest = {'options':dict(summary['workload'],matrix='full')}
        require(len(summary['provenance'])>0 and len(summary['checkerSha256'])==64,'Aggregate provenance missing')
    else:
        manifest = json.loads((directory / 'manifest.json').read_text())
    require(summary['status'] == 'COMPLETE' or
            (allow_incomplete and summary['status'] == 'INCOMPLETE' and summary['failure']), 'Unaccepted campaign status')
    if summary['status'] == 'COMPLETE':
        same(summary['executed'], summary['requested'], 'executed cells')
    same(len(summary['results']), summary['executed'], 'actual result rows')
    expected = expected_names(manifest['options']['matrix'])
    same(summary['requested'], len(expected), 'requested matrix size')
    require(0 < summary['executed'] <= len(expected), 'Invalid executed count')
    if not aggregate:
        same(digest(directory / 'source.sha256'), manifest['sourceManifestSha256'], 'source manifest')
    else:
        for i, source in enumerate(summary['provenance']):
            same(digest(directory/'provenance'/str(i)/'source.sha256'),source['sourceManifestSha256'],'fragment source manifest')
    seen = set()
    total = 0
    for result in summary['results']:
        config = result['config']
        for field, option in [('warmupMillis','warmup-ms'),('durationMillis','duration-ms'),('seed','seed')]:
            same(config[field], int(manifest['options'][option]), 'manifest/cell ' + field)
        name = f"c{config['concurrency']}-v{config['valueBytes']}-r{config['readPercent']}-" + ('leader-failure' if config['leaderFailure'] else 'none')
        require(name not in seen, 'Duplicate matrix cell'); seen.add(name)
        root = directory / name
        original = {k:v for k,v in result.items() if k not in ('sourceFragment','rechecked')} if aggregate else result
        same(json.loads((root / 'report.json').read_text()), original, name + ' campaign/cell report')
        with (root / 'operations.csv').open(newline='') as source:
            rows = list(csv.DictReader(source))
        for row in rows:
            for field in ('id','client','startedNanos','endedNanos','latencyNanos','attempts','revision'):
                row[field] = int(row[field])
            same(row['latencyNanos'], row['endedNanos'] - row['startedNanos'], 'raw latency')
            require(row['attempts'] > 0, 'A sampled operation must have a real HTTP attempt')
        require(len({r['id'] for r in rows}) == len(rows), 'Duplicate operation row')
        start, end = result['windowStartNanos'], result['windowEndNanos']
        same(end - start, config['durationMillis'] * 1_000_000, 'measured window')
        measured = [r for r in rows if r['phase'] == 'MEASURE' and start <= r['startedNanos'] < end]
        successes = [r for r in measured if r['outcome'] == 'OK']
        within = [r for r in successes if r['endedNanos'] < end]
        report = result['throughputAndLatency']
        reads = sum(r['operation'] == 'GET' for r in within)
        writes = len(within) - reads
        for field, count in [('reads', reads), ('writes', writes), ('drainedSuccesses',len(successes)-len(within)),
                             ('unknown',sum(r['outcome']=='UNKNOWN' for r in measured)),
                             ('rejected',sum(r['outcome']=='REJECTED' for r in measured)),
                             ('retries',sum(r['attempts']-1 for r in measured))]:
            same(report[field], count, name + ' ' + field)
        for field,count in [('readsPerSecond',reads),('writesPerSecond',writes)]:
            require(math.isclose(report[field],count * 1e9/(end-start),rel_tol=1e-12,abs_tol=1e-12), 'Invalid throughput')
        latencies = [r['latencyNanos'] for r in successes]
        for field,p in [('medianNanos',.5),('p95Nanos',.95),('p99Nanos',.99)]:
            same(report[field],quantile(latencies,p),name+' '+field)
        history_path = root / result['historyPath']
        history = json.loads(history_path.read_text())
        same(len(history['operations']),len(rows),'history/raw operations')
        operations = {op['id']:op for op in history['operations']}
        for row in rows:
            operation = operations[row['id']]
            require(0 <= row['client'] < config['concurrency'],'Unexpected client number')
            same(operation['command']['operation'],row['operation'],'recorded operation kind')
            require(operation['command']['key'] in {f'key-{i}' for i in range(16)},'Unexpected workload key')
            if row['operation']=='PUT':
                same(len(base64.b64decode(operation['command']['valueBase64'],validate=True)),config['valueBytes'],'actual workload payload bytes')
            if row['outcome']=='UNKNOWN':
                require(operation['return'] is None and operation['result'] is None,'Unknown outcome must stay open')
            else:
                same(operation['result']['code'],row['code'],'result code')
                same(operation['result']['revision'],row['revision'],'result revision')
        external = result['externalChecker']
        same(external['verdict'],'Ok','external checker')
        same(external['operations'],len(rows),'external operation count')
        same(external['historySha256'],digest(history_path),'checked history digest')
        if aggregate:
            same(result['rechecked'],json.loads((root/'rechecked.json').read_text()),'saved recheck report')
            same(result['rechecked']['verdict'],'Ok','aggregate recheck verdict')
            same(result['rechecked']['historySha256'],digest(history_path),'rechecked raw history')
            same(result['rechecked']['operations'],len(rows),'rechecked count')
        observations = [json.loads(line) for line in (root/'metrics.jsonl').read_text().splitlines()]
        totals = {'cpuNanos':0, 'walWrittenBytes':0, 'rpcSentPayloadBytes':0, 'sumMaxRssBytes':0, 'maxQueueDepth':0}
        histograms = {field:[0]*64 for field in ('walFileForce','walDirectoryForce','walPersist')}
        for node in range(3):
            observed = [r for r in observations if r['node']==node and r['status'] is not None and r['nanoTime']<=end]
            if not observed:
                continue
            before = [r for r in observed if r['nanoTime']<=start]
            first, last = (before[-1] if before else observed[0])['status'], observed[-1]['status']
            totals['cpuNanos'] += last['process']['cpuNanos']-first['process']['cpuNanos']
            totals['walWrittenBytes'] += last['walIo']['writtenBytes']-first['walIo']['writtenBytes']
            totals['rpcSentPayloadBytes'] += last['rpcSentPayloadBytes']-first['rpcSentPayloadBytes']
            in_window = [r['status'] for r in observed if r['nanoTime']>=start]
            totals['sumMaxRssBytes'] += max([r['process']['rssBytes'] for r in in_window]+[0])
            totals['maxQueueDepth'] = max([totals['maxQueueDepth']]+[r['queueDepth'] for r in in_window])
            for field, a, b in [('walFileForce',first['walIo']['fileForce'],last['walIo']['fileForce']),
                                ('walDirectoryForce',first['walIo']['directoryForce'],last['walIo']['directoryForce']),
                                ('walPersist',first['walPersistLatency'],last['walPersistLatency'])]:
                for i in range(64):
                    delta = b['buckets'][i]-a['buckets'][i]
                    require(delta>=0,'Metric reset')
                    histograms[field][i] += delta
        for field,value in totals.items():
            same(result['metrics'][field],value,name+' raw metric '+field)
        for field in ('walFileForce','walDirectoryForce','walPersist'):
            histogram = result['metrics'][field]
            same(histogram['buckets'],histograms[field],field+' raw sampled delta')
            same(sum(histogram['buckets']),histogram['count'],field+' histogram count')
            for p in (.5,.95,.99):
                rank = math.ceil(p*histogram['count']); cumulative = 0; bound = -1
                if rank:
                    for i,count in enumerate(histogram['buckets']):
                        cumulative += count
                        if cumulative >= rank:
                            bound = (1 << i) if i < 63 else (1 << 63)-1
                            break
                same(histogram[f'p{int(p*100)}UpperBoundNanos'],bound,field+' percentile bound')
        if config['leaderFailure']:
            require(result['fault']['node'] in range(3),'Requested fault not executed')
            require(result['fault']['observedElectionNanos']>=0 and result['fault']['firstHealthyReplyNanos']>=0,'Failover not observed')
        total += len(rows)
    same(seen,set(expected[:summary['executed']]),'executed matrix combinations')
    print(json.dumps({'verifiedCells':len(seen),'rawOperations':total,'hashesAndReportMath':'PASS'}))
    return manifest, summary

if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('Usage: python3 scripts/verify-bench.py RUN_DIRECTORY')
    verify(Path(sys.argv[1]))
