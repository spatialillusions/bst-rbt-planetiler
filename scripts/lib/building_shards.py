"""Transactional tile ownership assembly for independently generated buildings.

MVT payloads are copied intact. This is not a general layer-merging utility:
each stored tile must have exactly one owner, at every output zoom.
"""
import hashlib
import json
from pathlib import Path
import sqlite3
import struct


def file_sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'))


def validate_plan(plan):
    if plan.get('formatVersion') != 1 or plan.get('kind') != 'independent-building-ownership':
        raise ValueError('Unsupported independent-building plan')
    lo, hi, owner_zoom = plan['minzoom'], plan['maxzoom'], plan['ownershipZoom']
    if not 0 <= owner_zoom <= lo <= hi <= 13 or lo < 11:
        raise ValueError('Invalid building ownership/output zooms')
    if not 8 <= plan['haloPixelsAtMinimumZoom'] <= 64:
        raise ValueError('An 8-64 pixel source halo is required')
    expected = set()
    for z in range(lo, hi + 1):
        r = plan['tileRanges'][str(z)]
        if not 0 <= r['minX'] < r['maxX'] <= 2**z or not 0 <= r['minY'] < r['maxY'] <= 2**z:
            raise ValueError('Invalid SDK output tile range')
        factor = 2**(z - owner_zoom)
        columns=(r['maxX']-1)//factor-r['minX']//factor+1
        rows=(r['maxY']-1)//factor-r['minY']//factor+1
        if columns*rows>4096:
            raise ValueError('Plan exceeds the 4096-owner budget')
        expected.update((owner_zoom, x, y)
                        for x in range(r['minX'] // factor, (r['maxX'] - 1) // factor + 1)
                        for y in range(r['minY'] // factor, (r['maxY'] - 1) // factor + 1))
    actual = set()
    ids = set()
    for job in plan['jobs']:
        owner = tuple(job['owner'])
        if len(owner) != 3 or owner[0] != owner_zoom or job['id'] != f'z{owner[0]}_x{owner[1]}_y{owner[2]}':
            raise ValueError('Invalid ownership job ID')
        if owner in actual or job['id'] in ids:
            raise ValueError('Duplicate ownership job')
        actual.add(owner)
        ids.add(job['id'])
        selection = job['selection']
        if selection.get('formatVersion') != 1 or selection.get('purpose') != 'owned-building-shard':
            raise ValueError('Invalid job source selection')
    if not actual or len(actual) > 4096 or actual != expected:
        raise ValueError('Ownership jobs do not cover SDK output tile ranges exactly')
    return {job['id']: job for job in plan['jobs']}


def owns(plan, job, z, x, tms_y):
    if not plan['minzoom'] <= z <= plan['maxzoom']:
        return False
    y = 2**z - tms_y - 1
    r = plan['tileRanges'][str(z)]
    factor = 2**(z - job['owner'][0])
    return (r['minX'] <= x < r['maxX'] and r['minY'] <= y < r['maxY'] and
            x // factor == job['owner'][1] and y // factor == job['owner'][2])


class Assembly:
    def __init__(self, output, plan, signature):
        self.output = Path(output)
        self.plan = plan
        self.jobs = validate_plan(plan)
        self.output.parent.mkdir(parents=True, exist_ok=True)
        existed = self.output.exists()
        self.connection = sqlite3.connect(self.output)
        try:
            self.connection.executescript('PRAGMA journal_mode=DELETE; PRAGMA synchronous=FULL; PRAGMA cache_size=-65536; PRAGMA temp_store=FILE;')
            if existed:
                if self.connection.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
                    raise ValueError('Existing partial assembly is corrupt')
                actual = self.connection.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()
                if actual is None or actual[0] != canonical(signature):
                    raise ValueError('Existing assembly belongs to different frozen inputs/code')
                stored = self.connection.execute("SELECT value FROM _rbt_state WHERE key='plan'").fetchone()
                if stored is None or stored[0] != canonical(plan):
                    raise ValueError('Existing assembly plan differs')
                known = {row[0] for row in self.connection.execute('SELECT id FROM _rbt_shards')}
                if not known <= self.jobs.keys():
                    raise ValueError('Assembly contains unknown committed owners')
            else:
                self.connection.executescript('CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT); CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB NOT NULL,PRIMARY KEY(zoom_level,tile_column,tile_row)); CREATE TABLE _rbt_state(key TEXT PRIMARY KEY,value TEXT); CREATE TABLE _rbt_shards(id TEXT PRIMARY KEY,tiles INTEGER NOT NULL,evidence TEXT NOT NULL,tile_digest TEXT NOT NULL);')
                self.connection.executemany('INSERT INTO _rbt_state VALUES(?,?)', [('signature', canonical(signature)), ('plan', canonical(plan))])
                self.connection.commit()
        except BaseException:
            self.connection.close()
            raise

    def completed(self):
        return {row[0]: {'tiles': row[1], 'evidence': json.loads(row[2]), 'tileDigest':row[3]}
                for row in self.connection.execute('SELECT id,tiles,evidence,tile_digest FROM _rbt_shards ORDER BY id')}

    def ingest(self, job_id, archive, evidence, maximum_bytes=None, guard=None):
        if job_id not in self.jobs:
            raise ValueError('Unknown shard owner')
        existing = self.completed().get(job_id)
        if existing:
            if existing['evidence'] != evidence:
                raise ValueError('Completed owner has different evidence')
            return existing['tiles']
        source_path = Path(archive).resolve()
        if source_path == self.output.resolve():
            raise ValueError('Source shard and assembly must differ')
        before = source_path.stat()
        if evidence.get('archiveSha256') != file_sha(source_path):
            raise ValueError('Source shard SHA differs from verified evidence')
        source = sqlite3.connect(source_path.as_uri() + '?mode=ro', uri=True)
        count = 0
        digest=hashlib.sha256()
        try:
            if maximum_bytes is not None:
                pages=maximum_bytes//self.connection.execute('PRAGMA page_size').fetchone()[0]
                if pages<1:
                    raise ValueError('Assembly byte budget is smaller than one SQLite page')
                self.connection.execute('PRAGMA max_page_count='+str(pages))
            # The tile inserts and owner marker commit together. A crash leaves
            # either the entire owner or none of it, including an empty owner.
            with self.connection:
                for z, x, t, data in source.execute('SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row'):
                    if not self.owns(job_id, z, x, t):
                        continue
                    self.connection.execute('INSERT INTO tiles VALUES(?,?,?,?)', (z, x, t, data))
                    digest.update(struct.pack('>iiiQ',z,x,t,len(data)));digest.update(data)
                    count += 1
                    if guard is not None and count%128==0:guard()
                    if maximum_bytes is not None and count % 128 == 0 and self.output.stat().st_size > maximum_bytes:
                        raise ValueError('Assembly output exceeds configured byte budget')
                if source_path.stat().st_size != before.st_size or source_path.stat().st_mtime_ns != before.st_mtime_ns:
                    raise ValueError('Source shard changed during assembly')
                self.connection.execute('INSERT INTO _rbt_shards VALUES(?,?,?,?)', (job_id, count, canonical(evidence),digest.hexdigest()))
                if maximum_bytes is not None and self.output.stat().st_size > maximum_bytes:
                    raise ValueError('Assembly output exceeds configured byte budget')
        finally:
            source.close()
        return count

    def verify_contents(self):
        expected=self.completed();digests={key:hashlib.sha256() for key in expected};counts={key:0 for key in expected}
        oz=self.plan['ownershipZoom']
        for z,x,t,data in self.connection.execute('SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row'):
            if not self.plan['minzoom']<=z<=self.plan['maxzoom']:raise ValueError('Unexpected output tile zoom')
            factor=2**(z-oz);job_id=f'z{oz}_x{x//factor}_y{(2**z-t-1)//factor}'
            if job_id not in expected or not self.owns(job_id,z,x,t):raise ValueError('Assembly contains an uncommitted/out-of-scope tile')
            digests[job_id].update(struct.pack('>iiiQ',z,x,t,len(data)));digests[job_id].update(data);counts[job_id]+=1
        for key,row in expected.items():
            if counts[key]!=row['tiles'] or digests[key].hexdigest()!=row['tileDigest']:raise ValueError('Committed owner tile bytes changed: '+key)

    def owns(self, job_id, z, x, tms_y):
        return owns(self.plan, self.jobs[job_id], z, x, tms_y)

    def finalize_metadata(self, attribution, licenses):
        completed = self.completed()
        if set(completed) != self.jobs.keys():
            raise ValueError('Cannot finalize: ownership jobs remain incomplete')
        total = self.connection.execute('SELECT count(*) FROM tiles').fetchone()[0]
        if total != sum(row['tiles'] for row in completed.values()):
            raise ValueError('Committed owner tile counts do not match assembly')
        bounds = self.plan['outputBounds']
        layer = {'id': 'building_polygon', 'minzoom': self.plan['minzoom'], 'maxzoom': self.plan['maxzoom'],
                 'fields': {'area': 'Number', 'subtype': 'String', 'class': 'String', 'has_parts': 'Boolean', 'height': 'Number'}}
        metadata = {'name': 'Planetiler RBT development buildings', 'format': 'pbf', 'compression': 'gzip', 'type': 'baselayer',
                    'version': '0.1.0', 'minzoom': str(self.plan['minzoom']), 'maxzoom': str(self.plan['maxzoom']),
                    'bounds': ','.join(map(str, bounds)),
                    'center': ','.join(map(str, [(bounds[0] + bounds[2]) / 2, (bounds[1] + bounds[3]) / 2, self.plan['minzoom']])),
                    'json': canonical({'vector_layers': [layer]}), 'attribution': attribution, 'license': canonical(licenses),
                    'rbt:status': 'partial-development', 'rbt:implemented_layers': 'building_polygon',
                    'rbt:building_owned_shard': 'false', 'rbt:assembly': 'unique-tile-ownership',
                    'rbt:known_gaps': 'Building stage only; other 58 base layers and contours absent. Global/RBT parity requires separate evidence.'}
        with self.connection:
            self.connection.executemany('INSERT OR REPLACE INTO metadata VALUES(?,?)', metadata.items())
            self.connection.execute("INSERT OR REPLACE INTO _rbt_state VALUES('assemblyStatus','all-owners-committed')")
        return {'tiles': total, 'owners': len(completed), 'emptyOwners': [k for k, v in completed.items() if not v['tiles']]}

    def close(self):
        self.connection.close()

    def __enter__(self):
        return self

    def __exit__(self, *unused):
        self.close()
