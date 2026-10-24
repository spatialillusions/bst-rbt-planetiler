"""Recover audited missing river ways from the identical planet, without publication.

This creates a dependency supplement for a later merge/revalidation stage. It
never marks the rejected country extraction complete or rewrites its evidence.
Run under run-windows-memory-bounded.py with fresh work/receipt paths.
"""
import argparse
import json
import os
from pathlib import Path
import shutil
import sys
import osmium
from lib.country_osm import input_identity, read, sha
from lib.owned_process import now, run
from lib.windows_job import physical_memory

ROOT = Path(__file__).resolve().parents[1]


def write(path, value):
    Path(path).write_text(json.dumps(value, indent=2)+'\n', encoding='utf-8', newline='')


def relation(path):
    rows = [{'id': r.id, 'version': r.version, 'tags': dict(r.tags),
             'members': [(m.type, m.ref, m.role) for m in r.members]}
            for r in osmium.FileProcessor(str(path), entities=osmium.osm.RELATION)]
    if len(rows) != 1:
        raise ValueError('Expected one original relation')
    return rows[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-work', type=Path, required=True)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    args = parser.parse_args()
    base = args.base_work.resolve(); work = args.work_directory.resolve()
    if not base.is_relative_to((ROOT/'test-output').resolve()) or not work.is_relative_to((ROOT/'test-output').resolve()) or work == base or work.is_relative_to(base):
        raise ValueError('Use a separate generated diagnostic work directory')
    work.mkdir(parents=True, exist_ok=True)
    if (work/'diagnostic.json').exists() or (work/'missing-dependencies.osm.pbf').exists():
        raise ValueError('Retain old diagnostic products and choose fresh work')
    source = base/'country.staging.osm.pbf'; checkpoint = read(base/'extraction.complete.json')
    spec = read(args.config); parent = (ROOT/spec['input']).resolve(); osmium_tool = ROOT/'.tools/geo/Library/bin/osmium.exe'
    paths = [Path(__file__), ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py', ROOT/'scripts/lib/owned_process.py', ROOT/'scripts/lib/windows_job.py',
             ROOT/'scripts/run-windows-memory-bounded.py', args.config.resolve(), osmium_tool,
             base/'extraction.complete.json', Path(str(source)+'.area-check.json'), Path(str(source)+'.river-check.json')]
    pins = {str(p): sha(p) for p in paths}
    def guard():
        if shutil.disk_usage(work).free < 144*1024**3 or physical_memory()['availablePhysicalBytes'] < 8*1024**3:
            raise RuntimeError('Dependency diagnostic reached reserved host capacity')
        if sum(p.stat().st_size for p in work.rglob('*') if p.is_file()) > 2*1024**3:
            raise RuntimeError('Dependency diagnostic exceeded 2-GiB work cap')
    guard()
    if checkpoint.get('status') != 'verified-native-extraction' or source.stat().st_size != checkpoint['bytes'] or sha(source) != checkpoint['sha256']:
        raise ValueError('Rejected country extraction checkpoint bytes differ')
    for proof in checkpoint['artifacts']:
        if sha(Path(proof['path'])) != proof['sha256']:
            raise ValueError('Original extraction evidence changed')
    parent_identity = input_identity(parent, spec['inputSha256'], spec['inputBytes'])
    area = read(Path(str(source)+'.area-check.json')); river = read(Path(str(source)+'.river-check.json'))
    if area.get('missingRequiredWayMembers') != 0 or area.get('inputSha256') != checkpoint['sha256'] or river.get('inputSha256') != checkpoint['sha256'] or not 1 <= river.get('missingRelationsCount', 0) <= 100 or river['missingRelationsCount'] != len(river['missingRelations']):
        raise ValueError('This diagnostic requires a complete bounded missing-river inventory and no required area gaps')
    started = now(); missing = set(); records = []
    for item in river['missingRelations']:
        rid = item['relation']; original_path = work/(str(rid)+'-parent.opl'); selected_path = work/(str(rid)+'-country.opl')
        for label, input_file, output_file in [('country', source, selected_path), ('parent', parent, original_path)]:
            run([osmium_tool, 'getid', input_file, 'r'+str(rid), '-o', output_file], work, label+'-relation-'+str(rid), os.environ.copy(), guard, ROOT)
        original = relation(original_path)
        if original != relation(selected_path):
            raise ValueError('Country and parent relation version/tags/membership differ')
        refs = [ref for kind, ref, role in original['members'] if kind == 'w' and role in ('', 'main_stream')]
        if len(refs) > 10000:
            raise ValueError('Relation dependency diagnostic exceeds bounded inventory')
        present = {way.id for way in osmium.FileProcessor(str(source), entities=osmium.osm.WAY).with_filter(osmium.filter.IdFilter(refs))}
        absent = set(refs)-present
        if sum(ref in absent for ref in refs) != item['missingMembers']:
            raise ValueError('Original missing-member report cannot be reproduced')
        missing.update(absent)
        records.append({'relation': original, 'presentRequiredWays': sorted(present), 'missingRequiredWays': sorted(absent)})
    if not missing or len(missing) > 10000:
        raise ValueError('Invalid bounded missing-way set')
    ids = work/'missing-way-ids.txt'; ids.write_text(''.join('w'+str(ref)+'\n' for ref in sorted(missing)), encoding='utf-8', newline='')
    write(work/'missing-inventory.json', {'status': 'verified-country-gaps', 'sourceSha256': checkpoint['sha256'], 'parent': parent_identity, 'relations': records, 'missingWays': len(missing)})
    dependencies = work/'missing-dependencies.osm.pbf'
    print('RECOVER '+str(len(missing))+' missing ways and referenced nodes from the identical planet', flush=True)
    run([osmium_tool, 'getid', parent, '--add-referenced', '--id-file', ids, '--verbose', '--no-progress', '-o', dependencies], work, 'dependencies', os.environ.copy(), guard, ROOT)
    run([osmium_tool, 'check-refs', dependencies], work, 'dependency-nodes', os.environ.copy(), guard, ROOT)
    found = {way.id for way in osmium.FileProcessor(str(dependencies), entities=osmium.osm.WAY)}
    if found != missing:
        raise ValueError('Recovered dependency ways differ from requested IDs')
    if input_identity(parent, spec['inputSha256'], spec['inputBytes']) != parent_identity or sha(source) != checkpoint['sha256'] or any(sha(Path(p)) != digest for p, digest in pins.items()):
        raise ValueError('Diagnostic source/code changed during recovery')
    artifacts = [work/'missing-inventory.json', ids, *work.glob('*.opl'), *work.glob('*.stdout.log'), *work.glob('*.stderr.log')]
    write(work/'diagnostic.json', {'status': 'complete-dependency-supplement-not-country-publication', 'startedUtc': started, 'completedUtc': now(),
                                  'sourceSha256': checkpoint['sha256'], 'parent': parent_identity, 'pins': pins,
                                  'missingWays': len(missing), 'path': str(dependencies), 'bytes': dependencies.stat().st_size, 'sha256': sha(dependencies),
                                  'artifacts': [{'path': str(p), 'sha256': sha(p)} for p in artifacts],
                                  'next': 'Merge identical-snapshot supplement with the preserved extraction, rerun node/member checks and publish only a fresh fully verified country input.'})
    print('READY diagnostic dependency supplement; country publication remains pending', flush=True)


if __name__ == '__main__': main()
