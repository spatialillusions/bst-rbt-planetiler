"""Producer-owned offline NGA TSV assembly from a frozen downloaded page snapshot."""
import argparse
import csv
import gzip
import json
import math
import os
from pathlib import Path
import re
from lib.prepared_source_receipts import evidence_pin,file_lock,publish,read_json,stamp,utc


class BoundedText:
    def __init__(self,target,maximum):self.target=target;self.maximum=maximum;self.bytes=0
    def write(self,value):
        count=len(value.encode('utf-8'))
        if self.bytes+count>self.maximum:raise ValueError('NGA output byte ceiling exceeded')
        result=self.target.write(value);self.bytes+=count;return result


def generate(request):
    if request.get('schema')!='bst.nga-fresh-snapshot/v1':raise ValueError('Explicit frozen NGA snapshot request required')
    pins={}
    def checked(path,maximum=256*1024**2):
        path=Path(path).absolute();before=stamp(path)
        if before['size']>maximum:raise ValueError('NGA source metadata/page size ceiling exceeded')
        pin=evidence_pin(path)
        if stamp(path)!=before:raise ValueError('NGA source changed while reading')
        pins[str(path)]=dict(pin=pin,source_stamp=before)
        return read_json(path)
    raw=Path(request['source_directory']).absolute();output=Path(request['output']).absolute()
    if raw.resolve(strict=True)!=raw or any(p.is_symlink() or p.is_junction() for p in (raw,*raw.parents)):
        raise ValueError('Physical NGA source root required')
    if output.exists() or output.resolve().is_relative_to(raw) or raw.is_relative_to(output.resolve()):
        raise ValueError('Fresh disjoint NGA output root required')
    maximum=request.get('maximum_output_bytes')
    if type(maximum)is not int or not 0<maximum<=4*1024**3:raise ValueError('Finite NGA output byte budget required')
    output.mkdir(parents=True)
    started=utc();published=False
    with file_lock(raw/'download.lock'):
        try:
            original=checked(raw/'records.source.json',2*1024**2)
            config=checked(request['configuration'],2*1024**2)
            snapshot=checked(raw/'snapshot.json')
            metadata=checked(raw/'service-metadata.json',16*1024**2)
            fields=config['fields'];size=config['pageSize'];ids=snapshot['objectIds']
            if (original.get('status')!='complete' or original.get('scope')!='global' or original.get('requestBounds') is not None
                or original.get('configSha256')!=pins[str(Path(request['configuration']).absolute())]['pin']['sha256']
                or original.get('snapshotSha256')!=pins[str(raw/'snapshot.json')]['pin']['sha256']
                or snapshot.get('configSha256')!=original['configSha256'] or snapshot.get('requestBounds') is not None
                or snapshot.get('service')!=original.get('service')
                or snapshot.get('metadataSha256')!=pins[str(raw/'service-metadata.json')]['pin']['sha256']):
                raise ValueError('NGA original download/config/snapshot metadata differs')
            if (type(original.get('bytes'))is not int or not 0<original['bytes']<=maximum
                or not re.fullmatch('[0-9a-f]{64}',original.get('sha256',''))):raise ValueError('NGA original assembly exceeds the output budget or lacks SHA')
            if (not isinstance(fields,list) or not 1<=len(fields)<=128 or len(set(fields))!=len(fields)
                or any(not isinstance(f,str) or not f or '\t' in f or '\n' in f for f in fields)
                or not {'objectid','long_dd','lat_dd','cc_ft'}<=set(fields)
                or not set(fields)<={f['name'] for f in metadata['fields']}
                or type(size)is not int or not 1<=size<=5000):raise ValueError('NGA frozen field/page schema differs')
            if (not isinstance(ids,list) or not 0<len(ids)<=20000000 or any(type(i)is not int or i<=0 for i in ids)
                or ids!=sorted(set(ids)) or type(snapshot.get('count'))is not int or type(original.get('rows'))is not int
                or snapshot['count']!=len(ids) or original['rows']!=len(ids)):
                raise ValueError('NGA fixed snapshot IDs/count differ')
            if (len(ids)+size-1)//size>10000:raise ValueError('NGA page-count/receipt allocation ceiling exceeded')
            counts={};rows=0;pages=0;temporary=output/'records.tsv.part'
            with temporary.open('x',encoding='utf-8',newline='') as target:
                writer=csv.DictWriter(BoundedText(target,maximum),fieldnames=fields,delimiter='\t',extrasaction='raise',lineterminator='\n');writer.writeheader()
                for offset in range(0,len(ids),size):
                    batch=ids[offset:offset+size]
                    path=raw/'pages'/f'{batch[0]:012}-{batch[-1]:012}.json.gz'
                    before=stamp(path)
                    if before['size']>32*1024**2:raise ValueError('NGA compressed page size ceiling exceeded')
                    pin=evidence_pin(path);receipt=checked(str(path)+'.source.json',2*1024**2)
                    if (receipt.get('status')!='complete' or receipt.get('sha256')!=pin['sha256']
                        or type(receipt.get('rows'))is not int or receipt['rows']!=len(batch) or receipt.get('firstId')!=batch[0] or receipt.get('lastId')!=batch[-1]):
                        raise ValueError('NGA raw page checksum/ID receipt differs')
                    with gzip.open(path,'rb') as stream:data=stream.read(64*1024**2+1)
                    if len(data)>64*1024**2:raise ValueError('NGA decoded page size ceiling exceeded')
                    page=json.loads(data);features=page.get('features',[])
                    if page.get('exceededTransferLimit') or [f['attributes']['objectid'] for f in features]!=batch:
                        raise ValueError('NGA page membership changed or truncated')
                    for item in features:
                        attrs=item['attributes'];lon,lat=float(attrs['long_dd']),float(attrs['lat_dd'])
                        if not math.isfinite(lon) or not math.isfinite(lat) or not -180<=lon<=180 or not -90<=lat<=90:
                            raise ValueError('NGA source coordinate is invalid')
                        writer.writerow({key:attrs.get(key) for key in fields})
                        country=attrs.get('cc_ft') or '';counts[country]=counts.get(country,0)+1;rows+=1
                    target.flush()
                    if temporary.stat().st_size>maximum:raise ValueError('NGA output byte ceiling exceeded')
                    if stamp(path)!=before:raise ValueError('NGA source page changed during generation')
                    pins[str(path)]=dict(pin=pin,source_stamp=before);pages+=1
                target.flush();os.fsync(target.fileno())
            actual=evidence_pin(temporary)
            if (rows!=len(ids) or counts!=original.get('countryCounts') or actual['bytes']!=original.get('bytes')
                or actual['sha256']!=original.get('sha256')):raise ValueError('Fresh NGA result differs from the verified raw snapshot assembly')
            for path,row in pins.items():
                if stamp(path)!=row['source_stamp']:raise ValueError('Frozen NGA input identity changed')
            path=output/'records.tsv';os.rename(temporary,path);published=True
            source=dict(original,path=str(path),bytes=actual['bytes'],sha256=actual['sha256'],completedUtc=utc(),
                generation='Fresh offline assembly from retained fixed raw pages; original TSV not read or copied',
                raw_input_count=len(pins),live_membership_rechecked=False,
                knownLimitations=[*original.get('knownLimitations',[]),'Offline frozen snapshot; no claim of current live NGA membership'])
            publish(output/'records.source.json',source)
            result=dict(schema='bst.nga-fresh-snapshot-result/v1',status='fresh-offline-nga-assembly-verified',startedUtc=started,completedUtc=utc(),
                rows=rows,pages=pages,output=evidence_pin(path),source_metadata=evidence_pin(output/'records.source.json'),
                inputs=list(pins.values()),download_bytes=0,original_tsv_read=False)
            publish(output/'result.json',result);return result
        except BaseException as error:
            publish(output/'result.failed.json',dict(status='failed-no-accepted-nga-handoff',error=repr(error),startedUtc=started,
                completedUtc=utc(),payload_published_before_failure=published))
            raise


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--request-json',required=True,help='Frozen bst.nga-fresh-snapshot/v1 request JSON')
    args=parser.parse_args()
    if len(args.request_json.encode('utf-8'))>2*1024**2:
        parser.error('Snapshot request exceeds the metadata limit')
    print(json.dumps(generate(json.loads(args.request_json)),indent=2))
