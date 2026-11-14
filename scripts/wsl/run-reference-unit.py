"""Run one bounded ABT WSL reference service and preserve its terminal receipt."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path, PureWindowsPath
import re
import subprocess
import sys
import time
import uuid

MEMORY = 12 * 1024**3
PROPERTIES = ['MemoryMax=12G', 'MemorySwapMax=0', 'CPUQuota=200%', 'TasksMax=256',
              'RuntimeMaxSec=4h', 'KillMode=control-group', 'OOMPolicy=kill',
              'TimeoutStopSec=30s', 'MemoryAccounting=yes', 'TasksAccounting=yes']


def publish(path, value):
    temporary = path.with_suffix(path.suffix + '.tmp')
    temporary.write_text(json.dumps(value, indent=2) + '\n')
    temporary.replace(path)


def environment():
    value = os.environ.copy()
    value.setdefault('XDG_RUNTIME_DIR', '/run/user/' + str(os.getuid()))
    value.setdefault('DBUS_SESSION_BUS_ADDRESS', 'unix:path=' + value['XDG_RUNTIME_DIR'] + '/bus')
    return value


def call(argv, check=True):
    result = subprocess.run([str(value) for value in argv], env=environment(), capture_output=True, text=True, timeout=30)
    if check and result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip() or 'systemd command failed')
    return result


def stamp(path):
    info = path.stat()
    return dict(path=str(path), bytes=info.st_size, sha256=hashlib.sha256(path.read_bytes()).hexdigest())


def group_state():
    relative = Path('/proc/self/cgroup').read_text().strip()
    if not relative.startswith('0::/') or '\n' in relative:
        raise ValueError('Unified cgroup v2 required')
    group = (Path('/sys/fs/cgroup') / relative[3:].lstrip('/')).resolve()
    values = {name: (group / name).read_text().strip() for name in
              ['memory.max', 'memory.swap.max', 'memory.oom.group', 'cpu.max', 'pids.max', 'memory.current', 'cgroup.events']}
    quota, period = map(int, values['cpu.max'].split())
    if not (0 < int(values['memory.max']) <= MEMORY and values['memory.swap.max'] == '0'
            and values['memory.oom.group'] == '1' and quota <= 2 * period and int(values['pids.max']) <= 256):
        raise ValueError('Actual kernel resource bounds differ')
    return group, values


def process_birth(pid):
    try:
        return Path('/proc', str(pid), 'stat').read_text().rsplit(')', 1)[1].split()[19]
    except FileNotFoundError:
        return None


def child(args):
    output = Path(args.output).resolve()
    launch = json.loads((output / 'unit-launch.json').read_text())
    group, limits = group_state()
    if group.name != launch['unit'] or not os.environ.get('INVOCATION_ID'):
        raise ValueError('Child requires its declared systemd invocation')
    publish(output / 'resource-start.json', dict(cgroup=str(group), limits=limits, invocation_id=os.environ['INVOCATION_ID'], pid=os.getpid()))
    result = dict(status='failed', returncode=1)
    started = time.monotonic()
    try:
        if args.probe:
            descendant = subprocess.Popen(['/usr/bin/sleep', '300'])
            result.update(status='passed', returncode=0, descendant_pid=descendant.pid, descendant_birth=process_birth(descendant.pid))
        else:
            if stamp(Path(launch['runner']['path'])) != launch['runner'] or stamp(Path(launch['plan']['path'])) != launch['plan']:
                raise ValueError('Frozen runner or plan changed')
            code = subprocess.call([sys.executable, launch['runner']['path'], 'run', launch['plan']['path'], '--execute'])
            result.update(status='passed' if code == 0 else 'failed', returncode=code if code >= 0 else 128 - code)
        return result['returncode']
    finally:
        statistics = {}
        for name in ['memory.peak', 'memory.events', 'cpu.stat', 'io.stat']:
            file = group / name
            if file.exists():
                statistics[name] = file.read_text().strip()
        publish(output / 'resource-end.json', {**result, 'kernel_statistics': statistics,
                'elapsed_seconds': time.monotonic() - started, 'completed_utc': datetime.now(timezone.utc).isoformat()})


def workspace(output):
    row = json.loads(call(['findmnt', '--json', '--target', output, '--output', 'TARGET,SOURCE,FSTYPE,OPTIONS']).stdout)['filesystems'][0]
    source = PureWindowsPath(row['source'])
    if (not row['target'].startswith('/mnt/bst-abt220/') or source.drive.upper() != 'D:'
            or tuple(part.casefold() for part in source.parts[1:3]) != ('geodata', 'temp')
            or not re.search(r'(^|[;,])metadata([;,]|$)', row['options'])):
        raise ValueError('Owned metadata-enabled D: Temp workspace required')
    return row


def show(unit):
    fields = ['LoadState', 'ActiveState', 'SubState', 'Result', 'ExecMainCode', 'ExecMainStatus', 'MemoryPeak', 'CPUUsageNSec', 'ControlGroup']
    result = call(['systemctl', '--user', 'show', unit, '--property=' + ','.join(fields)], check=False)
    return dict(line.split('=', 1) for line in result.stdout.splitlines() if '=' in line)


def closed(group):
    if not group.exists():
        return True
    return 'populated 0' in (group / 'cgroup.events').read_text().splitlines()


def run(args):
    output = Path(args.output).resolve()
    if not output.parent.is_dir():
        raise ValueError('Create the owned supervision parent first')
    mount = workspace(output.parent)
    if args.resume:
        launch = json.loads((output / 'unit-launch.json').read_text())
        if launch['wrapper'] != stamp(Path(__file__).resolve()):
            raise ValueError('Supervisor source changed; retain its frozen version for resume')
    else:
        if output.exists():
            raise ValueError('Fresh supervision output required')
        output.mkdir(mode=0o700)
        unit = 'rbt-abt220-' + uuid.uuid4().hex[:16] + '.service'
        launch = dict(unit=unit, wrapper=stamp(Path(__file__).resolve()), probe=args.probe, properties=PROPERTIES, mount=mount)
        if not args.probe:
            launch.update(plan=stamp(Path(args.plan).resolve()), runner=stamp(Path(__file__).with_name('run-abt220-reference.py').resolve()))
        publish(output / 'unit-launch.json', launch)
        argv = ['systemd-run', '--user', '--quiet', '--service-type=exec', '--unit=' + unit,
                *['--property=' + value for value in PROPERTIES],
                '--property=StandardOutput=append:' + str(output / 'stdout.log'),
                '--property=StandardError=append:' + str(output / 'stderr.log'),
                '--', sys.executable, str(Path(__file__).resolve()), '--child', '--output', str(output)]
        if args.probe:
            argv.append('--probe')
        started = call(argv)
        publish(output / 'unit-start.json', dict(status='started', returncode=started.returncode, stderr=started.stderr))
    unit = launch['unit']
    if not re.fullmatch(r'rbt-abt220-[0-9a-f]{16}\.service', unit):
        raise ValueError('Invalid saved unit identity')
    deadline = time.monotonic() + 4 * 3600 + 90
    final_state = {}
    try:
        while True:
            final_state = show(unit)
            if final_state.get('ActiveState') in ('failed', 'inactive') or final_state.get('LoadState') == 'not-found':
                break
            if time.monotonic() > deadline:
                raise TimeoutError('Reference service exceeded its kernel deadline plus closure allowance')
            time.sleep(1)
    except BaseException:
        call(['systemctl', '--user', 'stop', unit], check=False)
        raise
    start_file, end_file = output / 'resource-start.json', output / 'resource-end.json'
    start = json.loads(start_file.read_text()) if start_file.exists() else {}
    end = json.loads(end_file.read_text()) if end_file.exists() else {}
    group = Path(start['cgroup']) if start.get('cgroup') else None
    group_closed = group is not None and closed(group)
    descendant_closed = True
    if end.get('descendant_pid'):
        descendant_closed = process_birth(end['descendant_pid']) != end['descendant_birth']
    success = end.get('returncode') == 0 and group_closed and descendant_closed
    result = dict(status='passed' if success else 'failed', unit=unit, systemd=final_state, kernel_start=start,
                  child_result=end, cgroup_closed=group_closed, probe_descendant_closed=descendant_closed,
                  completed_utc=datetime.now(timezone.utc).isoformat())
    publish(output / 'unit-result.json', result)
    call(['systemctl', '--user', 'reset-failed', unit], check=False)
    print(json.dumps(result, indent=2))
    return 0 if success else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan')
    parser.add_argument('--output', required=True)
    parser.add_argument('--execute', action='store_true')
    parser.add_argument('--probe', action='store_true')
    parser.add_argument('--resume', action='store_true')
    parser.add_argument('--child', action='store_true', help=argparse.SUPPRESS)
    args = parser.parse_args()
    if os.getuid() == 0:
        raise ValueError('Run the reference service as the ordinary WSL user')
    if args.child:
        return child(args)
    if not args.execute:
        print(json.dumps(dict(action='planned-probe' if args.probe else 'planned-reference', output=args.output, properties=PROPERTIES), indent=2))
        return 0
    if not args.probe and not args.resume and not args.plan:
        parser.error('--plan is required for reference execution')
    return run(args)


if __name__ == '__main__':
    sys.exit(main())
