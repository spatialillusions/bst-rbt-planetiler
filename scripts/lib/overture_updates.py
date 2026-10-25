"""Versioned, restartable Overture raw-object cache, using only the standard library.

S3 ETags are opaque object validators, not SHA-256 checksums. Cross-release reuse
requires the same bucket, ETag and length; every reused local payload is SHA-256
verified against its receipt. Release plans remain immutable and are separate
from the catalog pinned by an active build. No releases are deleted here.
"""
from concurrent.futures import ThreadPoolExecutor, as_completed
from contextlib import contextmanager
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path, PurePosixPath
import re
import shutil
from urllib.parse import quote, urlencode, urlparse
from urllib.request import Request, urlopen
import uuid
import xml.etree.ElementTree as ET
from .hardware_policy import detect_hardware

BUCKET='https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/'
STAC='https://stac.overturemaps.org/catalog.json'
KIND='overture-update-plan-v1'
RELEASE=re.compile(r'\d{4}-\d{2}-\d{2}\.\d+\Z')


def now():return datetime.now(timezone.utc).isoformat()
def read(path):return json.loads(Path(path).read_text(encoding='utf-8-sig'))
def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()
def fingerprint(value):return hashlib.sha256(json.dumps(value,sort_keys=True,separators=(',',':')).encode()).hexdigest()


def publish_json(path,value):
    """Exclusive publication: never replace a completed receipt or another writer."""
    path.parent.mkdir(parents=True,exist_ok=True)
    temporary=path.with_name(path.name+'.tmp-'+uuid.uuid4().hex)
    try:
        with temporary.open('x',encoding='utf-8',newline='\n') as stream:
            json.dump(value,stream,indent=2);stream.write('\n');stream.flush();os.fsync(stream.fileno())
        os.link(temporary,path)
    finally:
        temporary.unlink(missing_ok=True)


def checkpoint_json(path,value):
    """Only incomplete transfer checkpoints are mutable, using atomic replace."""
    temporary=path.with_name(path.name+'.tmp-'+uuid.uuid4().hex)
    try:
        with temporary.open('x',encoding='utf-8') as stream:
            json.dump(value,stream);stream.flush();os.fsync(stream.fileno())
        os.replace(temporary,path)
    finally:temporary.unlink(missing_ok=True)


@contextmanager
def store_lock(store):
    store.mkdir(parents=True,exist_ok=True)
    with (store/'.update.lock').open('a+b') as stream:
        if stream.tell()==0:stream.write(b'0');stream.flush()
        stream.seek(0)
        try:
            if os.name=='nt':
                import msvcrt
                msvcrt.locking(stream.fileno(),msvcrt.LK_NBLCK,1)
            else:
                import fcntl
                fcntl.flock(stream.fileno(),fcntl.LOCK_EX|fcntl.LOCK_NB)
        except OSError as error:raise RuntimeError('Another Overture updater holds this store lock') from error
        try:yield
        finally:
            if os.name=='nt':stream.seek(0);msvcrt.locking(stream.fileno(),msvcrt.LK_UNLCK,1)
            else:fcntl.flock(stream.fileno(),fcntl.LOCK_UN)


def local_path(store,relative):
    if not isinstance(relative,str) or '\\' in relative:raise ValueError('Use a relative portable object path')
    path=PurePosixPath(relative)
    if path.is_absolute() or '..' in path.parts or not path.parts or ':' in relative:raise ValueError('Object path escapes store')
    result=store.joinpath(*path.parts)
    if not result.resolve().is_relative_to(store.resolve()):raise ValueError('Object link escapes store')
    return result


def etag_from_state(state):
    value=state.get('etag')
    if value:return value
    matches=re.findall(r'(?im)^ETag:\s*"?([^"\r\n]+)"?\s*$',state.get('responseHeaders') or '')
    return matches[-1] if matches else None


def remote_identity(url,etag,size):
    address=urlparse(url)
    if address.scheme!='https' or address.netloc!=urlparse(BUCKET).netloc or not address.path.startswith('/release/') or address.query:
        raise ValueError('Overture object is outside the public release bucket')
    if not isinstance(etag,str) or not re.fullmatch(r'[A-Za-z0-9_-]+',etag) or type(size)!=int or size<8:
        raise ValueError('Invalid object validator/length')
    return (address.netloc,etag,size)


