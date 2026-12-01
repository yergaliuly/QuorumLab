#!/usr/bin/env python3
"""Summarize actual JFR-exported events, keeping sampled CPU and thresholded I/O distinct."""
from collections import Counter, defaultdict
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import sys

def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream,'sha256').hexdigest()

def millis(duration):
    assert duration.startswith('PT') and duration.endswith('S'),duration
    return float(Decimal(duration[2:-1])*1000)

def analyze(directory):
    reports=[]
    for node in range(3):
        source=directory/f'n{node}.events.json'
        events=json.loads(source.read_text())['recording']['events']
        counts=Counter(e['type'] for e in events)
        tops, application=Counter(),Counter()
        forces=[]
        force_paths=defaultdict(list)
        parks=defaultdict(list)
        pauses=[]
        for event in events:
            kind, values=event['type'],event['values']
            if kind=='jdk.ExecutionSample':
                trace=values.get('stackTrace') or {}
                frames=trace.get('frames',[])
                methods=[f['method']['type']['name']+'.'+f['method']['name'] for f in frames]
                if methods:tops[methods[0]]+=1
                matching=[m for m in methods if m.startswith('io/github/yergaliuly/quorumlab/')]
                if matching:application[matching[0]]+=1
            if kind=='jdk.FileForce':
                duration=millis(values['duration'])
                forces.append(duration)
                force_paths[values['path']].append(duration)
            if kind=='jdk.ThreadPark':
                thread=values.get('eventThread') or {}
                parks[thread.get('javaName') or thread.get('osName') or 'unknown'].append(millis(values['duration']))
            if kind=='jdk.GarbageCollection':pauses.append(millis(values['longestPause']))
        reports.append({'node':node,'jfrSha256':digest(directory/f'n{node}.jfr'),'eventsSha256':digest(source),
            'recordedEventCounts':dict(counts),'executionSampleTopFrames':tops.most_common(12),
            'executionSampleFirstApplicationFrames':application.most_common(12),
            'recordedFileForce':{'count':len(forces),'sumMillis':sum(forces),'maxMillis':max(forces,default=0),
                'paths':[{'path':p,'count':len(v),'sumMillis':sum(v),'maxMillis':max(v)} for p,v in sorted(force_paths.items())]},
            'threadParkByThread':[{'thread':k,'count':len(v),'sumMillis':sum(v)} for k,v in sorted(parks.items(),key=lambda kv:sum(kv[1]),reverse=True)[:12]],
            'maximumRecordedGcPauseMillis':max(pauses,default=0)})
    return {'schema':1,'scope':'JFR profile settings,20s from node startup: includes setup/warmup/early measurement. CPU frames are samples, not percentages of request latency. FileForce threshold10ms; below-threshold forces are absent. Thread waits overlap across threads/nodes and include idle time.', 'nodes':reports}

if __name__=='__main__':
    if len(sys.argv)!=3:raise SystemExit('Usage: python3 scripts/analyze-jfr.py PROFILE_DIRECTORY NEW_REPORT_JSON')
    target=Path(sys.argv[2]);target.parent.mkdir(parents=True,exist_ok=True)
    with target.open('x') as out:json.dump(analyze(Path(sys.argv[1])),out,indent=2);out.write('\n')
