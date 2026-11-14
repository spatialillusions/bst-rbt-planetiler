"""Prepare narrow D: Temp WSL mounts and qualify a private TCP-only PostGIS DB."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path, PureWindowsPath
import pwd
import re
import shutil
import socket
import subprocess
import time


def command(argv, **kwargs):
    return subprocess.run([str(value) for value in argv], check=True, capture_output=True, text=True, timeout=kwargs.pop('timeout', 60), **kwargs)


def identity(args):
    if not re.fullmatch(r'[A-Za-z0-9_-]{1,48}', args.run_id):
        raise ValueError('Safe run ID of at most 48 characters required')
    source = PureWindowsPath(args.windows_root)
    if source.drive.upper() != 'D:' or source.parts[1:3] != ('geodata', 'Temp') or len(source.parts) < 5:
        raise ValueError('An owned D:/geodata/Temp/<producer>/<run> directory is required')
    if any(part in ('.', '..') or not re.fullmatch(r'[A-Za-z0-9_.-]+', part) for part in source.parts[1:]):
        raise ValueError('Windows workspace contains an unsupported path component')
    source_path = Path('/mnt/d').joinpath(*source.parts[1:])
    mount = Path('/mnt/bst-abt220') / args.run_id
    user = pwd.getpwuid(args.uid)
    if args.uid <= 0:
        raise ValueError('An ordinary Linux database owner is required')
    return source, source_path, mount, user


def mount_info(mount):
    result = command(['findmnt', '--json', '--target', mount, '--output', 'TARGET,SOURCE,FSTYPE,OPTIONS'])
    row = json.loads(result.stdout)['filesystems'][0]
    if row['target'] != str(mount):
        raise ValueError('The exact narrow workspace mount is absent')
    return row


def verify_mount(source, mount):
    row = mount_info(mount)
    options = row.get('options', '')
    if row['fstype'] not in ('9p', 'drvfs') or not re.search(r'(^|[;,])metadata([;,]|$)', options):
        raise ValueError('Metadata-enabled DrvFS workspace required')
    if str(source).casefold() not in (row.get('source', '') + ';' + options).casefold():
        raise ValueError('Mounted source differs from the declared Windows workspace')
    return row


def prepare_mount(args):
    if os.geteuid() != 0:
        raise ValueError('Use WSL --user root for the narrow mount provisioning action')
    source, visible, mount, user = identity(args)
    visible.mkdir(parents=True, exist_ok=True)
    for parent in (visible, *visible.parents):
        if parent.is_symlink():
            raise ValueError('Linked workspace ancestor is unsupported')
    if shutil.disk_usage(visible).free < args.reserve_free_gib * 1024**3:
        raise ValueError('D: reserve would be violated')
    mount.parent.mkdir(mode=0o755, parents=True, exist_ok=True)
    if mount.exists():
        try:
            return dict(status='workspace-mounted', mount=verify_mount(source, mount), windows_root=str(source), workspace=str(mount))
        except (ValueError, subprocess.CalledProcessError):
            if any(mount.iterdir()):
                raise ValueError('Existing nonempty mount destination needs explicit recovery')
    mount.mkdir(mode=0o700, exist_ok=True)
    if mount.is_symlink():
        raise ValueError('Mount destination is linked')
    os.chown(mount, user.pw_uid, user.pw_gid)
    command(['mount', '-t', 'drvfs', str(source), str(mount), '-o', f'metadata,uid={user.pw_uid},gid={user.pw_gid},umask=077'])
    info = verify_mount(source, mount)
    return dict(status='workspace-mounted', windows_root=str(source), workspace=str(mount), mount=info)


def preflight(args):
    if os.getuid() != args.uid or os.geteuid() == 0:
        raise ValueError('Run database preflight as its declared ordinary Linux user')
    source, visible, mount, user = identity(args)
    info = verify_mount(source, mount)
    if shutil.disk_usage(mount).free < args.reserve_free_gib * 1024**3:
        raise ValueError('D: reserve would be violated')
    work = mount / 'postgres-preflight'
    work.mkdir(mode=0o700)
    os.chmod(work, 0o700)
    if work.stat().st_mode & 0o777 != 0o700:
        raise ValueError('Private database permissions are unsupported on this mount')
    cpus = sorted(os.sched_getaffinity(0))[:2]
    os.sched_setaffinity(0, cpus)
    report = dict(schema='bst.wsl-workspace-preflight/v1', status='running', windows_root=str(source), workspace=str(mount),
                  mount=info, uid=os.getuid(), cpu_affinity=cpus, database_stopped=False, started_utc=datetime.now(timezone.utc).isoformat())
    receipt = work / 'preflight.json'
    data = work / 'database'
    pg = Path('/usr/lib/postgresql/18/bin')
    started = False
    before = time.monotonic()
    try:
        original = work / 'fsync-probe.tmp'
        with original.open('xb') as stream:
            stream.write(b'BST WSL D Temp fsync probe\n')
            stream.flush()
            os.fsync(stream.fileno())
        final = work / 'fsync-probe.txt'
        original.rename(final)
        directory = os.open(work, os.O_RDONLY | os.O_DIRECTORY)
        try:
            os.fsync(directory)
        finally:
            os.close(directory)
        if final.read_bytes() != b'BST WSL D Temp fsync probe\n':
            raise ValueError('Workspace fsync/rename readback failed')
        init = command([pg / 'initdb', '-D', data, '--no-locale', '--encoding=UTF8', '--auth-local=reject', '--auth-host=trust'], timeout=120)
        (work / 'initdb.log').write_text(init.stdout + init.stderr)
        with socket.socket() as probe:
            probe.bind(('127.0.0.1', 0))
            port = probe.getsockname()[1]
        options = f"-h 127.0.0.1 -p {port} -c unix_socket_directories='' -c shared_buffers=16MB -c work_mem=1MB -c maintenance_work_mem=16MB -c max_connections=10 -c max_worker_processes=0 -c max_parallel_workers=0 -c jit=off"
        command([pg / 'pg_ctl', '-D', data, '-l', work / 'postgres.log', '-o', options, '-w', '-t', '30', 'start'], timeout=40)
        started = True
        import psycopg2
        with psycopg2.connect(host='127.0.0.1', port=port, user=user.pw_name, dbname='postgres', connect_timeout=10) as db:
            with db.cursor() as cursor:
                cursor.execute('CREATE EXTENSION postgis')
                cursor.execute("SELECT version(), PostGIS_Full_Version(), ST_AsText(ST_Point(18.0686,59.3293)), current_setting('data_directory'), current_setting('unix_socket_directories')")
                version, postgis, point, directory, sockets = cursor.fetchone()
                if directory != str(data) or sockets:
                    raise ValueError('Database storage/socket configuration differs')
                report.update(postgresql=version, postgis=postgis, geometry_probe=point, data_directory=directory, port=port, unix_socket_directories=sockets)
        report['status'] = 'passed'
    except BaseException as error:
        report.update(status='failed', error=str(error))
        raise
    finally:
        if started or (data / 'postmaster.pid').exists():
            stop = subprocess.run([str(pg / 'pg_ctl'), '-D', str(data), '-m', 'fast', '-w', '-t', '30', 'stop'], capture_output=True, text=True, timeout=40)
            (work / 'stop.log').write_text(stop.stdout + stop.stderr)
            report['database_stopped'] = stop.returncode == 0 and not (data / 'postmaster.pid').exists()
        else:
            report['database_stopped'] = True
        report.update(elapsed_seconds=time.monotonic() - before, completed_utc=datetime.now(timezone.utc).isoformat())
        receipt.write_text(json.dumps(report, indent=2) + '\n')
        if report['status'] == 'passed' and not report['database_stopped']:
            raise RuntimeError('PostGIS preflight database did not close')
    return report


def unmount(args):
    if os.geteuid() != 0:
        raise ValueError('Use WSL --user root for narrow mount retirement')
    source, visible, mount, user = identity(args)
    verify_mount(source, mount)
    if (mount / 'postgres-preflight/database/postmaster.pid').exists():
        raise ValueError('The preflight database is still active')
    command(['umount', str(mount)])
    return dict(status='workspace-unmounted', windows_root=str(source), workspace=str(mount))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('mount', 'preflight', 'unmount'))
    parser.add_argument('--windows-root', required=True)
    parser.add_argument('--run-id', required=True)
    parser.add_argument('--uid', type=int, default=1000)
    parser.add_argument('--reserve-free-gib', type=int, default=700)
    args = parser.parse_args()
    if args.reserve_free_gib < 700:
        parser.error('Preserve the original D: reserve')
    if os.name != 'posix' or not Path('/proc/sys/fs/binfmt_misc/WSLInterop').exists():
        raise ValueError('This helper requires WSL')
    result = {'mount': prepare_mount, 'preflight': preflight, 'unmount': unmount}[args.action](args)
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