def inventory(store):
    """Read receipts, without hashing the planet during a metadata-only check."""
    result={}
    if not store.exists():return result
    for sidecar in sorted(store.glob('*/buildings/*.parquet.source.json')):
        state=read(sidecar);path=Path(str(sidecar)[:-len('.source.json')])
        if state.get('status')!='complete' or not path.is_file():continue
        relative=path.relative_to(store).as_posix();local_path(store,relative)
        etag=etag_from_state(state)
        if not etag or path.stat().st_size!=state.get('bytes') or not re.fullmatch('[a-f0-9]{64}',state.get('sha256','')):continue
        identity=remote_identity(state['url'],etag,state['bytes'])
        result.setdefault(identity,[]).append({'path':relative,'sha256':state['sha256'],'receiptSha256':sha(sidecar)})
    return result


def get_metadata(url):
    with urlopen(Request(url,headers={'User-Agent':'bst-rbt-planetiler-overture/1'}),timeout=60) as response:
        payload=response.read(32*1024**2+1)
    if len(payload)>32*1024**2:raise ValueError('Metadata exceeds 32-MiB budget')
    return payload


def check(store,catalog_file,output,release='latest'):
    store=store.resolve();output=output.resolve();base_bytes=Path(catalog_file).read_bytes();base=json.loads(base_bytes.decode('utf-8-sig'))
    if output.exists():raise ValueError('Use a fresh update-plan directory')
    metadata=[]
    if release=='latest':
        payload=get_metadata(STAC);metadata.append(('stac-catalog.json',payload));release=json.loads(payload)['latest']
    if not RELEASE.fullmatch(release):raise ValueError('Invalid Overture release')
    prefix=f'release/{release}/theme=buildings/type=building/'
    token=None;seen_tokens=set();entries=[];keys=set()
    while True:
        query={'list-type':'2','prefix':prefix}
        if token:query['continuation-token']=token
        payload=get_metadata(BUCKET+'?'+urlencode(query));metadata.append((f'objects-{len(metadata):04d}.xml',payload))
        document=ET.fromstring(payload)
        # Namespace-independent names, with malformed listings rejected below.
        text=lambda element,name:next((child.text for child in element if child.tag.split('}')[-1]==name),None)
        for item in document:
            if item.tag.split('}')[-1]!='Contents':continue
            key=text(item,'Key')
            if not key or not key.endswith('.parquet'):continue
            if not key.startswith(prefix) or '/' in key[len(prefix):] or key in keys:raise ValueError('Invalid/duplicate release object')
            keys.add(key);filename=key[len(prefix):];size=int(text(item,'Size'));etag=text(item,'ETag').strip('"')
            url=BUCKET+quote(key,safe='/');remote_identity(url,etag,size)
            entries.append({'id':'overture/'+filename,'url':url,'path':f'overture/{release}/buildings/{filename}',
                            'format':'geoparquet','zipped':False,'expectedBytes':size,'etag':etag,'lastModified':text(item,'LastModified')})
        truncated=text(document,'IsTruncated')
        if truncated not in ('true','false'):raise ValueError('Missing listing completion flag')
        if truncated=='false':break
        token=text(document,'NextContinuationToken')
        if not token or token in seen_tokens:raise ValueError('Missing/repeated pagination token')
        seen_tokens.add(token)
    if not entries:raise ValueError('No building objects found; preserve existing release')
    entries.sort(key=lambda item:item['path']);available=inventory(store)
    files=[]
    for entry in entries:
        candidates=available.get(remote_identity(entry['url'],entry['etag'],entry['expectedBytes']),[])
        files.append({'entry':entry,'relativePath':entry['path'][len('overture/'):],
                      'reuseCandidates':candidates,'action':'verify-and-reuse' if candidates else 'download'})
    catalog={**base,'createdUtc':now(),'overtureRelease':release,
             'entries':[entry for entry in base['entries'] if not entry['id'].startswith('overture/')]+entries}
    summary={'files':len(files),'bytes':sum(f['entry']['expectedBytes'] for f in files),
             'reusableCandidates':sum(bool(f['reuseCandidates']) for f in files),
             'estimatedDownloadBytes':sum(f['entry']['expectedBytes'] for f in files if not f['reuseCandidates']),
             'previousRelease':base.get('overtureRelease'),'releaseChanged':release!=base.get('overtureRelease')}
    plan={'kind':KIND,'createdUtc':now(),'release':release,'observedStore':str(store),
          'baseCatalogSha256':hashlib.sha256(base_bytes).hexdigest(),'catalogSha256':fingerprint(catalog),'summary':summary,'files':files}
    plan['planSha256']=fingerprint(plan)
    output.mkdir(parents=True)
    for filename,payload in metadata:(output/filename).write_bytes(payload)
    publish_json(output/'catalog.json',catalog);publish_json(output/'plan.json',plan)
    return {'status':'planned','plan':str(output/'plan.json'),**summary,'release':release}


