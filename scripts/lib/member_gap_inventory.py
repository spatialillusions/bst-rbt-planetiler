"""Portable, bounded reproduction of complete area/waterway gap lists.

Native entity/ID filters ensure Python receives selected objects only. Capped
audit examples are rejected rather than interpreted as a complete inventory.
"""
from collections import Counter
from pathlib import Path
import math
import re
import sys

MAX_RELATIONS=100
MAX_MEMBERS=10000
MAX_WAYS=10000


def examples(area,river,source_sha,source_bytes,checker_sha,area_sha,river_sha):
    result={}
    for kind,report in [('area',area),('waterway',river)]:
        count=report.get('missingRequiredWayMembers');rows=report.get('examples',[])
        if (type(count) is not int or count<0 or not isinstance(rows,list) or len(rows)!=count
            or report.get('status')!=('incomplete' if count else 'complete')
            or report.get('inputSha256')!=source_sha or report.get('inputBytes')!=source_bytes
            or report.get('checker')!='disk-bounded-merge-v1' or report.get('checkerSha256')!=checker_sha
            or report.get('areaRulesSha256')!=area_sha):
            raise ValueError('Require complete uncapped same-source area/waterway audit examples')
        keys=[]
        for row in rows:
            if (set(row)!={'relation','way','role'} or any(type(row.get(key)) is not int or row[key]<=0 for key in ['relation','way'])
                or not isinstance(row['role'],str)):raise ValueError('Invalid positive typed gap inventory')
            keys.append((row['relation'],row['way'],row['role']))
        result[kind]=Counter(keys)
    if river.get('ruleSha256')!=river_sha:raise ValueError('Waterway audit uses different mapping rules')
    counts=Counter()
    for (rid,way,role),count in result['waterway'].items():counts[rid]+=count
    summaries=river.get('missingRelations',[])
    if (river.get('missingRelationsCount')!=len(summaries) or len(summaries)!=len(counts)
        or len({row['relation'] for row in summaries})!=len(summaries)
        or any(counts.get(row['relation'])!=row['missingMembers'] for row in summaries)):
        raise ValueError('Waterway relation summary differs from complete examples')
    ids={rid for values in result.values() for rid,way,role in values}
    if not ids or len(ids)>MAX_RELATIONS:raise ValueError('Missing relation inventory exceeds admitted bounds')
    return result


def relations(path,ids):
    import osmium
    result={};members=0
    for relation in osmium.FileProcessor(str(path),entities=osmium.osm.RELATION).with_filter(osmium.filter.IdFilter(ids)):
        if relation.id in result:raise ValueError('Repeated selected relation version')
        members+=len(relation.members)
        if members>MAX_MEMBERS:raise ValueError('Selected relation membership exceeds bounded inventory')
        result[relation.id]={'id':relation.id,'version':relation.version,'deleted':relation.deleted,
                             'changeset':relation.changeset,'uid':relation.uid,'user':relation.user,'timestamp':str(relation.timestamp),
                             'tags':[(tag.k,tag.v) for tag in relation.tags],
                             'members':[(member.type,member.ref,member.role) for member in relation.members]}
    if set(result)!=set(ids):raise ValueError('Selected relation is absent from snapshot')
    return result


def required(relations,area_rules,river_rule):
    def matches(tags,mapping):return any(key in tags and ('__any__' in values or tags[key] in values) for key,values in mapping.items())
    result={'area':Counter(),'waterway':Counter()}
    for rid,relation in relations.items():
        tags=dict(relation['tags'])
        area=tags.get('type') in ['multipolygon','boundary'] and any(matches(tags,row['mapping']) for row in area_rules)
        river=matches(tags,river_rule['mapping'])
        for kind,ref,role in relation['members']:
            if kind!='w':continue
            if ref<=0:raise ValueError('Require positive source member IDs')
            if area:result['area'][(rid,ref,role)]+=1
            if river and role in ['','main_stream']:result['waterway'][(rid,ref,role)]+=1
    refs={way for values in result.values() for rid,way,role in values}
    if len(refs)>MAX_WAYS:raise ValueError('Selected required ways exceed admitted bounds')
    return result,refs


def present_ways(path,refs):
    import osmium
    present=set()
    for way in osmium.FileProcessor(str(path),entities=osmium.osm.WAY).with_filter(osmium.filter.IdFilter(refs)):
        if way.id in present:raise ValueError('Repeated selected way version')
        present.add(way.id)
    return present


def reproduce(required,present,audited):
    missing={kind:Counter({key:count for key,count in values.items() if key[1] not in present}) for kind,values in required.items()}
    if missing!=audited:raise ValueError('Actual original relation/member gaps differ from audited examples')
    refs={way for values in missing.values() for rid,way,role in values}
    if not refs or len(refs)>MAX_WAYS:raise ValueError('Invalid bounded missing-way set')
    return refs


def original_missing_ways(native,log,requested,found):
    """Exit 1 also means read errors: require normal EOF and explicit ID proof."""
    absent=set(requested)-set(found)
    rows=re.findall(r'^Missing way IDs: ([0-9 ]+)\s*$',log,re.MULTILINE)
    if (native.get('stage')!='dependencies' or native.get('exitCode')!=1 or not absent or len(rows)!=1
        or 'Closing input file...' not in log or not re.search(r'\[\s*[0-9]+:[0-9]+\] Done\.\s*$',log)
        or set(map(int,rows[0].split()))!=absent):
        raise ValueError('Parent lookup did not prove a completed scan with missing way IDs')
    return absent


def verify_recovery_command(command,root,base,config,diagnostic,recovery):
    """Bind successful supervisor proof to an explicitly supported diagnostic."""
    expected={'--base-work':Path(base).resolve(),'--config':Path(config).resolve(),'--work-directory':Path(diagnostic).resolve()}
    if (len(command)!=8 or Path(command[0]).resolve()!=Path(sys.executable).resolve()
        or {command[index]:Path(command[index+1]).resolve() for index in range(2,8,2)}!=expected):
        raise ValueError('Recovery memory receipt belongs to a different command/input')
    script=Path(command[1]).resolve()
    if script==(root/'scripts/diagnose-country-member-gaps.py').resolve():
        if recovery.get('kind') is not None:raise ValueError('Legacy recovery command has incompatible receipt kind')
        return
    if script!=(root/'scripts/diagnose-country-members-batched.py').resolve() or recovery.get('kind')!='country-member-gap-batch-v2':
        raise ValueError('Unsupported recovery diagnostic command/kind')
    execution=recovery.get('execution',{});threads=execution.get('ioThreads');requested=execution.get('requestedIoThreads')
    if type(threads) is not int or not 1<=threads<=32 or execution.get('environment')!={'OSMIUM_POOL_THREADS':str(threads),'OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING':'true'}:
        raise ValueError('Batched recovery lacks recorded native I/O execution')
    cpu=execution.get('hardware',{}).get('effectiveCpuCount',0)
    if not isinstance(cpu,(int,float)) or not math.isfinite(cpu) or cpu<=0:raise ValueError('Batched recovery lacks CPU admission')
    if (requested=='auto' and threads!=min(16,max(1,math.ceil(cpu)))) or (requested!='auto' and (type(requested) is not int or threads!=requested)):
        raise ValueError('Batched recovery I/O settings differ from request/hardware')
