"""Snapshot committed building owners with short source reads and exact digests.

The source coordinator may append other owners or rename its completed database.
It must never change a committed owner. No source transaction spans a page read.
"""
import copy
import hashlib
import json
import math
from pathlib import Path
import sqlite3
import struct
import time
from lib.building_shards import canonical, owns, validate_plan


def require_source_manifest(pins,path,expected,sha):
    """Resolve known filesystem aliases while retaining one exact parent pin."""
    path=Path(path).resolve()
    matches=[digest for name,digest in pins.items() if Path(name).resolve()==path]
    if matches!=[expected] or sha(path)!=expected:
        raise ValueError('Parent building source manifest differs or has ambiguous aliases')


def validation_report_argument(path,root):
    """Use the approved logical output root for an older frozen validator.

    Older JARs check the lexical repository prefix. Validate the real target
    first so translating its known junction never permits an escaped output.
    """
    root=Path(root).resolve();allowed=(root/'test-output').resolve();path=Path(path).resolve()
    if path==allowed or not path.is_relative_to(allowed):raise ValueError('Validation report escaped generated output root')
    return root/'test-output'/path.relative_to(allowed)


def subset_plan(parent, selected):
    jobs = validate_plan(parent)
    if not selected or len(selected) != len(set(selected)) or not set(selected) <= jobs.keys():
        raise ValueError('Select distinct known building owners')
    chosen = [jobs[key] for key in sorted(selected)]
    xs = [job['owner'][1] for job in chosen]
    ys = [job['owner'][2] for job in chosen]
    oz = parent['ownershipZoom']
    if len(selected) != (max(xs)-min(xs)+1)*(max(ys)-min(ys)+1):
        raise ValueError('Selected owners must form one complete rectangle')
    result = copy.deepcopy(parent)
    result['jobs'] = chosen
    for z in range(parent['minzoom'], parent['maxzoom']+1):
        factor = 2**(z-oz)
        original = parent['tileRanges'][str(z)]
        result['tileRanges'][str(z)] = {
            'minX': max(original['minX'], min(xs)*factor),
            'maxX': min(original['maxX'], (max(xs)+1)*factor),
            'minY': max(original['minY'], min(ys)*factor),
            'maxY': min(original['maxY'], (max(ys)+1)*factor)}
    # Actual exported tile-cell bounds, not the smaller country's display box.
    r = result['tileRanges'][str(parent['minzoom'])]
    scale = 2**parent['minzoom']
    latitude = lambda y: math.degrees(math.atan(math.sinh(math.pi*(1-2*y/scale))))
    result['outputBounds'] = [r['minX']/scale*360-180, latitude(r['maxY']),
                              r['maxX']/scale*360-180, latitude(r['minY'])]
    result['limitations'] = list(result.get('limitations', [])) + [
        'Complete selected owner rectangle only; not the whole parent plan or a clipped country polygon.']
    validate_plan(result)
    return result