def load_plan(path):
    plan=read(path);signature=plan.pop('planSha256',None)
    if signature!=fingerprint(plan) or plan.get('kind')!=KIND:raise ValueError('Plan digest/kind differs')
    plan['planSha256']=signature
    catalog=read(path.parent/'catalog.json')
    if fingerprint(catalog)!=plan['catalogSha256']:raise ValueError('Planned catalog differs')
    if not RELEASE.fullmatch(plan['release']) or not plan['files']:raise ValueError('Invalid planned release')
    expected=[f['entry'] for f in plan['files']]
    if [e for e in catalog['entries'] if e['id'].startswith('overture/')]!=expected:raise ValueError('Plan/catalog selection differs')
    paths=set()
    for item in plan['files']:
        entry=item['entry'];relative=item['relativePath'];remote_identity(entry['url'],entry['etag'],entry['expectedBytes'])
        if (relative in paths or not relative.startswith(plan['release']+'/buildings/') or
                entry['path']!='overture/'+relative or PurePosixPath(relative).name!=entry['id'][len('overture/'):]):
            raise ValueError('Invalid planned object path')
        if entry['url']!=BUCKET+quote(f'release/{plan["release"]}/theme=buildings/type=building/'+PurePosixPath(relative).name,safe='/'):
            raise ValueError('Planned URL differs from release object path')
        paths.add(relative)
    return plan


def parquet_hash(path,expected_bytes,expected_sha=None):
    before=path.stat()
    if before.st_size!=expected_bytes:raise ValueError('Object length differs: '+str(path))
    with path.open('rb') as stream:
        if stream.read(4)!=b'PAR1':raise ValueError('Missing Parquet header')
        stream.seek(-4,2)
        if stream.read(4)!=b'PAR1':raise ValueError('Missing Parquet footer')
    digest=sha(path);after=path.stat()
    if (before.st_ino,before.st_size,before.st_mtime_ns)!=(after.st_ino,after.st_size,after.st_mtime_ns):raise ValueError('Object changed during verification')
    if expected_sha and digest!=expected_sha:raise ValueError('Local SHA-256 differs: '+str(path))
    return digest


def completed(store,relative,entry):
    path=local_path(store,relative);sidecar=Path(str(path)+'.source.json')
    if not path.exists() and not sidecar.exists():return None
    if not path.is_file() or not sidecar.is_file():raise ValueError('Incomplete destination; preserve and inspect: '+str(path))
    state=read(sidecar)
    if (state.get('status')!='complete' or state.get('url')!=entry['url'] or
            state.get('bytes')!=entry['expectedBytes'] or etag_from_state(state)!=entry['etag'] or
            not re.fullmatch('[a-f0-9]{64}',state.get('sha256',''))):
        raise ValueError('Destination identity differs; never overwrite: '+str(path))
    return parquet_hash(path,entry['expectedBytes'],state['sha256'])


def select_workers(value):
    hardware=detect_hardware()
    if str(value)=='auto':workers=max(1,min(8,math.ceil(hardware['effectiveCpuCount']/4)))
    else:
        try:workers=int(value)
        except (ValueError,TypeError) as error:raise ValueError('Use auto or 1..32 workers') from error
        if str(workers)!=str(value) or not 1<=workers<=32:raise ValueError('Use auto or 1..32 workers')
    return workers,hardware


