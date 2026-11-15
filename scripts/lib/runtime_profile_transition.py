"""Qualify a timeout-only profile change after a closed family failure."""
import copy
import hashlib
import json
from pathlib import Path
import zipfile


FAMILIES = ('core', 'cemeteries', 'landcover', 'buildings')
TIMEOUT_CLASSES = ('CompletionWorkQueue', 'NativeLandcoverUnion', 'NativePolygonRepair',
                   'NativeWaterUnion', 'OrderedWorkQueue', 'NativeGeometryWorkers')
CLASS_ROOT = 'org/releasablebasemaptiles/rbt/geometry/'
MAX_METADATA = 16 * 1024**2


def read(path):
    path = Path(path)
    if path.stat().st_size > MAX_METADATA:
        raise ValueError('Runtime transition metadata exceeds allowance')
    return json.loads(path.read_text(encoding='utf-8-sig'))


def verify_pin(pin, *, bounded=False):
    path = Path(pin['path']).resolve(strict=True)
    before = path.stat()
    size = pin.get('size', pin.get('bytes'))
    if not path.is_file() or before.st_size != size or (bounded and size > MAX_METADATA):
        raise ValueError('Runtime transition file size differs')
    with path.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    after = path.stat()
    if (digest != pin['sha256'] or (before.st_dev, before.st_ino, before.st_size, before.st_mtime_ns)
            != (after.st_dev, after.st_ino, after.st_size, after.st_mtime_ns)):
        raise ValueError('Runtime transition file changed')
    return dict(path=str(path), size=size, sha256=digest)


def timeout_entry(name):
    return any(name == CLASS_ROOT + root + '.class'
               or (name.startswith(CLASS_ROOT + root + '$') and name.endswith('.class'))
               for root in TIMEOUT_CLASSES)


def verify_timer_jar(previous, current):
    verify_pin(previous)
    verify_pin(current)
    with zipfile.ZipFile(previous['path']) as old, zipfile.ZipFile(current['path']) as new:
        names = old.namelist()
        if (len(names) != len(set(names)) or len(new.namelist()) != len(set(new.namelist()))
                or set(names) != set(new.namelist()) or len(names) > 65536):
            raise ValueError('Timer profile archive entries differ')
        changed = []
        for name in names:
            if old.getinfo(name).file_size > MAX_METADATA or new.getinfo(name).file_size > MAX_METADATA:
                raise ValueError('Timer profile entry exceeds allowance')
            if old.read(name) != new.read(name):
                if not timeout_entry(name):
                    raise ValueError('Profile transition changes a non-timer class or resource ' + name)
                changed.append(name)
        if not changed:
            raise ValueError('Timer profile transition must change compiled timer classes')
        main = 'org/releasablebasemaptiles/rbt/RbtMain.class'
        digest = hashlib.sha256(new.read(main)).hexdigest()
        if current.get('main_class_sha256') != digest or previous.get('main_class_sha256') != digest:
            raise ValueError('Profile main class changed')
    return changed


def verify_closure(transition):
    failed = read(verify_pin(transition['failed_terminal'], bounded=True)['path'])
    if (failed.get('status') != 'failed' or type(failed.get('exit_code')) is not int or failed['exit_code'] == 0
            or not failed.get('identity')
            or failed.get('job', {}).get('active_processes') != 0):
        raise ValueError('Closed failed producer required for runtime transition')
    matched = False
    if not transition['closed_scopes']:
        raise ValueError('Closed enclosing scopes required')
    for scope in transition['closed_scopes']:
        terminal = read(verify_pin(scope['terminal'], bounded=True)['path'])
        ledger = read(verify_pin(scope['ledger'], bounded=True)['path'])
        if (terminal.get('job', {}).get('active_processes') != 0
                or ledger.get('schema') != 'bst.owned-process-ledger/v1' or ledger.get('status') != 'complete'
                or any(ledger.get(key) is not True for key in ('job_births_reconciled',
                    'all_held_kernel_terminals', 'actual_integer_exits_from_kernel', 'observation_handles_closed'))):
            raise ValueError('Runtime transition enclosing processes are not closed')
        rows = ledger.get('processes', [])
        if any(row.get('identity') == failed.get('identity')
               and row.get('exit_code') == failed['exit_code'] and row.get('exit_filetime') for row in rows):
            matched = True
    if not matched:
        raise ValueError('Failed producer is absent from closed kernel evidence')


def effective_state(root, state, implementation_file=None):
    root = Path(root)
    path = root / 'runtime-profile-transition.json'
    if not path.exists():
        return state
    transition = read(path)
    if (transition.get('schema') != 'bst.rbt.runtime-profile-transition/v1'
            or transition.get('status') != 'qualified-timer-only-runtime-transition'):
        raise ValueError('Qualified timer-only runtime transition required')
    original = verify_pin(transition['source_state'], bounded=True)
    if Path(original['path']) != (root / 'source-bindings.json').resolve() or read(original['path']) != state:
        raise ValueError('Runtime transition belongs to another original source state')
    completed = transition['completed_families']
    if not completed or completed != list(FAMILIES[:len(completed)]) or len(completed) > 3:
        raise ValueError('Ordered completed family prefix required')
    if set(transition['completed_results']) != set(completed):
        raise ValueError('Every accepted family receipt must be retained')
    for family, pin in transition['completed_results'].items():
        result_path = verify_pin(pin, bounded=True)['path']
        result = read(result_path)
        if (Path(result_path) != (root / family / 'result.json').resolve()
                or result.get('family') != family or result.get('profile') != state['profiles'][family]
                or not result.get('status', '').startswith('family-source-and-')):
            raise ValueError('Accepted family profile or result changed')
    verify_closure(transition)
    remaining = set(FAMILIES[len(completed):])
    if set(transition['profiles']) != remaining or not remaining <= {'landcover', 'buildings'}:
        raise ValueError('Timer transition must cover exactly the remaining geometry families')
    effective = copy.deepcopy(state)
    dependencies = effective['dependencies']
    for family, revision in transition['profiles'].items():
        if revision['previous'] != state['profiles'][family]:
            raise ValueError('Original profile binding differs')
        verify_timer_jar(revision['previous'], revision['current'])
        effective['profiles'][family] = revision['current']
        dependencies.append(verify_pin(revision['current']))
    seen = set()
    for alias in transition.get('dependency_aliases', []):
        previous, current = alias['previous'], alias['current']
        old_path = previous['path']
        if (old_path in seen or previous not in state['dependencies'] or Path(old_path).suffix != '.py'
                or Path(current['path']).suffix != '.py'
                or previous['sha256'] != current['sha256']
                or previous.get('size', previous.get('bytes')) != current.get('size', current.get('bytes'))):
            raise ValueError('Dependency alias must preserve an exact original Python source')
        replacement = verify_pin(current, bounded=True)
        dependencies[dependencies.index(previous)] = replacement
        seen.add(old_path)
    implementation_file = implementation_file or Path(__file__).resolve().parents[1] / 'regional-rbt-v2.py'
    required = {Path(__file__).resolve(), Path(implementation_file).resolve()}
    implementations = transition['implementation']
    if {Path(pin['path']).resolve() for pin in implementations} != required or len(implementations) != 2:
        raise ValueError('Exact executing transition implementation required')
    dependencies.extend(verify_pin(pin, bounded=True) for pin in implementations)
    transition_pin = verify_pin(dict(path=str(path), size=path.stat().st_size,
        sha256=hashlib.sha256(path.read_bytes()).hexdigest()), bounded=True)
    dependencies.append(transition_pin)
    effective['runtime_profile_transition'] = transition_pin
    return effective