class CommittedReader:
    def __init__(self, paths, guard=lambda: None, page_rows=8, maximum_tile_bytes=32*1024**2):
        self.paths = [Path(p).resolve() for p in paths]
        if len(self.paths) != len(set(self.paths)) or not self.paths or not 1 <= page_rows <= 32 or not 1 <= maximum_tile_bytes <= 32*1024**2:
            raise ValueError('Use distinct source paths and bounded pages')
        self.guard, self.page_rows = guard, page_rows
        self.maximum_tile_bytes = maximum_tile_bytes
        self.file_id = None
        self.maximum_read_seconds = 0.0
        self.queries = 0

    def query(self, sql, parameters=()):
        # fetchall consumes the bounded result and releases its read lock before
        # returning. Hashing/output writes/callbacks never run under that lock.
        deadline = time.monotonic()+30
        while True:
            self.guard()
            present = [path for path in self.paths if path.exists()]
            if len(present) != 1:
                if time.monotonic() >= deadline:
                    raise ValueError('Source assembly path is missing or ambiguous')
                time.sleep(.05)
                continue
            path = present[0]
            try:
                identity = (path.stat().st_dev, path.stat().st_ino)
                if not identity[1] or self.file_id is not None and identity != self.file_id:
                    raise ValueError('Source assembly file identity changed')
                started = time.monotonic()
                connection = sqlite3.connect(path.as_uri()+'?mode=ro', uri=True, timeout=.05, isolation_level=None)
                try:
                    connection.execute('PRAGMA query_only=ON')
                    connection.execute('PRAGMA cache_size=-1024')
                    rows = connection.execute(sql, parameters).fetchall()
                finally:
                    connection.close()
                self.maximum_read_seconds = max(self.maximum_read_seconds, time.monotonic()-started)
                self.queries += 1
                if (path.stat().st_dev, path.stat().st_ino) != identity:
                    raise ValueError('Source assembly replaced during read')
                self.file_id = identity
                return rows
            except FileNotFoundError:
                # Atomic final rename can race this one short read. Re-resolve
                # only the explicitly allowed names and verify the file ID.
                if time.monotonic() >= deadline:
                    raise
            except sqlite3.OperationalError as error:
                if not any(word in str(error).lower() for word in ['locked', 'busy', 'unable to open']) or time.monotonic() >= deadline:
                    raise
            time.sleep(.05)

    def state(self):
        return dict(self.query("SELECT key,value FROM _rbt_state WHERE key IN ('signature','plan')"))

    def owners(self, selected):
        rows = self.query('SELECT id,tiles,evidence,tile_digest FROM _rbt_shards WHERE id IN ('+
                          ','.join('?' for _ in selected)+') ORDER BY id', selected)
        result = {row[0]: {'tiles': row[1], 'evidence': row[2], 'tileDigest': row[3]} for row in rows}
        if set(result) != set(selected):
            raise ValueError('A selected owner is not transactionally committed')
        return result

    def tiles(self, plan, job):
        for z in range(plan['minzoom'], plan['maxzoom']+1):
            factor = 2**(z-plan['ownershipZoom'])
            r = plan['tileRanges'][str(z)]
            min_x, max_x = max(r['minX'], job['owner'][1]*factor), min(r['maxX'], (job['owner'][1]+1)*factor)
            north, south = max(r['minY'], job['owner'][2]*factor), min(r['maxY'], (job['owner'][2]+1)*factor)
            min_t, max_t = 2**z-south, 2**z-north-1
            for x in range(min_x, max_x):
                cursor = min_t
                while cursor <= max_t:
                    page = self.query('SELECT zoom_level,tile_column,tile_row,CASE WHEN length(tile_data)<=? THEN tile_data ELSE NULL END FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row BETWEEN ? AND ? ORDER BY tile_row LIMIT ?',
                                      (self.maximum_tile_bytes, z, x, cursor, max_t, self.page_rows))
                    if not page:
                        break
                    if any(row[3] is None for row in page):
                        raise ValueError('Source tile exceeds bounded copy-page budget')
                    yield from page
                    cursor = page[-1][2]+1


def copy_owner(reader, assembly, job_id, expected, maximum_bytes, guard=lambda: None):
    digest = hashlib.sha256()
    count = 0
    # Destination transaction only. Failed/partial owner copies roll back.
    with assembly.connection:
        for z, x, t, data in reader.tiles(assembly.plan, assembly.jobs[job_id]):
            if not assembly.owns(job_id, z, x, t):
                raise ValueError('Source page escaped selected ownership')
            assembly.connection.execute('INSERT INTO tiles VALUES(?,?,?,?)', (z, x, t, data))
            digest.update(struct.pack('>iiiQ', z, x, t, len(data))); digest.update(data)
            count += 1
            if count % 128 == 0:
                guard()
                if assembly.output.stat().st_size > maximum_bytes:
                    raise ValueError('Owner export exceeded byte budget')
        if count != expected['tiles'] or digest.hexdigest() != expected['tileDigest']:
            raise ValueError('Copied owner tile count/digest differs: '+job_id)
        if reader.owners([job_id])[job_id] != expected:
            raise ValueError('Committed source owner changed during copy')
        assembly.connection.execute('INSERT INTO _rbt_shards VALUES(?,?,?,?)',
                                    (job_id, count, expected['evidence'], expected['tileDigest']))
    return count