def download(entry,part,offline):
    if offline:raise ValueError('Offline mode requires completed local data')
    identity={'url':entry['url'],'etag':entry['etag'],'bytes':entry['expectedBytes']}
    partial_state=Path(str(part)+'.json')
    if partial_state.exists():
        checkpoint=read(partial_state)
        if checkpoint.get('identity')!=identity:raise ValueError('Partial download identity differs')
    else:
        if part.exists():raise ValueError('Unidentified partial data; preserve for inspection')
        checkpoint={'identity':identity,'committedBytes':0,'prefixSha256':hashlib.sha256(b'').hexdigest()}
        publish_json(partial_state,checkpoint)
    offset=checkpoint.get('committedBytes');prefix=hashlib.sha256()
    if type(offset)!=int or not 0<=offset<=entry['expectedBytes']:raise ValueError('Invalid transfer checkpoint length')
    if part.exists():
        if part.stat().st_size<offset:raise ValueError('Partial data is shorter than its checkpoint')
        with part.open('rb') as stream:
            remaining=offset
            while remaining:
                block=stream.read(min(8*1024**2,remaining))
                if not block:raise ValueError('Partial data changed while verifying its prefix')
                prefix.update(block);remaining-=len(block)
        if prefix.hexdigest()!=checkpoint.get('prefixSha256'):raise ValueError('Partial prefix SHA-256 differs; preserve for inspection')
        # An abrupt stop can leave one uncommitted trailing chunk. Re-fetch only
        # that tail after verifying the entire committed prefix.
        if part.stat().st_size>offset:
            with part.open('r+b') as stream:stream.truncate(offset)
    elif offset:raise ValueError('Partial data named by checkpoint is missing')
    if offset==entry['expectedBytes']:return parquet_hash(part,entry['expectedBytes'])
    headers={'If-Match':'"'+entry['etag']+'"','Accept-Encoding':'identity'}
    if offset:headers['Range']=f'bytes={offset}-'
    with urlopen(Request(entry['url'],headers=headers),timeout=120) as response:
        if response.headers.get('ETag','').strip('"')!=entry['etag']:raise ValueError('Downloaded ETag differs')
        if response.status!=(206 if offset else 200):raise ValueError('Server did not honor exact transfer mode')
        if offset and response.headers.get('Content-Range')!=f'bytes {offset}-{entry["expectedBytes"]-1}/{entry["expectedBytes"]}':
            raise ValueError('Invalid resumed byte range')
        if int(response.headers.get('Content-Length','-1'))!=entry['expectedBytes']-offset:raise ValueError('Response length differs')
        with part.open('ab' if part.exists() else 'xb') as stream:
            size=offset
            while block:=response.read(8*1024**2):
                size+=len(block)
                if size>entry['expectedBytes']:raise ValueError('Response exceeds planned length')
                stream.write(block);stream.flush();os.fsync(stream.fileno());prefix.update(block)
                checkpoint_json(partial_state,{'identity':identity,'committedBytes':size,'prefixSha256':prefix.hexdigest()})
            stream.flush();os.fsync(stream.fileno())
    return parquet_hash(part,entry['expectedBytes'])


def recover_publication(store,target,entry,plan):
    marker=Path(str(target)+'.pending.json')
    if not marker.exists():return None
    pending=read(marker);state=pending['state']
    if any(state.get(key)!=value for key,value in {'url':entry['url'],'etag':entry['etag'],
            'bytes':entry['expectedBytes'],'planSha256':plan['planSha256']}.items()):
        raise ValueError('Pending publication identity differs')
    if not re.fullmatch('[a-f0-9]{64}',state.get('sha256','')):raise ValueError('Invalid pending digest')
    origin=local_path(store,pending['sourceRelative'])
    digest=parquet_hash(target if target.exists() else origin,entry['expectedBytes'],state['sha256'])
    if not target.exists():os.link(origin,target)
    sidecar=Path(str(target)+'.source.json')
    if sidecar.exists():
        if read(sidecar)!=state:raise ValueError('Pending/completed receipts differ')
    else:publish_json(sidecar,state)
    marker.unlink()
    if origin==Path(str(target)+'.part'):
        origin.unlink(missing_ok=True);Path(str(origin)+'.json').unlink(missing_ok=True)
    return digest


