"""Verified immutable urban-ingest content and explicit join-only recovery."""
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import struct
import shutil
import stat
from contextlib import contextmanager

SCHEMA = 'bst.abt220.urban-ingest/v1'
RECIPE = 'abt220.global-urban-opening/v1'
UPSTREAM = '9f1f2a3e90176be19f5b8acc398a1123bb140654'
LEGACY_IMPLEMENTATION = 'cbb1c206388db2c2c5c18e88d6d37f0b14579a6cdefa3173e61ac8b9132e7c7a'


def pin(path):
    path = Path(path).resolve(strict=True)
    with path.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    return dict(path=str(path),bytes=path.stat().st_size,sha256=digest)


def verify(row):
    if pin(row['path']) != row:
        raise ValueError('Pinned urban-ingest dependency changed')


def publish(path, value):
    path = Path(path)
    temporary = path.with_name(path.name+'.partial')
    with temporary.open('x',encoding='utf-8') as stream:
        json.dump(value,stream,indent=2)
        stream.flush()
        os.fsync(stream.fileno())
    os.replace(temporary,path)


def content(db):
    """Hash stable features and Rtree content, excluding traversal state."""
    columns = db.execute('PRAGMA table_info(features)').fetchall()
    if [(row[1],row[2]) for row in columns] != [('id','INTEGER'),('g','BLOB'),('seen','INTEGER')]:
        raise ValueError('Unsupported urban-ingest feature schema')
    sql = db.execute("SELECT sql FROM sqlite_master WHERE name='bounds'").fetchone()
    if sql is None or 'using rtree(id,xmin,xmax,ymin,ymax)' not in ' '.join(sql[0].lower().split()):
        raise ValueError('Unsupported urban-ingest Rtree schema')
    digest = hashlib.sha256()
    count = geometry_bytes = 0
    for ident,raw in db.execute('SELECT id,g FROM features ORDER BY id'):
        count += 1
        if ident != count or not isinstance(raw,bytes):
            raise ValueError('Complete sequential urban-ingest feature IDs required')
        digest.update(struct.pack('<QQ',ident,len(raw)))
        digest.update(raw)
        geometry_bytes += len(raw)
    bounds_count = 0
    for row in db.execute('SELECT id,xmin,xmax,ymin,ymax FROM bounds ORDER BY id'):
        bounds_count += 1
        if row[0] != bounds_count:
            raise ValueError('Complete sequential urban-ingest bounds required')
        digest.update(struct.pack('<Qdddd',*row))
    if bounds_count != count:
        raise ValueError('Urban-ingest feature and bounds counts differ')
    return dict(sha256=digest.hexdigest(),features=count,geometry_bytes=geometry_bytes,
                schema='features(id INTEGER PRIMARY KEY,g BLOB,seen INTEGER DEFAULT 0)+rtree(id,xmin,xmax,ymin,ymax)')


def bindings(extract, extract_receipt):
    verify(extract)
    verify(extract_receipt)
    receipt = json.loads(Path(extract_receipt['path']).read_text(encoding='utf-8-sig'))
    if (receipt.get('status') != 'complete' or receipt.get('schema') != 'abt.overture-landcover-extract/v1'
        or receipt.get('upstreamCommit') != UPSTREAM or receipt.get('source') != 'fresh-raw-parquet'
        or receipt.get('product') != 'base/land_cover' or receipt.get('sha256') != extract['sha256']
        or receipt.get('bytes') != extract['bytes']):
        raise ValueError('Complete compatible urban-ingest extraction receipt required')
    return dict(extract=extract,extract_receipt=extract_receipt)


def checkpoint(db, store, output, source, producer_code, maximum, *, closed_evidence=None, legacy=False):
    bindings(**source)
    verify(producer_code)
    evidence = closed_evidence or []
    for row in evidence:
        verify(row)
    if legacy:
        if producer_code['sha256'] != LEGACY_IMPLEMENTATION or not evidence:
            raise ValueError('Recognized legacy scientific code and closed-run evidence required')
        if db.execute("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='queue'").fetchone()[0] != 1:
            raise ValueError('Legacy committed post-ingest queue marker required')
    elif db.execute('SELECT count(*) FROM features WHERE seen<>0').fetchone()[0]:
        raise ValueError('Fresh checkpoint requires completely unvisited ingest')
    value = dict(schema=SCHEMA,status='complete',recipe=RECIPE,upstream_commit=UPSTREAM,
                 store=str(Path(store).resolve(strict=True)),content=content(db),source=source,
                 producer_code=producer_code,max_component_vertices=maximum,
                 evidence_kind='legacy-closed-post-ingest-queue' if legacy else 'producer-committed-ingest',
                 closed_evidence=evidence)
    publish(output,value)
    return value


