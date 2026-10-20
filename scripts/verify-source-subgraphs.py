"""Compare two small, reference-complete OSM diagnostic subgraphs, ignoring PBF headers.
Run `osmium getid -r` first. No source exception is changed by this command.
"""
import argparse
import hashlib
import json
from pathlib import Path
import osmium


def fingerprint(path):
    if path.stat().st_size > 32*1024*1024:
        raise ValueError('Extract a small diagnostic subgraph first; do not load a planet here')
    objects = []
    for item in osmium.FileProcessor(str(path)):
        row = {'id':item.id,'tags':dict(item.tags),'version':item.version,'changeset':item.changeset,'uid':item.uid,'user':item.user,'timestamp':str(item.timestamp)}
        if item.is_node():
            row.update(type='node',coordinates=[item.location.lon,item.location.lat])
        elif item.is_way():
            row.update(type='way',nodes=[node.ref for node in item.nodes])
        else:
            row.update(type='relation',members=[(m.type,m.ref,m.role) for m in item.members])
        objects.append(row)
    objects.sort(key=lambda row:(row['type'],row['id']))
    encoded = json.dumps(objects,sort_keys=True,separators=(',',':'),ensure_ascii=False).encode('utf-8')
    return {'objects':len(objects),'sha256':hashlib.sha256(encoded).hexdigest()}


if __name__=='__main__':
    parser = argparse.ArgumentParser(); parser.add_argument('before',type=Path); parser.add_argument('after',type=Path); parser.add_argument('--output',type=Path); args = parser.parse_args()
    before,after = fingerprint(args.before),fingerprint(args.after)
    result = {'before':str(args.before),'after':str(args.after),'beforeFingerprint':before,'afterFingerprint':after,'equal':before==after,'included':'Object IDs/types, tags, node coordinates, way node lists, relation memberships/roles, versions, changesets, user IDs/names and timestamps.'}
    if args.output:
        args.output.parent.mkdir(parents=True,exist_ok=True); args.output.write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(result))
    raise SystemExit(0 if result['equal'] else 1)
