"""Freeze identical raw inputs for an oracle case; runs no pipeline or installer.

The staged receipt is input provenance only. The actual original and converter
execution receipts must independently bind these bytes and upstream revisions.
"""
import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import shutil
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[1]
CHECKS = ['complete-osm-member-graph', 'original-imposm-assembly', 'planetiler-assembly', 'compare-raw-geometry-and-diagnostics']


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def relative(value):
    if not isinstance(value, str) or not value or '\\' in value or ':' in value or '\x00' in value:
        raise ValueError('Expected a portable relative path')
    path = PurePosixPath(value)
    if path.is_absolute() or '..' in path.parts or str(path) != value or value == '.':
        raise ValueError('Path must be normalized and cannot escape its root')
    return value


def within(root, value):
    path = (root/relative(value)).resolve()
    if not path.is_relative_to(root.resolve()):
        raise ValueError('Resolved input path escapes its root')
    return path


def load_case(manifest_path, case_id):
    if manifest_path.stat().st_size > 1024**2:
        raise ValueError('Fixture manifest exceeds one MiB')
    raw = manifest_path.read_bytes()
    manifest = json.loads(raw.decode('utf-8-sig'))
    if manifest.get('formatVersion') != 1 or not isinstance(manifest.get('cases'), list) or not 1 <= len(manifest['cases']) <= 1000:
        raise ValueError('Unknown fixture manifest format/case count')
    upstream = manifest.get('upstream', {})
    if not isinstance(upstream, dict) or any(not isinstance(c, dict) for c in manifest['cases']):
        raise ValueError('Invalid upstream/case structure')
    if upstream.get('abtRepository') != 'https://github.com/ReleasableBasemapTiles/abt' or upstream.get('imposmRepository') != 'https://github.com/omniscale/imposm3':
        raise ValueError('Review a change to oracle upstream repositories')
    if any(not isinstance(upstream.get(key), str) or not re.fullmatch('[0-9a-f]{40}', upstream[key]) for key in ['abtCommit', 'imposmCommit']):
        raise ValueError('Upstream identities must be immutable commit hashes')
    ids = [case.get('id') for case in manifest['cases']]
    if any(not isinstance(value, str) or not re.fullmatch('[a-z][a-z0-9-]{2,63}', value) for value in ids) or len(set(ids)) != len(ids):
        raise ValueError('Invalid or duplicate oracle case IDs')
    matches = [c for c in manifest['cases'] if c['id'] == case_id]
    if len(matches) != 1:
        raise ValueError('Unknown oracle case')
    case = matches[0]
    if case.get('scope') != 'imposm-assembly' or case.get('contextScope') != 'complete-relation-dependencies' or case.get('compatibility') != 'upstream':
        raise ValueError('This initial staging contract supports explicit raw assembly cases only')
    comparison = case.get('comparison', {})
    if not isinstance(comparison, dict):
        raise ValueError('Invalid comparison structure')
    relations = comparison.get('relationIds', [])
    if comparison.get('kind') != 'relation-geometry-and-diagnostics' or comparison.get('expectedResult') != 'unresolved-original-oracle-required' or not isinstance(relations, list) or not 1 <= len(relations) <= 1000 or any(type(r) is not int or not 0 < r < 2**63 for r in relations) or len(set(relations)) != len(relations):
        raise ValueError('Declare the raw relation identities and unresolved original result')
    inputs = case.get('inputs', [])
    if not isinstance(inputs, list) or len(inputs) != 1 or case.get('auxiliaryInputs') != [] or case.get('expectedChecks') != CHECKS:
        raise ValueError('Unsupported input/check scope; extend the contract explicitly for other oracle stages')
    item = inputs[0]
    if not isinstance(item, dict) or item.get('id') != 'osm' or item.get('kind') != 'osm-pbf' or type(item.get('bytes')) is not int or item['bytes'] <= 0 or not isinstance(item.get('sha256'), str) or not re.fullmatch('[0-9a-f]{64}', item['sha256']):
        raise ValueError('Declare one positive-size checksum-pinned OSM input')
    within(ROOT, item.get('source'))
    staged = relative(item.get('staged'))
    if not staged.startswith('inputs/') or not staged.endswith('.osm.pbf'):
        raise ValueError('Stage raw PBF below inputs with its actual format suffix')
    return raw, manifest, case


