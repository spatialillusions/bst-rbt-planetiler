"""Check required waterway relation member context in small regional extracts.
The way-ID set is regional-only; do not use this checker on the full planet.
"""
import argparse
import hashlib
import json
from pathlib import Path
import osmium

ROOT = Path(__file__).resolve().parents[1]


def check(path):
    file = ROOT/'config/osm-relation-member-rules.json'
    rule = next(item for item in json.loads(file.read_text(encoding='utf-8')) if item['table']=='waterway_relation')
    ways = set(); examples = []; missing = 0; matched = 0; retained_members = 0; incomplete_relations = []
    for item in osmium.FileProcessor(str(path),entities=osmium.osm.WAY|osmium.osm.RELATION):
        if item.is_way():
            ways.add(item.id)
        elif any(item.tags.get(key) is not None and ('__any__' in choices or item.tags.get(key) in choices) for key,choices in rule['mapping'].items()):
            matched += 1
            relation_missing = 0
            for member in item.members:
                if member.type=='w' and member.role in ('','main_stream'):
                    retained_members += 1
                    if member.ref not in ways:
                        missing += 1
                        relation_missing += 1
                        if len(examples)<50:
                            examples.append({'relation':item.id,'way':member.ref,'role':member.role})
            if relation_missing:
                incomplete_relations.append({'relation':item.id,'type':item.tags.get('type'),'name':item.tags.get('name'),'missingMembers':relation_missing})
    with path.open('rb') as stream:
        input_sha = hashlib.file_digest(stream,'sha256').hexdigest()
    return {'status':'complete' if not missing else 'incomplete','inputSha256':input_sha,'inputBytes':path.stat().st_size,'ways':len(ways),'matchedRelations':matched,'requiredWayMembers':retained_members,'missingRequiredWayMembers':missing,'missingRelations':incomplete_relations,'examples':examples,'ruleSha256':hashlib.sha256(file.read_bytes()).hexdigest(),'note':'Conservatively requires closed-way members too; geometry eligibility is evaluated by the profile.'}


if __name__=='__main__':
    parser = argparse.ArgumentParser(); parser.add_argument('input',type=Path); args = parser.parse_args()
    report = check(args.input)
    Path(str(args.input)+'.river-check.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(report))
    raise SystemExit(0 if report['status']=='complete' else 1)