def synchronize(plan_file,store,workers='auto',offline=False,max_download_gib=0):
    plan_file=Path(plan_file).resolve();plan=load_plan(plan_file);store=Path(store).resolve()
    catalog=read(plan_file.parent/'catalog.json')
    if not math.isfinite(max_download_gib) or max_download_gib<0:raise ValueError('Invalid transfer budget')
    count,hardware=select_workers(workers)
    with store_lock(store):
        available=inventory(store)
        tasks=[]
        for item in plan['files']:
            entry=item['entry'];relative=item['relativePath'];target=local_path(store,relative)
            candidates=available.get(remote_identity(entry['url'],entry['etag'],entry['expectedBytes']),[])
            tasks.append((entry,relative,target,candidates))
        # A fresh receipt per invocation preserves interrupted/repeated attempts.
        run_id=now().replace(':','').replace('.','')+'-'+uuid.uuid4().hex[:8]
        receipt=store/'updates'/('sync-'+run_id+'.json')
        results=[];errors=[]
        # Reserve conservatively for every object that lacks a completed candidate.
        # A damaged candidate fails instead of silently inflating this budget.
        downloads=sum(e['expectedBytes'] for e,r,t,c in tasks if not t.exists() and not c and not Path(str(t)+'.pending.json').exists())
        if offline and downloads:raise ValueError('Offline mode: planned files are missing locally')
        if downloads>int(max_download_gib*1024**3):raise ValueError(f'Download requires {downloads} bytes; increase --max-download-gib after reviewing the plan')
        copies=sum(e['expectedBytes'] for e,r,t,c in tasks if not t.exists())
        # Hard links normally need no extra raw-object bytes, but copies across
        # filesystems must remain safe. Reserve the full new-release footprint.
        if shutil.disk_usage(store).free<copies+5*1024**3:raise ValueError('Insufficient disk headroom for the new release')
        def transfer(task):
            entry,relative,target,candidates=task
            digest=recover_publication(store,target,entry,plan)
            if digest:return {'path':relative,'action':'recovered-publication','sha256':digest,'bytes':entry['expectedBytes']}
            digest=completed(store,relative,entry)
            if digest:return {'path':relative,'action':'verified-existing','sha256':digest,'bytes':entry['expectedBytes']}
            target.parent.mkdir(parents=True,exist_ok=True);provenance=None
            if candidates:
                source=candidates[0];origin=local_path(store,source['path'])
                if sha(Path(str(origin)+'.source.json'))!=source['receiptSha256']:raise ValueError('Reuse receipt changed during sync')
                digest=parquet_hash(origin,entry['expectedBytes'],source['sha256'])
                provenance={'path':source['path'],'receiptSha256':source['receiptSha256']};action='reused-hard-link'
            else:
                origin=Path(str(target)+'.part');digest=download(entry,origin,offline);action='downloaded'
            state={'status':'complete','id':entry['id'],'path':entry['path'],'url':entry['url'],
                   'etag':entry['etag'],'bytes':entry['expectedBytes'],'sha256':digest,'overtureRelease':plan['release'],
                   'completedUtc':now(),'planSha256':plan['planSha256'],'reusedFrom':provenance,
                   'upstreamCommit':catalog.get('upstreamCommit')}
            publish_json(Path(str(target)+'.pending.json'),{'sourceRelative':origin.relative_to(store).as_posix(),'state':state})
            recover_publication(store,target,entry,plan)
            return {'path':relative,'action':action,'sha256':digest,'bytes':entry['expectedBytes']}
        with ThreadPoolExecutor(max_workers=count) as pool:
            jobs={pool.submit(transfer,task):task[1] for task in tasks}
            for future in as_completed(jobs):
                try:results.append(future.result())
                except Exception as error:errors.append({'path':jobs[future],'error':repr(error)})
                if len(results)%32==0 or errors:print(f'Overture: {len(results)}/{len(tasks)} verified, {len(errors)} failed',flush=True)
        report={'kind':'overture-sync-receipt-v1','status':'failed' if errors else 'complete',
                'completedUtc':now(),'planSha256':plan['planSha256'],'release':plan['release'],
                'store':str(store),'workers':count,'hardware':hardware,'offline':offline,
                'files':sorted(results,key=lambda item:item['path']),'errors':errors,
                'downloadedBytes':sum(r['bytes'] for r in results if r['action']=='downloaded')}
        if load_plan(plan_file)!=plan:raise ValueError('Update plan changed during synchronization')
        publish_json(receipt,report)
        if errors:raise RuntimeError('Overture sync failed; completed files preserved. Inspect '+str(receipt))
        return {'status':'complete','receipt':str(receipt),'files':len(results),'workers':count,
                'downloadedBytes':report['downloadedBytes'],'release':plan['release']}
