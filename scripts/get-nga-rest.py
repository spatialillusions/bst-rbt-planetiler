"""Resumable NGA coverage recovery using fixed object-ID snapshots, exact page membership,
hashes and complete counts. Does not replace the original catalog downloads.

Global and regional runs use separate directories/locks. Regional populated-place requests
include a 0.6 degree halo for RBT's 0.5 degree name lookup. The live service is not a
transactional historical snapshot: any changed page membership fails instead of drifting.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import csv
from datetime import datetime, timezone
import gzip
import hashlib
import json
import msvcrt
from pathlib import Path
import time
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream,"sha256").hexdigest()


def utc():
    return datetime.now(timezone.utc).isoformat()


def request(url, params=None):
    if params:
        url += "?" + urllib.parse.urlencode(params)
    for attempt in range(5):
        try:
            with urllib.request.urlopen(urllib.request.Request(url,headers={"User-Agent":"planetiler-rbt/source-coverage-validation"}),timeout=60) as response:
                value = json.load(response)
            if "error" in value:
                raise ValueError(value["error"])
            return value
        except Exception:
            if attempt == 4:
                raise
            time.sleep(min(15,2 ** attempt))


def page(path, url, params, ids, fields):
    state_path = Path(str(path) + ".source.json")
    cached = path.exists() and state_path.exists() and read(state_path).get("sha256") == digest(path)
    if cached:
        with gzip.open(path,"rt",encoding="utf-8") as stream:
            value = json.load(stream)
    else:
        value = request(url,{**params,"where":f"objectid >= {ids[0]} AND objectid <= {ids[-1]}","outFields":','.join(fields),"returnGeometry":"false","orderByFields":"objectid ASC","resultRecordCount":len(ids),"f":"json"})
    features = value.get("features",[])
    actual = [feature["attributes"]["objectid"] for feature in features]
    if actual != ids or value.get("exceededTransferLimit"):
        raise ValueError(f"NGA snapshot page changed or truncated: {ids[0]}..{ids[-1]}, expected {len(ids)}, got {len(actual)}")
    if not cached:
        partial = Path(str(path) + ".part")
        with gzip.open(partial,"wt",encoding="utf-8") as stream:
            json.dump(value,stream,ensure_ascii=False,separators=(',',':'))
        partial.replace(path)
        state_path.write_text(json.dumps({"status":"complete","sha256":digest(path),"rows":len(actual),"firstId":ids[0],"lastId":ids[-1],"completedUtc":utc()},indent=2)+'\n',encoding='utf-8')
    return len(actual)


def acquire(config, family, region):
    scope = region["id"] if region else "global"
    folder = ROOT / "test-data/auxiliary/nga-rest" / scope / family["id"]
    folder.mkdir(parents=True,exist_ok=True)
    with (folder / "download.lock").open("a+b") as lock:
        lock.seek(0); lock.write(b'0'); lock.flush(); lock.seek(0)
        msvcrt.locking(lock.fileno(),msvcrt.LK_NBLCK,1)
        try:
            run(config,family,region,folder)
        finally:
            lock.seek(0); msvcrt.locking(lock.fileno(),msvcrt.LK_UNLCK,1)


def run(config, family, region, folder):
    started = utc()
    url = config['service'] + '/' + str(family['layer'])
    params = {"where":"1=1","f":"json"}
    bounds = None
    if region:
        bounds = region['processingBounds']
        halo = 0.6 if family['id'] == 'populated_places' else 0.05
        bounds = [bounds[0]-halo,bounds[1]-halo,bounds[2]+halo,bounds[3]+halo]
        params.update({"geometry":','.join(map(str,bounds)),"geometryType":"esriGeometryEnvelope","inSR":4326,"spatialRel":"esriSpatialRelIntersects"})
    output = folder / "records.tsv"
    final = folder / "records.source.json"
    config_sha = digest(ROOT / "config/nga-rest-sources.json")
    if final.exists() and output.exists():
        previous = read(final)
        if previous.get('status') == 'complete' and previous.get('configSha256') == config_sha and previous.get('requestBounds') == bounds and previous.get('sha256') == digest(output):
            print(f"CACHED NGA {family['id']} {region['id'] if region else 'global'}",flush=True)
            return
        raise ValueError(f"Existing NGA output has different inputs: {folder}")
    snapshot_file = folder / "snapshot.json"
    if snapshot_file.exists():
        snapshot = read(snapshot_file)
        if snapshot['configSha256'] != config_sha or snapshot['requestBounds'] != bounds:
            raise ValueError('NGA snapshot belongs to different inputs')
    else:
        metadata = request(url,{"f":"json"})
        available = {field['name'] for field in metadata['fields']}
        if not set(config['fields']) <= available or not metadata.get('advancedQueryCapabilities',{}).get('supportsOrderBy'):
            raise ValueError('NGA service schema/query capability changed')
        (folder / "service-metadata.json").write_text(json.dumps(metadata,indent=2)+'\n',encoding='utf-8')
        response = request(url+'/query',{**params,"returnIdsOnly":"true"})
        ids = sorted(response['objectIds'] or [])
        if len(ids) != len(set(ids)) or (not ids and region is None):
            raise ValueError('Empty/duplicate NGA object-ID snapshot')
        count = request(url+'/query',{**params,"returnCountOnly":"true"})['count']
        if len(ids) != count:
            raise ValueError('NGA object-ID snapshot count differs from source count')
        snapshot = {"configSha256":config_sha,"service":url,"requestBounds":bounds,"count":count,"objectIds":ids,"startedUtc":started,"metadataSha256":digest(folder/'service-metadata.json')}
        snapshot_file.write_text(json.dumps(snapshot,separators=(',',':'))+'\n',encoding='utf-8')
    ids = snapshot['objectIds']; size = config['pageSize']; pages = folder/'pages'; pages.mkdir(exist_ok=True)
    batches = [ids[i:i+size] for i in range(0,len(ids),size)]
    print(f"NGA {family['id']} {region['id'] if region else 'global'}: {len(ids):,} rows in {len(batches)} fixed-ID pages",flush=True)
    completed = 0
    next_report = size*10
    pending = batches
    for recovery_round in range(3):
        failed = []; failures = []
        with ThreadPoolExecutor(max_workers=config['workers']) as pool:
            jobs = {pool.submit(page,pages/f'{batch[0]:012}-{batch[-1]:012}.json.gz',url+'/query',params,batch,config['fields']):batch for batch in pending}
            for job in as_completed(jobs):
                try:
                    completed += job.result()
                except Exception as error:
                    failed.append(jobs[job]); failures.append(str(error))
                    continue
                if completed >= next_report or completed == len(ids):
                    print(f"NGA {family['id']}: {completed:,}/{len(ids):,}",flush=True)
                    next_report = (completed//(size*10)+1)*(size*10)
        if not failed:
            break
        if recovery_round == 2:
            raise RuntimeError(f"NGA page recovery failed for {len(failed)} pages after three rounds: {failures[:5]}")
        print(f"NGA {family['id']}: retrying {len(failed)} failed pages after completing the remaining transfers",flush=True)
        pending = failed
    counts = {}
    partial = folder/'records.tsv.part'
    with partial.open('w',encoding='utf-8',newline='') as target:
        writer = csv.DictWriter(target,fieldnames=config['fields'],delimiter='\t',extrasaction='raise',lineterminator='\n'); writer.writeheader()
        for batch in batches:
            with gzip.open(pages/f'{batch[0]:012}-{batch[-1]:012}.json.gz','rt',encoding='utf-8') as stream:
                response = json.load(stream)
            for item in response['features']:
                attrs = item['attributes']
                lon,lat = float(attrs['long_dd']),float(attrs['lat_dd'])
                if not -180 <= lon <= 180 or not -90 <= lat <= 90:
                    raise ValueError(f"Invalid NGA coordinates for {attrs['objectid']}")
                writer.writerow({key:attrs.get(key) for key in config['fields']})
                country = attrs.get('cc_ft') or ''
                counts[country] = counts.get(country,0)+1
    after = request(url+'/query',{**params,"returnCountOnly":"true"})['count']
    if after != len(ids):
        raise ValueError('NGA service membership changed during acquisition; preserve this snapshot and investigate')
    partial.replace(output)
    state = {"status":"complete","id":"nga_geonames_"+family['id'],"scope":region['id'] if region else 'global',"path":str(output),"bytes":output.stat().st_size,"sha256":digest(output),"rows":completed,"countryCounts":counts,"configSha256":config_sha,"snapshotSha256":digest(snapshot_file),"requestBounds":bounds,"service":url,"publisher":"NGA","startedUtc":snapshot['startedUtc'],"completedUtc":utc(),"knownLimitations":["Live NGA service; fixed object IDs, exact per-page membership and final counts validated, but service attributes are not a transactional historical snapshot."]}
    final.write_text(json.dumps(state,indent=2)+'\n',encoding='utf-8')
    print(f"READY NGA {state['id']} {state['scope']}: {completed:,} rows",flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--families',nargs='+',default=['administrative_regions','hydrographic','populated_places'])
    parser.add_argument('--region')
    args = parser.parse_args()
    config = read(ROOT/'config/nga-rest-sources.json')
    region = next((area for area in read(ROOT/'config/osm-extracts.json')['extracts'] if area['id'] == args.region),None) if args.region else None
    if args.region and region is None:
        raise ValueError('Unknown region')
    for family in config['families']:
        if family['id'] in args.families:
            acquire(config,family,region)


if __name__ == '__main__':
    main()
