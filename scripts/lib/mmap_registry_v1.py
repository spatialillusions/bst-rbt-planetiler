"""Strict producer registry protocol; producer/command pins are caller duties.

Never accept an external registry as cache-admission authority. Callers bind an
owned launch's actual PID/creation time, token, artifacts and JVM environment.
This module validates metadata and claim handshakes, not file cleanliness.
"""
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import re
import uuid

EPOCH_FILETIME=116444736000000000
MAX_BYTES=8*1024**2
MAX_MAPS=16384


def decimal(value,name,minimum=0,maximum=2**63-1):
    if type(value) is not str or re.fullmatch(r'0|[1-9][0-9]*',value) is None:
        raise ValueError(name+' must be a canonical decimal string')
    number=int(value)
    if not minimum<=number<=maximum:raise ValueError(name+' out of range')
    return number


def _pairs(items):
    result={}
    for key,value in items:
        if key in result:raise ValueError('Duplicate JSON key')
        result[key]=value
    return result


@dataclass(frozen=True)
class MapRecord:
    group:int
    base:int
    offset:int
    length:int
    file_bytes:int
    state:str


@dataclass(frozen=True)
class Snapshot:
    directory:Path
    token:str
    pid:int
    creation_filetime:int
    revision:int
    state:str
    registered_views:int
    retired_views:int
    maps:tuple
    sha256:str


def decode(raw,*,directory,token,pid,creation_filetime,minimum_revision=1):
    if type(raw) is not bytes or len(raw)>MAX_BYTES:raise ValueError('Registry byte limit/type')
    if type(token) is not str or re.fullmatch('[0-9a-f]{32}',token) is None:raise ValueError('Invalid launch token')
    if type(pid) is not int or not 1<=pid<=0xffffffff:raise ValueError('Invalid owned PID')
    if type(creation_filetime) is not int or creation_filetime<EPOCH_FILETIME:raise ValueError('Invalid owned birth')
    if type(minimum_revision) is not int or minimum_revision<1:raise ValueError('Invalid revision floor')
    value=json.loads(raw.decode('utf-8'),object_pairs_hook=_pairs)
    required={'schema','token','pid','processStartEpochMilli','revision','state','maps','registeredViewCount','retiredViewCount'}
    if type(value) is not dict or set(value)!=required:raise ValueError('Registry schema fields differ')
    if value['schema']!='rbt-mmap-registry-v1' or value['token']!=token or type(value['pid']) is not int or value['pid']!=pid:
        raise ValueError('Registry owner/schema/token differs')
    start=decimal(value['processStartEpochMilli'],'process start')
    expected=(creation_filetime-EPOCH_FILETIME)//10000
    if abs(start-expected)>1:raise ValueError('Registry process start differs')
    revision=decimal(value['revision'],'revision',minimum_revision)
    registered=decimal(value['registeredViewCount'],'registered count')
    retired=decimal(value['retiredViewCount'],'retired count')
    if type(value['maps']) is not list or len(value['maps'])>MAX_MAPS:raise ValueError('Registry map limit/type')
    state=value['state']
    if state not in ('active','idle') or (state=='idle')!= (not value['maps']):raise ValueError('Failed/inconsistent registry state')
    records=[];seen=set();groups={}
    for row in value['maps']:
        if type(row) is not dict or set(row)!={'group','base','offset','length','fileBytes','state'}:
            raise ValueError('Registry map fields differ')
        group=decimal(row['group'],'group',1)
        base=decimal(row['base'],'base',65536)
        offset=decimal(row['offset'],'offset')
        length=decimal(row['length'],'length',1,2**31-1)
        size=decimal(row['fileBytes'],'file bytes',1)
        if row['state'] not in ('active','retiring') or base%65536 or offset%65536 or offset+length>size or base+length>2**63-1:
            raise ValueError('Invalid registry map range/state')
        if base in seen:raise ValueError('Duplicate registry address')
        seen.add(base)
        entries=groups.setdefault(group,[])
        if entries and entries[0].file_bytes!=size:raise ValueError('Group file lengths differ')
        record=MapRecord(group,base,offset,length,size,row['state'])
        entries.append(record);records.append(record)
    for entries in groups.values():
        end=0
        for row in sorted(entries,key=lambda r:r.offset):
            if row.offset<end:raise ValueError('Overlapping offsets inside one producer map batch')
            end=row.offset+row.length
    end=0
    for row in sorted(records,key=lambda r:r.base):
        if row.base<end:raise ValueError('Overlapping virtual registry ranges')
        end=row.base+row.length
    if registered-retired!=len(records) or retired>registered:raise ValueError('Registry lifecycle counts differ')
    return Snapshot(Path(directory).resolve(),token,pid,creation_filetime,revision,state,registered,retired,
                    tuple(records),hashlib.sha256(raw).hexdigest())


def read(directory,*,token,pid,creation_filetime,minimum_revision=1):
    directory=Path(directory).resolve()
    if (directory/'failed.marker').exists():raise ValueError('Producer registry failure marker')
    with (directory/'registry.json').open('rb') as stream:raw=stream.read(MAX_BYTES+1)
    result=decode(raw,directory=directory,token=token,pid=pid,creation_filetime=creation_filetime,
                  minimum_revision=minimum_revision)
    if (directory/'failed.marker').exists():raise ValueError('Producer registry failure marker')
    return result


def unchanged(snapshot):
    current=read(snapshot.directory,token=snapshot.token,pid=snapshot.pid,
                 creation_filetime=snapshot.creation_filetime,minimum_revision=snapshot.revision)
    if current.sha256!=snapshot.sha256:raise ValueError('Producer registry changed during observation')
    return current


class Claims:
    def __init__(self,snapshot,groups):
        self.snapshot=snapshot;self.groups=[]
        if type(groups) not in (set,frozenset,list,tuple):raise ValueError('Use explicit registered group IDs')
        if any(type(g) is not int or g<1 for g in groups):raise ValueError('Invalid claim group')
        requested=set(groups)
        known={row.group for row in snapshot.maps}
        if not requested or not requested<=known or any(row.state!='active' for row in snapshot.maps if row.group in requested):
            raise ValueError('Claim refers to absent/retiring group')
        try:
            for group in sorted(requested):
                temporary=snapshot.directory/('claim-'+uuid.uuid4().hex+'.tmp')
                try:
                    with temporary.open('xb') as stream:
                        stream.write((snapshot.token+'\n').encode('ascii'));stream.flush()
                    # Atomic no-replace publication of a fully written claim.
                    os.link(temporary,snapshot.directory/(str(group)+'.lease'))
                    self.groups.append(group)
                finally:
                    if temporary.exists():temporary.unlink()
            unchanged(snapshot)
        except BaseException:
            self.close();raise

    def close(self):
        for group in list(self.groups):
            path=self.snapshot.directory/(str(group)+'.lease')
            if path.read_bytes()!=(self.snapshot.token+'\n').encode('ascii'):
                raise ValueError('Lease claim was replaced; refusing to remove another claim')
            path.unlink();self.groups.remove(group)

    def __enter__(self):return self
    def __exit__(self,*unused):self.close()
