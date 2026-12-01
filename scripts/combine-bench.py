#!/usr/bin/env python3
"""Verify preserved campaign fragments, recheck every raw history, and produce a portable 72-cell artifact.

An earlier INCOMPLETE campaign stays incomplete. Only a distinct aggregate with the full
unique matrix, matching workload/image settings and successful fresh checks is COMPLETE.
"""
import hashlib
import json
from pathlib import Path
import runpy
import shutil
import subprocess
import sys

api = runpy.run_path(str(Path(__file__).with_name('verify-bench.py')))
require, same, digest = api['require'], api['same'], api['digest']

def selection(sources):
    selected = {}
    workload = None
    image_ids = None
    for source, manifest, summary in sources:
        settings = {k:manifest['options'][k] for k in ('warmup-ms','duration-ms','seed')}
        if workload is None:
            workload = settings
        same(settings,workload,'workload settings across fragments')
        for result in summary['results']:
            c = result['config']
            name = f"c{c['concurrency']}-v{c['valueBytes']}-r{c['readPercent']}-"+('leader-failure' if c['leaderFailure'] else 'none')
            require(name not in selected,'Duplicate source cell '+name)
            images = {node['imageId'] for node in json.loads((source/name/'containers.json').read_text())}
            if image_ids is None:
                image_ids = images
            same(images,image_ids,'runtime images across fragments')
            selected[name] = (source,result)
    same(set(selected),set(api['matrix_names']()),'complete matrix without omissions')
    return selected,workload

def combine(output,checker,paths):
    require(not output.exists(),'New output directory required')
    require(checker.is_file(),'Checker executable required')
    sources = [(p,*api['verify'](p,allow_incomplete=True)) for p in paths]
    selected,workload = selection(sources)
    output.mkdir(parents=True)
    report = {'schema':1,'status':'RUNNING','requested':72,'executed':0,'workload':workload,
              'checkerSha256':digest(checker),'provenance':[],'results':[]}
    def save():
        (output/'summary.json').write_text(json.dumps(report,indent=2)+'\n')
    try:
        for index,(source,manifest,summary) in enumerate(sources):
            provenance = output/'provenance'/str(index)
            provenance.mkdir(parents=True)
            for file in source.iterdir():
                if file.is_file():
                    shutil.copy2(file,provenance/file.name)
            report['provenance'].append({'originalDirectory':str(source),'originalStatus':summary['status'],
                'originalExecuted':summary['executed'],'sourceManifestSha256':manifest['sourceManifestSha256']})
        save()
        for name in api['matrix_names']():
            source,original = selected[name]
            destination = output/name
            shutil.copytree(source/name,destination)
            history = destination/original['historyPath']
            result_path,html_path = destination/'rechecked.json',destination/'rechecked.html'
            process = subprocess.run([str(checker),'--history',str(history),'--report',str(result_path),
                '--html',str(html_path),'--timeout-ms','5000'],capture_output=True,text=True,timeout=15)
            (destination/'recheck-process.log').write_text(process.stdout+process.stderr)
            require(process.returncode==0,'Independent recheck failed for '+name)
            checked = json.loads(result_path.read_text())
            same(checked['verdict'],'Ok',name+' recheck verdict')
            same(checked['historySha256'],digest(history),name+' recheck input')
            result = dict(original)
            result['sourceFragment'] = str(source)
            result['rechecked'] = checked
            report['results'].append(result)
            report['executed'] += 1
            save()
        report['status'] = 'COMPLETE'
    except BaseException as error:
        report['status'] = 'INCOMPLETE'
        report['failure'] = str(error)
        raise
    finally:
        save()
        lines = [digest(file)+'  '+file.relative_to(output).as_posix() for file in sorted(output.rglob('*')) if file.is_file() and file != output/'artifacts.sha256']
        (output/'artifacts.sha256').write_text('\n'.join(lines)+'\n')
    print(json.dumps({'aggregate':str(output),'status':report['status'],'executed':report['executed']}))

if __name__ == '__main__':
    if len(sys.argv)<4:
        raise SystemExit('Usage: python3 scripts/combine-bench.py NEW_OUTPUT CHECKER CAMPAIGN [CAMPAIGN ...]')
    combine(Path(sys.argv[1]).resolve(),Path(sys.argv[2]).resolve(),[Path(p).resolve(strict=True) for p in sys.argv[3:]])
