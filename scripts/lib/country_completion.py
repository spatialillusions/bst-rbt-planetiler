"""Bounded identity checks before merging an identical-snapshot supplement."""
import hashlib
import json
from pathlib import Path
import osmium


def value(obj):
    kind = obj.type_str()
    result = {'kind': kind, 'id': obj.id, 'version': obj.version, 'deleted': obj.deleted,
              'changeset': obj.changeset, 'uid': obj.uid, 'user': obj.user,
              'timestamp': str(obj.timestamp), 'tags': sorted((t.k, t.v) for t in obj.tags)}
    if kind == 'n':
        result['location'] = [obj.location.x, obj.location.y]
    elif kind == 'w':
        if len(obj.nodes) > 100000:
            raise ValueError('Supplement way exceeds bounded reference inventory')
        result['nodes'] = [n.ref for n in obj.nodes]
    else:
        raise ValueError('Supplement must contain only requested ways and referenced nodes')
    return result


def digest(obj):
    return hashlib.sha256(json.dumps(value(obj), sort_keys=True, separators=(',', ':')).encode()).hexdigest()


def check_overlap(base, supplement, requested):
    if Path(supplement).stat().st_size > 64*1024**2 or not requested or len(requested) > 10000:
        raise ValueError('Supplement exceeds admitted bounded inventory')
    objects = {}; nodes = set(); referenced = set(); ways = set()
    for obj in osmium.FileProcessor(str(supplement)):
        key = (obj.type_str(), obj.id)
        if key in objects or len(objects) >= 250000:
            raise ValueError('Duplicate or excessive supplement objects')
        objects[key] = digest(obj)
        if key[0] == 'n': nodes.add(obj.id)
        else:
            ways.add(obj.id); referenced.update(n.ref for n in obj.nodes)
            if len(referenced) > 250000:
                raise ValueError('Supplement reference inventory exceeds limit')
    if ways != set(requested) or nodes != referenced:
        raise ValueError('Supplement must contain exactly requested ways and all their nodes')
    overlap = {'nodes': 0, 'ways': 0}; seen = set()
    # Numeric IDs may overlap between entity types; the typed key is decisive.
    ids = {key[1] for key in objects}
    for obj in osmium.FileProcessor(str(base), entities=osmium.osm.NODE | osmium.osm.WAY).with_filter(osmium.filter.IdFilter(ids)):
        key = (obj.type_str(), obj.id)
        if key not in objects: continue
        if key in seen or digest(obj) != objects[key]:
            raise ValueError('Overlapping OSM object has different content/version: '+str(key))
        seen.add(key)
        overlap['nodes' if key[0] == 'n' else 'ways'] += 1
    if overlap['ways']:
        raise ValueError('A reportedly missing way already exists in the base input')
    return {'supplement': {'nodes': len(nodes), 'ways': len(ways), 'relations': 0, 'changesets': 0},
            'identicalOverlap': overlap, 'requestedWays': sorted(requested),
            'newObjects': {'nodes': len(nodes)-overlap['nodes'], 'ways': len(ways), 'relations': 0, 'changesets': 0},
            'scope': 'Exact metadata/tags/coordinates/references for overlapping supplement objects; full-input counts checked separately'}
