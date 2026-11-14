"""Install the official per-user DuckDB CLI and signed spatial extension for ABT."""
import argparse
from datetime import datetime, timezone
import hashlib
import gzip
import json
import os
from pathlib import Path
import subprocess
import urllib.request
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--download-directory', type=Path, required=True)
    parser.add_argument('--version', default='1.5.6')
    args = parser.parse_args()
    if os.getuid() == 0:
        raise ValueError('Use the ordinary reference user')
    if args.version != '1.5.6':
        raise ValueError('Review the tool and extension compatibility before changing the pinned version')
    cache = args.download_directory.resolve()
    if not str(cache).startswith('/mnt/d/geodata/Temp/'):
        raise ValueError('Use a download directory under D:/geodata/Temp')
    cache.mkdir(parents=True, exist_ok=True)
    url = 'https://api.github.com/repos/duckdb/duckdb/releases/tags/v' + args.version
    request = urllib.request.Request(url, headers={'User-Agent': 'BST-reference-setup'})
    with urllib.request.urlopen(request, timeout=60) as response:
        release = json.load(response)
    asset = next(row for row in release['assets'] if row['name'] == 'duckdb_cli-linux-amd64.zip')
    digest = asset.get('digest', '')
    if not digest.startswith('sha256:'):
        raise ValueError('Official release asset digest is required')
    archive = cache / asset['name']
    if not archive.exists():
        temporary = archive.with_suffix('.partial')
        with urllib.request.urlopen(asset['browser_download_url'], timeout=60) as response, temporary.open('wb') as stream:
            while chunk := response.read(1024**2):
                stream.write(chunk)
        temporary.replace(archive)
    if archive.stat().st_size != asset['size'] or hashlib.sha256(archive.read_bytes()).hexdigest() != digest[7:]:
        raise ValueError('DuckDB release archive identity differs')
    install = Path.home() / '.local/share/bst-reference-tools/duckdb' / args.version
    install.mkdir(parents=True, exist_ok=True)
    target = install / 'duckdb'
    with zipfile.ZipFile(archive) as bundle:
        member = bundle.getinfo('duckdb')
        if member.file_size > 256 * 1024**2:
            raise ValueError('Unexpected CLI size')
        binary = bundle.read(member)
    if target.exists() and target.read_bytes() != binary:
        raise ValueError('Existing versioned CLI differs from official release')
    if not target.exists():
        temporary = install / 'duckdb.partial'
        temporary.write_bytes(binary)
        temporary.chmod(0o755)
        temporary.replace(target)
    link = Path.home() / '.local/bin/duckdb'
    link.parent.mkdir(parents=True, exist_ok=True)
    if not link.exists() and not link.is_symlink():
        link.symlink_to(target)
    version = subprocess.check_output([target, '--version'], text=True, timeout=30).strip()
    if args.version not in version:
        raise ValueError('Installed CLI version differs')
    platform = subprocess.check_output([target, '-init', '/dev/null', '-csv', '-noheader', '-c', 'PRAGMA platform'], text=True, timeout=30).strip()
    if platform != 'linux_amd64':
        raise ValueError('Unexpected CLI platform')
    extension_inputs = []
    for name in ['httpfs', 'spatial']:
        extension_url = f'https://extensions.duckdb.org/v{args.version}/{platform}/{name}.duckdb_extension.gz'
        compressed = cache / (name + '.duckdb_extension.gz')
        if not compressed.exists():
            request = urllib.request.Request(extension_url, headers={'User-Agent': 'DuckDB'})
            with urllib.request.urlopen(request, timeout=60) as response, compressed.open('wb') as stream:
                while chunk := response.read(1024**2):
                    stream.write(chunk)
        extension = cache / (name + '.duckdb_extension')
        with gzip.open(compressed, 'rb') as source, extension.open('wb') as destination:
            import shutil
            shutil.copyfileobj(source, destination)
        # DuckDB verifies the official extension signature when loading it.
        extension_inputs.append((name, extension))
    statements = []
    for name, extension in extension_inputs:
        filename = str(extension).replace("'", "''")
        statements.extend([f"INSTALL '{filename}'", f'LOAD {name}'])
    statements.append('SELECT ST_AsText(ST_Point(18.0686,59.3293))')
    result = subprocess.run([target, '-init', '/dev/null', '-csv', '-c', ';'.join(statements)], capture_output=True, text=True, timeout=180)
    if result.returncode or 'POINT (18.0686 59.3293)' not in result.stdout:
        raise RuntimeError(result.stderr or result.stdout)
    extensions = list((Path.home() / '.duckdb/extensions' / ('v' + args.version)).rglob('*.duckdb_extension'))
    report = dict(status='installed-and-spatial-qualified', cli=str(target), version=version, platform=platform,
                  archive_url=asset['browser_download_url'], archive_sha256=digest[7:], cli_sha256=hashlib.sha256(binary).hexdigest(),
                  extensions=[dict(path=str(p), bytes=p.stat().st_size, sha256=hashlib.sha256(p.read_bytes()).hexdigest()) for p in extensions],
                  spatial_probe=result.stdout, completed_utc=datetime.now(timezone.utc).isoformat())
    (install / 'installation.json').write_text(json.dumps(report, indent=2) + '\n')
    (cache / 'duckdb-installation.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