@contextmanager
def readable_store(path, destination):
    """Recover a closed hot journal on an owned copy while preserving its source."""
    path = Path(path).resolve(strict=True)
    source = sqlite3.connect(path.as_uri()+'?mode=ro',uri=True)
    copied = []
    try:
        try:
            source.execute('SELECT name FROM sqlite_master LIMIT 1').fetchone()
        except sqlite3.OperationalError as error:
            journal = Path(str(path)+'-journal')
            if (getattr(error,'sqlite_errorcode',0) & 255 != sqlite3.SQLITE_READONLY
                    or not journal.is_file() or Path(str(path)+'-wal').exists()):
                raise
            source.close()
            scratch = Path(str(destination)+'.source-copy')
            members = [path,journal]
            snapshots = {}
            for member in members:
                info = member.lstat()
                if not stat.S_ISREG(info.st_mode) or getattr(info,'st_file_attributes',0) & 0x400:
                    raise ValueError('Ordinary closed SQLite store files required')
                snapshots[member] = (info.st_dev,info.st_ino,info.st_size,info.st_mtime_ns)
                target = Path(str(scratch)+str(member)[len(str(path)):])
                if target.exists():
                    raise ValueError('Fresh owned SQLite recovery copy required')
                with member.open('rb') as incoming, target.open('xb') as outgoing:
                    copied.append(target)
                    shutil.copyfileobj(incoming,outgoing)
            for member,before in snapshots.items():
                info = member.stat()
                if before != (info.st_dev,info.st_ino,info.st_size,info.st_mtime_ns):
                    raise ValueError('SQLite source changed while copying its closed journal')
            if not journal.exists() or Path(str(path)+'-wal').exists():
                raise ValueError('SQLite source journal membership changed')
            source = sqlite3.connect(scratch)
            source.execute('SELECT name FROM sqlite_master LIMIT 1').fetchone()
        yield source
    finally:
        source.close()
        for temporary in reversed(copied):
            if temporary.exists():
                temporary.unlink()


def recover(receipt_path, destination, expected_source, maximum):
    receipt = json.loads(Path(receipt_path).read_text(encoding='utf-8-sig'))
    if (receipt.get('schema') != SCHEMA or receipt.get('status') != 'complete'
        or receipt.get('recipe') != RECIPE or receipt.get('upstream_commit') != UPSTREAM
        or receipt.get('max_component_vertices') != maximum or receipt.get('source') != expected_source
        or receipt.get('evidence_kind') not in ('legacy-closed-post-ingest-queue','producer-committed-ingest')):
        raise ValueError('Compatible explicit complete urban-ingest receipt required')
    bindings(**expected_source)
    verify(receipt['producer_code'])
    for row in receipt['closed_evidence']:
        verify(row)
    if receipt['evidence_kind']=='legacy-closed-post-ingest-queue' and (
        receipt['producer_code']['sha256']!=LEGACY_IMPLEMENTATION or not receipt['closed_evidence']):
        raise ValueError('Legacy urban-ingest attestation lacks recognized producer/evidence')
    destination = Path(destination)
    if destination.exists():
        raise ValueError('Fresh owned recovery store required')
    db = None
    try:
        with readable_store(receipt['store'], destination) as source:
            source.execute('PRAGMA query_only=ON')
            source.execute('BEGIN')
            if content(source) != receipt['content']:
                raise ValueError('Urban-ingest store content changed')
            db = sqlite3.connect(destination)
            source.backup(db)
        if db.execute('PRAGMA quick_check').fetchall() != [('ok',)]:
            raise ValueError('Recovered urban-ingest store failed SQLite checks')
        db.execute('UPDATE features SET seen=0')
        db.execute('DROP TABLE IF EXISTS queue')
        db.execute('DROP INDEX IF EXISTS unseen_features')
        db.commit()
        db.execute('PRAGMA cache_size=-32768')
        db.execute('PRAGMA temp_store=FILE')
        return db
    except BaseException:
        if db is not None:
            db.close()
        raise