def verify_subset_context(connection, state, metadata, sha):
    """Verify a published subset without reopening its mutable parent database."""
    from lib.family_proofs import read, verified
    declaration = state['sourceExport']
    snapshot = read(verified(declaration['snapshot'], declaration['snapshotSha256'], sha))
    parent = json.loads(snapshot['sourceState']['plan'])
    selected = sorted(snapshot['owners'])
    plan = subset_plan(parent, selected)
    expected = snapshot['request']
    if declaration.get('kind') != 'verified-committed-owner-subset-v1' or state['ownership']['parentOwners'] != len(parent['jobs']):
        raise ValueError('Unsupported selected owner provenance')
    if hashlib.sha256(snapshot['sourceState']['signature'].encode()).hexdigest() != expected['parentSignatureSha256'] or hashlib.sha256(snapshot['sourceState']['plan'].encode()).hexdigest() != expected['parentPlanCanonicalSha256']:
        raise ValueError('Selected owner parent signature/plan differs')
    if sorted(expected['owners']) != selected or metadata.get('rbt:ownership_scope') != 'complete-selected-owner-plan':
        raise ValueError('Selected owner scope differs')
    if dict(connection.execute("SELECT key,value FROM _rbt_state WHERE key IN ('signature','plan')")) != {'signature': canonical(state['signature']), 'plan': canonical(plan)}:
        raise ValueError('Selected owner output state differs')
    for item in snapshot['sourcePinCopies']:
        verified(item['copy'], item['sha256'], sha)
    original_pins = json.loads(snapshot['sourceState']['signature'])['pins']
    if {item['original']: item['sha256'] for item in snapshot['sourcePinCopies']} != original_pins:
        raise ValueError('Selected owner source runtime copies differ')
    profiles = [digest for path, digest in original_pins.items() if path.replace('\\', '/').endswith('/frozen-profile.jar')]
    if profiles != [state['profileArtifactSha256']] or profiles != [expected['profileArtifactSha256']]:
        raise ValueError('Selected owner source profile differs')
    resource = read(verified(declaration['memoryReceipt'], declaration['memoryReceiptSha256'], sha))
    if resource.get('status') != 'complete' or resource.get('exitCode') != 0 or resource.get('kernel', {}).get('limitFlags') != 0x2200 or resource['kernel'].get('aggregateCommitLimitBytes') != 4*1024**3:
        raise ValueError('Selected owner validation resource proof differs')
    stored = {row[0]: {'tiles': row[1], 'evidence': row[2], 'tileDigest': row[3]}
              for row in connection.execute('SELECT id,tiles,evidence,tile_digest FROM _rbt_shards')}
    if stored != snapshot['owners']:
        raise ValueError('Selected owner markers differ from committed source snapshot')
    jobs = validate_plan(plan)
    counts = {key: 0 for key in selected}
    digests = {key: hashlib.sha256() for key in selected}
    for z, x, t, data in connection.execute('SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row'):
        if not plan['minzoom'] <= z <= plan['maxzoom']:
            raise ValueError('Selected owner tile zoom differs')
        factor = 2**(z-plan['ownershipZoom'])
        key = f"z{plan['ownershipZoom']}_x{x//factor}_y{(2**z-t-1)//factor}"
        if key not in jobs or not owns(plan, jobs[key], z, x, t):
            raise ValueError('Selected owner contains unowned tile')
        digests[key].update(struct.pack('>iiiQ', z, x, t, len(data))); digests[key].update(data)
        counts[key] += 1
    if any(counts[key] != stored[key]['tiles'] or digests[key].hexdigest() != stored[key]['tileDigest'] for key in selected):
        raise ValueError('Selected owner tile payload/count differs')
    if list(map(float, metadata['bounds'].split(','))) != plan['outputBounds']:
        raise ValueError('Selected owner geographic bounds differ')
    return {'scope': 'complete-selected-owner-plan', 'owners': len(selected), 'ownerIds': selected,
            'parentOwners': len(parent['jobs']), 'parentPlanCanonicalSha256': expected['parentPlanCanonicalSha256'],
            'comparisonBounds': expected['comparisonBounds'], 'note': 'Whole owner cells, not clipped country geometry or the complete planet.'}
