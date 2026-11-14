"""Versioned, restartable Overture raw-object cache, using only the standard library.

S3 ETags are opaque object validators, not SHA-256 checksums. Cross-release reuse
in v2 requires a provider FULL_OBJECT SHA256 when the key changes; same-key
reuse binds URL, ETag and length to a SHA256 receipt and unchanged local file identity.
Legacy unbound receipts are hashed once. Release plans remain immutable and are separate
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
from urllib.parse import quote, urlencode, urlparse, unquote
from urllib.request import Request, urlopen
import uuid
import time
import random
import socket
import http.client
from urllib.error import URLError, HTTPError
import xml.etree.ElementTree as ET
from .hardware_policy import detect_hardware

BUCKET='https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/'
STAC='https://stac.overturemaps.org/catalog.json'
KIND='overture-update-plan-v1'
KIND_V2='overture-update-plan-v2'
PRODUCTS=('buildings/building','base/land_cover')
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
    """Atomically replace mutable transfer or verified local-identity checkpoints."""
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
    for sidecar in sorted(set(store.glob('*/buildings/*.parquet.source.json')) | set(store.glob('*/products/*/*/*.parquet.source.json'))):
        state=read(sidecar);path=Path(str(sidecar)[:-len('.source.json')])
        if state.get('status')!='complete' or not path.is_file():continue
        relative=path.relative_to(store).as_posix();local_path(store,relative)
        etag=etag_from_state(state)
        if not etag or path.stat().st_size!=state.get('bytes') or not re.fullmatch('[a-f0-9]{64}',state.get('sha256','')):continue
        identity=remote_identity(state['url'],etag,state['bytes'])
        result.setdefault(identity,[]).append({'path':relative,'sha256':state['sha256'],'receiptSha256':sha(sidecar),'url':state['url'],'product':state.get('product','buildings/building')})
    return result


def get_metadata(url):
    with urlopen(Request(url,headers={'User-Agent':'bst-rbt-planetiler-overture/1'}),timeout=60) as response:
        payload=response.read(32*1024**2+1)
    if len(payload)>32*1024**2:raise ValueError('Metadata exceeds 32-MiB budget')
    return payload


def product_parts(product):
    if product not in PRODUCTS:raise ValueError('Unsupported Overture product: '+str(product))
    return product.split('/')


def object_url(release,product,name):
    theme,kind=product_parts(product)
    return BUCKET+quote(f'release/{release}/theme={theme}/type={kind}/{name}',safe='/')


def checksum_metadata(url):
    """Only a provider-declared FULL_OBJECT SHA256 proves cross-key identity.

    Multipart ETags and composite SHA256 checksums are never content digests.
    Unsupported checksums conservatively disable cross-release reuse.
    """
    import base64
    with urlopen(Request(url,method='HEAD',headers={'x-amz-checksum-mode':'ENABLED'}),timeout=60) as response:
        value=response.headers.get('x-amz-checksum-sha256')
        if not value or response.headers.get('x-amz-checksum-type')!='FULL_OBJECT':return None
        digest=base64.b64decode(value,validate=True)
        if len(digest)!=32:raise ValueError('Invalid provider SHA256')
        return digest.hex()


def reuse_candidates(available,entry,version2):
    if not version2:return available.get(remote_identity(entry['url'],entry['etag'],entry['expectedBytes']),[])
    # Identical immutable release key + ETag + size can reuse a receipt whose
    # bytes are rehashed. Across keys/releases require provider full SHA256.
    same=[r for r in available.get(remote_identity(entry['url'],entry['etag'],entry['expectedBytes']),[])
          if r['url']==entry['url'] and r['product']==entry['product']]
    digest=entry.get('expectedSha256')
    if digest:
        same.extend(r for rows in available.values() for r in rows if r['sha256']==digest and r['product']==entry['product'] and r not in same)
    return same


def check(store,catalog_file,output,release='latest',products=None,checksum_policy='full-object'):
    """Discover full listings. None retains the historical buildings-only API;
    the CLI explicitly selects both products and creates a version-2 plan.
    """
    version2=products is not None
    if checksum_policy not in ('full-object','listing'):
        raise ValueError('Use full-object or listing checksum discovery')
    products=list(PRODUCTS if products is None and version2 else products or ['buildings/building'])
    if len(set(products))!=len(products):raise ValueError('Duplicate Overture product')
    for product in products:product_parts(product)
    products=sorted(products)
    store=store.resolve();output=output.resolve();base_bytes=Path(catalog_file).read_bytes();base=json.loads(base_bytes.decode('utf-8-sig'))
    if output.exists():raise ValueError('Use a fresh update-plan directory')
    metadata=[]
    if release=='latest':
        payload=get_metadata(STAC);metadata.append(('stac-catalog.json',payload));release=json.loads(payload)['latest']
    if not RELEASE.fullmatch(release):raise ValueError('Invalid Overture release')
    entries=[];listing_proofs=[]
    for product in products:
        theme,kind=product_parts(product);prefix=f'release/{release}/theme={theme}/type={kind}/'
        token=None;seen_tokens=set();keys=set();pages=[]
        while True:
            query={'list-type':'2','prefix':prefix}
            if token:query['continuation-token']=token
            payload=get_metadata(BUCKET+'?'+urlencode(query));filename=f'objects-{len(metadata):04d}.xml'
            metadata.append((filename,payload));pages.append({'path':filename,'sha256':hashlib.sha256(payload).hexdigest()})
            document=ET.fromstring(payload)
            text=lambda element,name:next((child.text for child in element if child.tag.split('}')[-1]==name),None)
            if text(document,'Prefix') not in (None,prefix):raise ValueError('Listing prefix differs')
            for item in document:
                if item.tag.split('}')[-1]!='Contents':continue
                key=text(item,'Key')
                if not key or not key.endswith('.parquet'):continue
                if not key.startswith(prefix) or '/' in key[len(prefix):] or key in keys:raise ValueError('Invalid/duplicate release object')
                keys.add(key);name=key[len(prefix):];size=int(text(item,'Size'));etag=text(item,'ETag').strip('"')
                url=object_url(release,product,name);remote_identity(url,etag,size)
                entry={'id':'overture/'+(product+'/' if version2 else '')+name,'url':url,
                       'path':f'overture/{release}/'+(f'products/{product}/' if version2 else 'buildings/')+name,
                       'format':'geoparquet','zipped':False,'expectedBytes':size,'etag':etag,'lastModified':text(item,'LastModified')}
                if version2:
                    entry.update(product=product,expectedSha256=checksum_metadata(url) if checksum_policy=='full-object' else None)
                entries.append(entry)
            truncated=text(document,'IsTruncated')
            if truncated not in ('true','false'):raise ValueError('Missing listing completion flag')
            if truncated=='false':break
            token=text(document,'NextContinuationToken')
            if not token or token in seen_tokens:raise ValueError('Missing/repeated pagination token')
            seen_tokens.add(token)
        if not keys:raise ValueError('No objects found for '+product+'; preserve existing release')
        listing_proofs.append({'product':product,'prefix':prefix,'objects':len(keys),'complete':True,'pages':pages})
    entries.sort(key=lambda item:item['path']);available=inventory(store);files=[]
    for entry in entries:
        candidates=reuse_candidates(available,entry,version2)
        files.append({'entry':entry,'relativePath':entry['path'][len('overture/'):],
                      'reuseCandidates':candidates,'action':'verify-and-reuse' if candidates else 'download'})
    catalog={**base,'createdUtc':now(),'overtureRelease':release,
             'entries':[entry for entry in base['entries'] if not entry['id'].startswith('overture/')]+entries}
    summary={'files':len(files),'bytes':sum(f['entry']['expectedBytes'] for f in files),
             'reusableCandidates':sum(bool(f['reuseCandidates']) for f in files),
             'estimatedDownloadBytes':sum(f['entry']['expectedBytes'] for f in files if not f['reuseCandidates']),
             'previousRelease':base.get('overtureRelease'),'releaseChanged':release!=base.get('overtureRelease')}
    plan={'kind':KIND_V2 if version2 else KIND,'createdUtc':now(),'release':release,'observedStore':str(store),
          'baseCatalogSha256':hashlib.sha256(base_bytes).hexdigest(),'catalogSha256':fingerprint(catalog),'summary':summary,'files':files}
    if version2:plan.update(products=products,listings=listing_proofs,checksumPolicy=checksum_policy)
    plan['planSha256']=fingerprint(plan)
    output.mkdir(parents=True)
    for filename,payload in metadata:(output/filename).write_bytes(payload)
    publish_json(output/'catalog.json',catalog);publish_json(output/'plan.json',plan)
    return {'status':'planned','plan':str(output/'plan.json'),**summary,'release':release}


def load_plan(path):
    path=Path(path);plan=read(path);signature=plan.pop('planSha256',None)
    if signature!=fingerprint(plan) or plan.get('kind') not in (KIND,KIND_V2):raise ValueError('Plan digest/kind differs')
    plan['planSha256']=signature;version2=plan['kind']==KIND_V2
    catalog=read(path.parent/'catalog.json')
    if fingerprint(catalog)!=plan['catalogSha256']:raise ValueError('Planned catalog differs')
    if not RELEASE.fullmatch(plan['release']) or not plan['files']:raise ValueError('Invalid planned release')
    expected=[f['entry'] for f in plan['files']]
    if [e for e in catalog['entries'] if e['id'].startswith('overture/')]!=expected:raise ValueError('Plan/catalog selection differs')
    paths=set();counts={}
    for item in plan['files']:
        entry=item['entry'];relative=item['relativePath'];remote_identity(entry['url'],entry['etag'],entry['expectedBytes'])
        product=entry['product'] if version2 else 'buildings/building';product_parts(product)
        name=PurePosixPath(relative).name
        prefix=plan['release']+('/products/'+product+'/' if version2 else '/buildings/')
        if (relative in paths or relative!=prefix+name or not name.endswith('.parquet') or
                entry['path']!='overture/'+relative or entry['id']!='overture/'+(product+'/' if version2 else '')+name):
            raise ValueError('Invalid planned object path')
        if entry['url']!=object_url(plan['release'],product,name):raise ValueError('Planned URL differs from release object path')
        if entry.get('expectedSha256') and not re.fullmatch('[a-f0-9]{64}',entry['expectedSha256']):raise ValueError('Invalid expected SHA256')
        paths.add(relative);counts[product]=counts.get(product,0)+1
    if version2:
        if sorted(counts)!=plan['products'] or len(plan['listings'])!=len(counts):raise ValueError('Incomplete product inventory')
        if sorted(row['product'] for row in plan['listings'])!=plan['products']:raise ValueError('Duplicate/missing product listing')
        for listing in plan['listings']:
            if listing['objects']!=counts[listing['product']] or listing.get('complete') is not True or not listing['pages']:raise ValueError('Incomplete listing proof')
            for page in listing['pages']:
                if PurePosixPath(page['path']).name!=page['path'] or sha(path.parent/page['path'])!=page['sha256']:raise ValueError('Listing proof changed/missing')
    return plan


def verify_parquet(path,product,validation_mode='routine'):
    """Check footer/schema/CRS and at most 64 rows, or explicitly deep-decode."""
    if validation_mode not in ('routine','deep'):raise ValueError('Unknown acquisition validation mode')
    import duckdb
    product_parts(product)
    with duckdb.connect(config={'threads':1,'memory_limit':'256MB','enable_external_access':True,
                               'autoload_known_extensions':False,'autoinstall_known_extensions':False}) as con:
        columns=dict((r[0],r[1]) for r in con.execute('DESCRIBE SELECT * FROM read_parquet(?)',[str(path)]).fetchall())
        required={'id','geometry'}|({'subtype','cartography'} if product=='base/land_cover' else set())
        if not required.issubset(columns):raise ValueError('Parquet schema missing required '+product+' columns')
        if columns['geometry']!='BLOB' and not columns['geometry'].startswith('GEOMETRY'):raise ValueError('GeoParquet geometry must be WKB')
        metadata={bytes(k).decode():bytes(v).decode() for _,k,v in con.execute('SELECT * FROM parquet_kv_metadata(?)',[str(path)]).fetchall()}
        geo=json.loads(metadata.get('geo','{}'));geometry=geo.get('columns',{}).get('geometry',{})
        if geo.get('primary_column')!='geometry' or geometry.get('encoding')!='WKB':raise ValueError('Invalid GeoParquet geometry metadata')
        crs=geometry.get('crs',{'id':{'authority':'OGC','code':'CRS84'}})
        crs_id=(crs or {}).get('id',{})
        if (str(crs_id.get('authority')),str(crs_id.get('code'))) not in [('OGC','CRS84'),('EPSG','4326')]:raise ValueError('GeoParquet must declare WGS84 longitude/latitude')
        if product=='base/land_cover':
            fields=dict((r[0],r[1]) for r in con.execute('DESCRIBE SELECT cartography.min_zoom AS min_zoom, cartography.max_zoom AS max_zoom FROM read_parquet(?)',[str(path)]).fetchall())
            if not all(v in ('TINYINT','SMALLINT','INTEGER','BIGINT','UTINYINT','USMALLINT','UINTEGER','UBIGINT') for v in fields.values()):raise ValueError('Land-cover zooms must be integral')
        rows,groups=con.execute('SELECT num_rows,num_row_groups FROM parquet_file_metadata(?)',[str(path)]).fetchone()
        sample_rows=len(con.execute('SELECT * FROM read_parquet(?) LIMIT 64',[str(path)]).fetchall())
        if validation_mode=='deep':
            decoded_rows,digest=con.execute('SELECT count(*), bit_xor(hash(t)) FROM read_parquet(?) t',[str(path)]).fetchone()
            if decoded_rows!=rows:raise ValueError('Parquet row count differs from footer')
        return {'kind':'full-parquet-decode-v1' if validation_mode=='deep' else 'parquet-footer-sample-v1',
                'product':product,'rows':rows,'sampleRows':sample_rows,'sampleLimit':64,'rowGroups':groups,'schema':columns,
                'crs':'OGC:CRS84','axisOrder':'longitude-latitude','duckdbVersion':duckdb.__version__}


def file_identity(path):
    state=Path(path).stat()
    return {'device':state.st_dev,'inode':state.st_ino,'bytes':state.st_size,'mtimeNs':state.st_mtime_ns}


def receipt_hash(path,expected_bytes,state,validation_mode='routine'):
    """Reuse a digest only while its recorded local file identity is unchanged."""
    identity=file_identity(path)
    if identity['bytes']!=expected_bytes:raise ValueError('Object length differs: '+str(path))
    if validation_mode=='routine' and state.get('fileIdentity')==identity:return state['sha256']
    binding=Path(str(path)+'.identity.json')
    if validation_mode=='routine' and binding.exists():
        if read(binding)=={'sha256':state['sha256'],'fileIdentity':identity}:return state['sha256']
    digest=parquet_hash(path,expected_bytes,state['sha256'])
    if file_identity(path)!=identity:raise ValueError('Object changed during identity binding')
    # Legacy receipts stay immutable. Bind their digest after one verified read.
    checkpoint_json(binding,{'sha256':digest,'fileIdentity':identity})
    return digest


def parquet_envelope(path,expected_bytes):
    if path.stat().st_size!=expected_bytes:raise ValueError('Object length differs: '+str(path))
    with path.open('rb') as stream:
        if stream.read(4)!=b'PAR1':raise ValueError('Missing Parquet header')
        stream.seek(-4,2)
        if stream.read(4)!=b'PAR1':raise ValueError('Missing Parquet footer')


def parquet_hash(path,expected_bytes,expected_sha=None):
    before=path.stat()
    parquet_envelope(path,expected_bytes)
    digest=sha(path);after=path.stat()
    if (before.st_ino,before.st_size,before.st_mtime_ns)!=(after.st_ino,after.st_size,after.st_mtime_ns):raise ValueError('Object changed during verification')
    if expected_sha and digest!=expected_sha:raise ValueError('Local SHA-256 differs: '+str(path))
    return digest


def completed(store,relative,entry,validation_mode='routine'):
    path=local_path(store,relative);sidecar=Path(str(path)+'.source.json')
    if not path.exists() and not sidecar.exists():return None
    if not path.is_file() or not sidecar.is_file():raise ValueError('Incomplete destination; preserve and inspect: '+str(path))
    state=read(sidecar)
    if (state.get('status')!='complete' or state.get('url')!=entry['url'] or
            state.get('bytes')!=entry['expectedBytes'] or etag_from_state(state)!=entry['etag'] or
            not re.fullmatch('[a-f0-9]{64}',state.get('sha256',''))):
        raise ValueError('Destination identity differs; never overwrite: '+str(path))
    return receipt_hash(path,entry['expectedBytes'],state,validation_mode)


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
    if offset==entry['expectedBytes']:
        parquet_envelope(part,entry['expectedBytes'])
        return prefix.hexdigest()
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
    if size!=entry['expectedBytes']:raise ValueError('Downloaded object length differs')
    parquet_envelope(part,entry['expectedBytes'])
    return prefix.hexdigest()


def download_bounded(entry,part,offline,attempts=3,deadline_seconds=900):
    deadline=time.monotonic()+deadline_seconds
    for attempt in range(attempts):
        try:return download(entry,part,offline)
        except (URLError,TimeoutError,ConnectionError,http.client.IncompleteRead) as error:
            if isinstance(error,HTTPError) and error.code not in (408,429,500,502,503,504):raise
            if attempt+1==attempts or time.monotonic()+2**attempt+1>=deadline:raise
            time.sleep(2**attempt+random.random())


def recover_publication(store,target,entry,plan,validation_mode='routine'):
    marker=Path(str(target)+'.pending.json')
    if not marker.exists():return None
    pending=read(marker);state=pending['state']
    if any(state.get(key)!=value for key,value in {'url':entry['url'],'etag':entry['etag'],
            'bytes':entry['expectedBytes'],'planSha256':plan['planSha256']}.items()):
        raise ValueError('Pending publication identity differs')
    if not re.fullmatch('[a-f0-9]{64}',state.get('sha256','')):raise ValueError('Invalid pending digest')
    origin=local_path(store,pending['sourceRelative'])
    digest=receipt_hash(target if target.exists() else origin,entry['expectedBytes'],state,validation_mode)
    if not target.exists():os.link(origin,target)
    sidecar=Path(str(target)+'.source.json')
    if sidecar.exists():
        if read(sidecar)!=state:raise ValueError('Pending/completed receipts differ')
    else:publish_json(sidecar,state)
    marker.unlink()
    if origin==Path(str(target)+'.part'):
        origin.unlink(missing_ok=True);Path(str(origin)+'.json').unlink(missing_ok=True)
    return digest


def synchronize(plan_file,store,workers='auto',offline=False,max_download_gib=0,reserve_bytes=None,validation_mode='routine'):
    if validation_mode not in ('routine','deep'):raise ValueError('Unknown acquisition validation mode')
    plan_file=Path(plan_file).resolve();plan=load_plan(plan_file);store=Path(store).resolve()
    catalog=read(plan_file.parent/'catalog.json')
    if not math.isfinite(max_download_gib) or max_download_gib<0:raise ValueError('Invalid transfer budget')
    count,hardware=select_workers(workers)
    if plan['kind']==KIND_V2:count=min(count,2)
    if reserve_bytes is None:reserve_bytes=(700 if plan['kind']==KIND_V2 else 5)*1024**3
    if type(reserve_bytes)!=int or reserve_bytes<0:raise ValueError('Invalid free-space reserve')
    with store_lock(store):
        available=inventory(store)
        tasks=[]
        for item in plan['files']:
            entry=item['entry'];relative=item['relativePath'];target=local_path(store,relative)
            candidates=reuse_candidates(available,entry,plan['kind']==KIND_V2)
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
        if shutil.disk_usage(store).free<copies+reserve_bytes:raise ValueError('Insufficient disk headroom for the new release')
        def transfer(task):
            entry,relative,target,candidates=task
            def result(action,digest,path):
                if entry.get('expectedSha256') and digest!=entry['expectedSha256']:raise ValueError('Provider SHA256 differs')
                before=file_identity(path)
                verification=verify_parquet(path,entry['product'],validation_mode) if plan['kind']==KIND_V2 else None
                if file_identity(path)!=before:raise ValueError('Object changed during acquisition validation')
                return {'fileIdentity':before,'path':relative,'action':action,'sha256':digest,'bytes':entry['expectedBytes'],**({'product':entry['product'],'parquet':verification} if verification else {})}
            digest=recover_publication(store,target,entry,plan,validation_mode)
            if digest:return result('recovered-publication',digest,target)
            digest=completed(store,relative,entry,validation_mode)
            if digest:return result('verified-existing',digest,target)
            target.parent.mkdir(parents=True,exist_ok=True);provenance=None
            if candidates:
                source=candidates[0];origin=local_path(store,source['path'])
                if sha(Path(str(origin)+'.source.json'))!=source['receiptSha256']:raise ValueError('Reuse receipt changed during sync')
                digest=receipt_hash(origin,entry['expectedBytes'],read(Path(str(origin)+'.source.json')),validation_mode)
                provenance={'path':source['path'],'receiptSha256':source['receiptSha256']};action='reused-hard-link'
            else:
                origin=Path(str(target)+'.part');digest=(download_bounded if plan['kind']==KIND_V2 else download)(entry,origin,offline);action='downloaded'
            verified=result(action,digest,origin)
            state={'status':'complete','id':entry['id'],'path':entry['path'],'url':entry['url'],
                   'etag':entry['etag'],'bytes':entry['expectedBytes'],'sha256':digest,'overtureRelease':plan['release'],
                   'completedUtc':now(),'planSha256':plan['planSha256'],'reusedFrom':provenance,'fileIdentity':verified['fileIdentity'],
                   'upstreamCommit':catalog.get('upstreamCommit'),**({'product':entry['product'],'parquet':verified['parquet']} if plan['kind']==KIND_V2 else {})}
            publish_json(Path(str(target)+'.pending.json'),{'sourceRelative':origin.relative_to(store).as_posix(),'state':state})
            recover_publication(store,target,entry,plan,validation_mode)
            return verified
        with ThreadPoolExecutor(max_workers=count) as pool:
            jobs={pool.submit(transfer,task):task[1] for task in tasks}
            for future in as_completed(jobs):
                try:results.append(future.result())
                except Exception as error:errors.append({'path':jobs[future],'error':repr(error)})
                if len(results)%32==0 or errors:print(f'Overture: {len(results)}/{len(tasks)} verified, {len(errors)} failed',flush=True)
        report={'kind':'overture-sync-receipt-v2' if plan['kind']==KIND_V2 else 'overture-sync-receipt-v1','status':'failed' if errors else 'complete',
                'completedUtc':now(),'planSha256':plan['planSha256'],'release':plan['release'],
                'validationMode':validation_mode,'store':str(store),'workers':count,'hardware':hardware,'offline':offline,
                'files':sorted(results,key=lambda item:item['path']),'errors':errors,
                'downloadedBytes':sum(r['bytes'] for r in results if r['action']=='downloaded'),**({'products':plan['products']} if plan['kind']==KIND_V2 else {})}
        if load_plan(plan_file)!=plan:raise ValueError('Update plan changed during synchronization')
        publish_json(receipt,report)
        if errors:raise RuntimeError('Overture sync failed; completed files preserved. Inspect '+str(receipt))
        return {'status':'complete','receipt':str(receipt),'files':len(results),'workers':count,
                'downloadedBytes':report['downloadedBytes'],'release':plan['release']}
