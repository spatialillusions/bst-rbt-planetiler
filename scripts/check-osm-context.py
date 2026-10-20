"""Disk-bounded required area/waterway member checks for sorted positive-ID OSM data."""
import argparse
import hashlib
import json
from pathlib import Path
import sqlite3
import uuid
import osmium

ROOT=Path(__file__).resolve().parents[1]
def sha(path):
    with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()
def matches(tags,mapping):return any(tags.get(key) is not None and ('__any__' in values or tags.get(key) in values) for key,values in mapping.items())
def check(source,work,maximum_database_bytes=8*1024**3):
    source=source.resolve();work=work.resolve();root=(ROOT/'test-output').resolve()
    if not work.is_relative_to(root):raise ValueError('Context scratch must be under test-output')
    work.mkdir(parents=True,exist_ok=True)
    area_file=ROOT/'config/osm-area-rules.json';river_file=ROOT/'config/osm-relation-member-rules.json'
    area_bytes=area_file.read_bytes();river_bytes=river_file.read_bytes();checker_sha=sha(Path(__file__))
    area_sha=hashlib.sha256(area_bytes).hexdigest();river_sha=hashlib.sha256(river_bytes).hexdigest()
    area_rules=json.loads(area_bytes.decode('utf-8-sig'));river_rule=next(r for r in json.loads(river_bytes.decode('utf-8-sig')) if r['table']=='waterway_relation')
    original=source.stat();database=work/('context-'+uuid.uuid4().hex+'.sqlite');store=sqlite3.connect(database)
    area_relations=river_relations=area_members=river_members=0
    try:
        store.executescript('PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF; PRAGMA cache_size=-65536; PRAGMA temp_store=FILE; CREATE TABLE relations(id INTEGER PRIMARY KEY,type TEXT,name TEXT); CREATE TABLE members(way INTEGER,relation INTEGER,role TEXT,kind INTEGER); CREATE TABLE needed(way INTEGER PRIMARY KEY); CREATE TABLE missing(way INTEGER PRIMARY KEY);')
        page_size=store.execute('PRAGMA page_size').fetchone()[0]
        store.execute('PRAGMA max_page_count='+str(maximum_database_bytes//page_size))
        batch=[]
        for relation in osmium.FileProcessor(str(source),entities=osmium.osm.RELATION):
            area=relation.tags.get('type') in ('multipolygon','boundary')
            required=area and any(matches(relation.tags,r['mapping']) for r in area_rules)
            river=matches(relation.tags,river_rule['mapping'])
            if not area and not river:continue
            area_relations+=int(area);river_relations+=int(river)
            store.execute('INSERT INTO relations VALUES(?,?,?)',(relation.id,relation.tags.get('type'),relation.tags.get('name')))
            for member in relation.members:
                if member.type!='w':continue
                kind=(1 if required else 0)|(2 if river and member.role in ('','main_stream') else 0)
                if not area and not kind:continue
                if member.ref<=0:raise ValueError('Global context checker requires positive OSM IDs')
                area_members+=int(bool(kind&1));river_members+=int(bool(kind&2))
                batch.append((member.ref,relation.id,member.role,kind))
                if len(batch)>=10000:
                    store.executemany('INSERT INTO members VALUES(?,?,?,?)',batch);batch.clear();store.commit()
                    if database.stat().st_size>maximum_database_bytes:raise RuntimeError('Context scratch exceeds its database budget; partition the input before retrying')
        if batch:store.executemany('INSERT INTO members VALUES(?,?,?,?)',batch)
        store.commit();store.execute('CREATE INDEX members_way ON members(way)');store.execute('INSERT INTO needed SELECT DISTINCT way FROM members');store.commit()
        required_ids=iter(store.execute('SELECT way FROM needed ORDER BY way'));current=next(required_ids,None);ways=0;last=0;missing=[]
        def absent(way):
            missing.append((way,))
            if len(missing)>=10000:store.executemany('INSERT INTO missing VALUES(?)',missing);missing.clear()
        for way in osmium.FileProcessor(str(source),entities=osmium.osm.WAY):
            if way.id<=last:raise ValueError('Global context checker requires sorted positive, unique way IDs')
            last=way.id;ways+=1
            while current is not None and current[0]<way.id:absent(current[0]);current=next(required_ids,None)
            if current is not None and current[0]==way.id:current=next(required_ids,None)
            if ways%1000000==0:print('Context checked ways='+str(ways),flush=True)
        while current is not None:absent(current[0]);current=next(required_ids,None)
        if missing:store.executemany('INSERT INTO missing VALUES(?)',missing)
        store.commit()
        def count(condition):return store.execute('SELECT count(*) FROM members m JOIN missing x USING(way) WHERE '+condition).fetchone()[0]
        area_missing=count('(kind&1)!=0');river_missing=count('(kind&2)!=0');ignored=count('kind=0')
        def examples(condition):return [dict(zip(['relation','way','role'],row)) for row in store.execute('SELECT relation,way,role FROM members m JOIN missing x USING(way) WHERE '+condition+' ORDER BY relation,way,role LIMIT 50')]
        area={'status':'incomplete' if area_missing else 'complete','areaRelations':area_relations,'ways':ways,'requiredWayMembers':area_members,'missingRequiredWayMembers':area_missing,'missingIgnoredWayMembers':ignored,'examples':examples('(kind&1)!=0')}
        missing_relations=[{'relation':r,'type':t,'name':n,'missingMembers':c} for r,t,n,c in store.execute('SELECT m.relation,r.type,r.name,count(*) FROM members m JOIN missing x USING(way) JOIN relations r ON r.id=m.relation WHERE (kind&2)!=0 GROUP BY m.relation ORDER BY m.relation LIMIT 100')]
        river={'status':'incomplete' if river_missing else 'complete','ways':ways,'matchedRelations':river_relations,'requiredWayMembers':river_members,'missingRequiredWayMembers':river_missing,'missingRelations':missing_relations,'missingRelationsCount':store.execute('SELECT count(DISTINCT m.relation) FROM members m JOIN missing x USING(way) WHERE (kind&2)!=0').fetchone()[0],'examples':examples('(kind&2)!=0'),'ruleSha256':river_sha,'note':'Conservatively requires closed-way members too; geometry eligibility is evaluated by the profile. Missing relation examples are capped at 100.'}
        digest=sha(source)
        if source.stat().st_size!=original.st_size or source.stat().st_mtime_ns!=original.st_mtime_ns:raise RuntimeError('Source changed during context checks')
        if sha(area_file)!=area_sha or sha(river_file)!=river_sha or sha(Path(__file__))!=checker_sha:raise RuntimeError('Context rules/checker changed during verification')
        for report in [area,river]:report.update(inputSha256=digest,inputBytes=original.st_size,checker='disk-bounded-merge-v1',checkerSha256=checker_sha,areaRulesSha256=area_sha,sqlitePageCacheBytes=64*1024*1024,maximumDatabaseBytes=maximum_database_bytes,scratchBytes=database.stat().st_size)
        return area,river
    finally:
        store.close()
        # Exact fresh scratch file only; failed reports retain source/native logs.
        if database.is_relative_to(root):database.unlink(missing_ok=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('input',type=Path);parser.add_argument('--work-directory',type=Path,required=True);parser.add_argument('--maximum-database-gib',type=float,default=8);args=parser.parse_args()
    if not 0<args.maximum_database_gib<=64:raise ValueError('Invalid context database budget')
    if not any(args.input.resolve().is_relative_to((ROOT/p).resolve()) for p in ['test-output','test-data/extracts']):raise ValueError('CLI reports require a generated input under test-output or test-data/extracts; original inputs remain read-only')
    area,river=check(args.input,args.work_directory,int(args.maximum_database_gib*1024**3))
    for suffix,report in [('.area-check.json',area),('.river-check.json',river)]:
        Path(str(args.input)+suffix).write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'area':area,'river':river}))
    raise SystemExit(0 if area['status']==river['status']=='complete' else 1)