def verify(manifest_path, case_id, directory):
    raw, manifest, case = load_case(manifest_path, case_id)
    receipt = json.loads((directory/'receipt.json').read_text(encoding='utf-8'))
    if receipt.get('status') != 'staged-inputs-only' or receipt.get('manifestSha256') != hashlib.sha256(raw).hexdigest() or receipt.get('case') != case or receipt.get('upstream') != manifest['upstream'] or receipt.get('executionPerformed') is not False or receipt.get('parityAccepted') is not False:
        raise ValueError('Staged receipt does not match this frozen input contract')
    if (directory/'fixture-manifest.json').read_bytes() != raw:
        raise ValueError('Staged fixture manifest bytes differ')
    for item in case['inputs']:
        path = within(directory, item['staged'])
        if path.stat().st_size != item['bytes'] or sha(path) != item['sha256']:
            raise ValueError('Staged input drift: '+item['id'])
    return {'status': 'verified-staged-inputs-only', 'caseId': case_id, 'manifestSha256': receipt['manifestSha256'], 'executionPerformed': False, 'parityAccepted': False}


def stage(manifest_path, case_id, directory, maximum_bytes, reserve_bytes):
    raw, manifest, case = load_case(manifest_path, case_id)
    base = (ROOT/'test-output').resolve()
    directory = directory.resolve()
    if directory == base or not directory.is_relative_to(base) or directory.exists():
        raise ValueError('Choose a fresh staging directory below test-output')
    if sum(i['bytes'] for i in case['inputs']) > maximum_bytes:
        raise ValueError('Fixture inputs exceed the explicit staging budget')
    # Verify originals before creating output. A failed copy retains its receipt.
    for item in case['inputs']:
        source = within(ROOT, item['source'])
        if source.stat().st_size != item['bytes'] or sha(source) != item['sha256']:
            raise ValueError('Original fixture drift: '+item['id'])
    directory.mkdir(parents=True)
    receipt = {'formatVersion': 1, 'status': 'preparing', 'executionPerformed': False, 'parityAccepted': False,
               'manifestSha256': hashlib.sha256(raw).hexdigest(), 'upstream': manifest['upstream'], 'case': case,
               'stagerSha256': sha(Path(__file__)), 'startedUtc': datetime.now(timezone.utc).isoformat(),
               'limits': {'maximumInputBytes': maximum_bytes, 'reserveFreeBytes': reserve_bytes},
               'limitations': ['Input staging only: no WSL readiness, original tool execution, graph validation, database import or output acceptance is established.', 'Both execution adapters must verify and record the identical manifest/PBF SHA; cached input verification is not an execution receipt.']}
    def write():
        (directory/'receipt.json').write_text(json.dumps(receipt, indent=2)+'\n', encoding='utf-8')
    write()
    try:
        (directory/'fixture-manifest.json').write_bytes(raw)
        for item in case['inputs']:
            source, target = within(ROOT, item['source']), within(directory, item['staged'])
            target.parent.mkdir(parents=True, exist_ok=True)
            partial = target.with_suffix(target.suffix+'.partial')
            copied, digest = 0, hashlib.sha256()
            with source.open('rb') as reader, partial.open('xb') as writer:
                while block := reader.read(1024**2):
                    copied += len(block)
                    if copied > item['bytes'] or shutil.disk_usage(directory).free < reserve_bytes+len(block):
                        raise RuntimeError('Input size/free-space guard crossed')
                    digest.update(block)
                    writer.write(block)
            if copied != item['bytes'] or digest.hexdigest() != item['sha256']:
                raise ValueError('Input changed while staging')
            partial.rename(target)
        receipt.update(status='staged-inputs-only', completedUtc=datetime.now(timezone.utc).isoformat())
        write()
        return verify(manifest_path, case_id, directory)
    except BaseException as error:
        receipt.update(status='failed', error=str(error))
        write()
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest', type=Path, default=ROOT/'config/abt-oracle-fixtures.json')
    parser.add_argument('--case', required=True)
    actions = parser.add_mutually_exclusive_group(required=True)
    actions.add_argument('--output-directory', type=Path)
    actions.add_argument('--verify-staged', type=Path)
    parser.add_argument('--maximum-input-mib', type=int, default=128)
    parser.add_argument('--reserve-free-gib', type=int, default=64)
    args = parser.parse_args()
    if not 1 <= args.maximum_input_mib <= 4096 or not 64 <= args.reserve_free_gib <= 1024:
        raise ValueError('Invalid staging budget/reserve')
    result = verify(args.manifest, args.case, args.verify_staged.resolve()) if args.verify_staged else stage(args.manifest, args.case, args.output_directory, args.maximum_input_mib*1024**2, args.reserve_free_gib*1024**3)
    print(json.dumps(result), flush=True)


if __name__ == '__main__':
    main()
