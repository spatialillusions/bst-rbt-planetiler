"""Compare complete bounded source/layer captures from the pinned ocean observer.

Diagnostic evidence only: identical counts or valid polygons do not accept parity.
Run under a 4-GiB aggregate guard. Large feature arrays stay worker-confined.
"""
import argparse
from collections import Counter
import concurrent.futures
import gzip
import hashlib
import json
import math
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
MAX_FRAME = 64*1024**2


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def digest(value):
    return hashlib.sha256(json.dumps(value,sort_keys=True,separators=(',', ':'),allow_nan=False).encode()).hexdigest()


def bounded_gzip(path):
    with gzip.open(path,'rb') as stream:
        data = stream.read(MAX_FRAME+1)
    if len(data) > MAX_FRAME:
        raise ValueError('Capture frame budget exceeded')
    return data


def source_key(row):
    xyz = row['xyz']
    if len(xyz) != 3 or any(type(x) is not int for x in xyz):
        raise ValueError('Invalid source tile')
    for name in ['sourceId','featureId']:
        if not isinstance(row[name],str) or not re.fullmatch('-?[0-9]+',row[name]):
            raise ValueError('Source identity must retain its decimal string carrier')
    precision = row['requestedPrecisionScale']
    if isinstance(precision,bool) or not math.isfinite(precision) or precision <= 0:
        raise ValueError('Invalid source precision')
    return (tuple(xyz), row['source'], row['sourceLayer'], row['sourceId'],
            row['featureId'], precision, row['stage'])


def checked_source(path):
    if path.stat().st_size > 1024**2:
        raise ValueError('Source metadata budget exceeded')
    row = read(path); key = source_key(row)
    for stage in ['pre','post']:
        snapshot = row[stage]; frame = Path(snapshot['path']).resolve()
        if not frame.is_relative_to(path.parent.resolve()) or not 0 <= snapshot['vertices'] <= 2_000_000:
            raise ValueError('Source frame escapes capture directory/budget')
        raw = bounded_gzip(frame)
        if len(raw) != snapshot['bytes'] or hashlib.sha256(raw).hexdigest() != snapshot['sha256']:
            raise ValueError('Source WKB digest/length differs')
    if row.get('inputAfterSha256') != row['pre']['sha256']:
        raise ValueError('Source geometry mutated during observed repair')
    return key, row


def layer_signature(path):
    data = json.loads(bounded_gzip(path)); rows = data['features']
    if len(rows) > 4096 or sum(len(row['commands']) for row in rows) > 4_000_000:
        raise ValueError('Layer feature/command budget exceeded')
    attributes = [{k:v for k,v in row.items() if k != 'commands'} for row in rows]
    return {'features':len(rows), 'commands':sum(len(row['commands']) for row in rows),
            'orderedSha256':digest(rows), 'multiset':Counter(digest(row) for row in rows),
            'attributesSha256':digest(attributes)}


def compare_layer(pair):
    left, right, xyz, stage = pair
    a, b = layer_signature(left), layer_signature(right)
    return {'xyz':xyz, 'stage':stage, 'featureCounts':[a['features'],b['features']],
            'commandCounts':[a['commands'],b['commands']],
            'orderedSha256':[a['orderedSha256'],b['orderedSha256']],
            'exactSequence':a['orderedSha256'] == b['orderedSha256'],
            'exactMultiset':a['multiset'] == b['multiset'],
            'exactAttributesAndCarriers':a['attributesSha256'] == b['attributesSha256']}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference-directory',type=Path,required=True)
    parser.add_argument('--candidate-directory',type=Path,required=True)
    parser.add_argument('--output-directory',type=Path,required=True)
    parser.add_argument('--threads',type=int,default=4)
    args = parser.parse_args(); output = args.output_directory.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or not 1 <= args.threads <= 8:
        raise ValueError('Use fresh generated output and 1..8 workers')
    directories = [args.reference_directory.resolve(),args.candidate_directory.resolve()]
    pins = {}; indexes = []; configurations = []; scopes = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.threads) as pool:
        for directory in directories:
            config = read(directory/'capture.config.json'); scope = read(directory/'scope.json')
            configurations.append(config); scopes.append(scope)
            resource = read(directory/'resource.json')
            if resource['status'] != 'complete' or resource['exitCode'] != 0:
                raise ValueError('Capture run is not terminal/successful')
            source = read(directory/'source-captures/summary.json'); layer = read(directory/'captures/summary.json')
            if source['status'] != 'complete' or source['failures'] or not source['rendererMatched'] or not source['geoMatched'] or layer['status'] != 'complete' or layer['failures'] or not layer['instrumentationMatched']:
                raise ValueError('Observer failure or unmatched runtime class')
            paths = sorted((directory/'source-captures').glob('call-*.json'))
            if len(paths) != source['sourceCalls'] or not 0 < len(paths) <= 4096 or source['frames'] != 2*len(paths) or layer['records'] != 2*len(config['tiles']):
                raise ValueError('Incomplete source/layer capture coverage')
            index = {}
            for key,row in pool.map(checked_source,paths):
                if key in index:
                    raise ValueError('Duplicate source identity')
                index[key] = row
            indexes.append(index)
            for path in paths+[directory/p for p in ['capture.config.json','scope.json','command.json','resource.json','source-captures/summary.json','captures/summary.json']]:
                pins[str(path)] = hashlib.sha256(path.read_bytes()).hexdigest()
        if set(indexes[0]) != set(indexes[1]):
            raise ValueError('Different source-call identities/coverage')
        if any(scopes[0][key] != scopes[1][key] for key in ['profileSha256','agentSha256']) or configurations[0]['tiles'] != configurations[1]['tiles']:
            raise ValueError('Different pinned program or tile selection')
        changes = []
        for key,left in sorted(indexes[0].items()):
            right = indexes[1][key]
            if any(left[stage]['sha256'] != right[stage]['sha256'] for stage in ['pre','post']):
                changes.append({'key':key,'sameInputWkb':left['pre']['sha256'] == right['pre']['sha256'],
                                'sameOutputWkb':left['post']['sha256'] == right['post']['sha256'],
                                'left':left,'right':right})
        tasks = []
        for xyz in configurations[0]['tiles']:
            for stage in ['pre','post']:
                name='-'.join(map(str,xyz))+'-'+stage+'.json.gz'
                tasks.append((directories[0]/'captures'/name,directories[1]/'captures'/name,xyz,stage))
        layers = list(pool.map(compare_layer,tasks))
    for name,expected in pins.items():
        if hashlib.sha256(Path(name).read_bytes()).hexdigest() != expected:
            raise ValueError('Capture evidence changed during comparison')
    report = {'status':'complete-matched-source-and-layer-capture-comparison','parityAccepted':False,
              'workers':args.threads,'sourcePins':pins,'matchedCalls':len(indexes[0]),
              'changedInputWkbCalls':sum(not row['sameInputWkb'] for row in changes),
              'changedOutputWkbCalls':sum(not row['sameOutputWkb'] for row in changes),
              'changes':changes,'layers':layers,'selectedTiles':configurations[0]['tiles'],
              'scope':'All source WKB lengths/digests and selected layer sequences/multisets/carriers checked. Diagnostic runtime allocation/timing differs from production; differences require native/reference attribution.'}
    output.mkdir(parents=True)
    (output/'verification.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    print('matched',report['matchedCalls'],'input changes',report['changedInputWkbCalls'],
          'output changes',report['changedOutputWkbCalls'])


if __name__ == '__main__':
    main()
