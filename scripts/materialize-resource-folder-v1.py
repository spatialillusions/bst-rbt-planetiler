"""Consolidate immutable inputs without moving active paths or duplicating bulk bytes.

Same-volume file hardlinks are ordinary offline-copyable files, not directory
junctions. Copying this folder to another disk materializes independent bytes.
"""
import argparse,datetime,hashlib,json,os,shutil,sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).parent/'lib'))
from sea_ice_package_v1 import contained,read,sha,write
def files(source):
 source=source.resolve()
 if source.is_file():yield source,Path(source.name);return
 for base,dirs,names in os.walk(source,followlinks=False):
  for name in dirs:
   p=Path(base)/name
   if p.is_symlink() or (hasattr(p,'is_junction') and p.is_junction()):raise ValueError('Unregistered directory link '+str(p))
  for name in sorted(names):
   p=Path(base)/name
   if name.endswith(('.part','.tmp','.lock','-wal','-shm')):continue
   contained(source,p)
   if any(Path(str(p)+suffix).exists() for suffix in ['-wal','-journal']):raise ValueError('Active/uncheckpointed database '+str(p))
   yield p,p.relative_to(source)
def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--data-root',required=True,type=Path);p.add_argument('--project-root',required=True,type=Path);p.add_argument('--buildings-root',required=True,type=Path);p.add_argument('--sea-ice-source',required=True,type=Path);p.add_argument('--apply',action='store_true');a=p.parse_args();root=a.data_root.resolve();assert (root/'resource-root.json').exists()
 inputs=a.project_root.resolve()/'inputs';base_receipt=read(inputs/'extracts/global-base.osm.pbf.source.json');planets=[]
 for candidate in (inputs/'openstreetmap').glob('*.osm.pbf'):
  receipt=Path(str(candidate)+'.sha256.json')
  if receipt.exists() and read(receipt).get('sha256')==base_receipt.get('inputSha256'):planets.append(candidate)
 if len(planets)!=1:raise ValueError('Need exactly one authenticated original planet matching the processing-PBF input SHA')
 planet=planets[0]
 roles=[('osm',planet,'osm/planet.osm.pbf'),('osm-receipt',Path(str(planet)+'.sha256.json'),'osm/planet.osm.pbf.sha256.json'),('osm-base',inputs/'extracts/global-base.osm.pbf','osm/global-base.osm.pbf'),('osm-base-receipt',inputs/'extracts/global-base.osm.pbf.source.json','osm/global-base.osm.pbf.source.json'),('buildings',a.buildings_root,'buildings/2026-09-23.1'),('auxiliary',inputs/'auxiliary','auxiliary'),('prepared',inputs/'prepared','prepared'),('fonts',inputs/'tileserver-gl/fonts','map-assets/fonts'),('styles',inputs/'tileserver-gl/styles','map-assets/styles'),('sea-ice-sources',a.sea_ice_source/'raw','source-data/sea-ice/raw'),('sea-ice-source-masks',a.sea_ice_source/'prepared','source-data/sea-ice/prepared')]
 rows=[];summary={}
 for role,source,destination in roles:
  count=size=0
  for file,relative in files(source):
   # The historical preparation folder also contains bulky comparison outputs.
   if role=='sea-ice-source-masks' and not (file.name.endswith('_coverage.tif') or file.name in ['dataset.source.json']):continue
   dest=destination if source.is_file() else str(Path(destination)/relative).replace('\\','/');s=file.stat();expected=None
   if s.st_size<1024**2:expected=sha(file)
   else:
    for candidate in [Path(str(file)+'.source.json'),file.with_suffix('.source.json'),Path(str(file)+'.sha256.json')]:
     if candidate.exists():
      try:
       receipt=read(candidate)
       if receipt.get('bytes')==s.st_size and isinstance(receipt.get('sha256'),str):expected=receipt['sha256'];break
      except (ValueError,UnicodeError):pass
   rows.append({'path':dest,'role':role,'bytes':s.st_size,'sha256':expected,'source':str(file),'sourceInode':s.st_ino,'sourceMtimeNs':s.st_mtime_ns});count+=1;size+=s.st_size
  summary[role]={'files':count,'logicalBytes':size}
 total=sum(r['bytes'] for r in rows);print(json.dumps({'roles':summary,'totalLogicalBytes':total,'bulkCopyBytes':0,'mode':'same-volume-hardlinks' if a.apply else 'plan'},indent=2),flush=True)
 if not a.apply:return
 if shutil.disk_usage(root).free<8*1024**3:raise ValueError('Resource-root metadata reserve')
 # Reject cross-device sources before creating any large hierarchy. No copy fallback.
 if any(Path(r['source']).stat().st_dev!=root.stat().st_dev for r in rows):raise ValueError('Sources are on another filesystem; use explicit offline export instead of implicit bulk copying')
 log=root/'receipts/resource-links.jsonl';log.parent.mkdir(exist_ok=True);new=reused=0
 for row in rows:
  src=Path(row['source']);target=contained(root,root/row['path']);before=src.stat()
  if (before.st_ino,before.st_size,before.st_mtime_ns)!=(row['sourceInode'],row['bytes'],row['sourceMtimeNs']):raise ValueError('Source changed during inventory: '+str(src))
  target.parent.mkdir(parents=True,exist_ok=True)
  if target.exists():
   if not os.path.samefile(src,target):raise ValueError('Existing resource differs; never overwritten: '+str(target))
   reused+=1
  else:os.link(src,target);new+=1
  if not os.path.samefile(src,target):raise ValueError('Hardlink identity mismatch')
  with log.open('a',encoding='utf-8') as f:f.write(json.dumps({**row,'target':str(target),'action':'same-inode-file-link','existingSourcePathRetained':True})+'\n')
 public=[{k:v for k,v in row.items() if k in ['path','role','bytes','sha256']} for row in rows]
 write(root/'resources.json',{'schemaVersion':1,'kind':'immutable-offline-resource-collection','roles':summary,'logicalBytes':total,'files':public,'verification':'Same-file inode identity at local materialization; recorded content pins where available. Offline export hashes every copied file.','linkedFilesAreNotIndependentBackups':True,'updates':'Never edit in place; use new version names. Copying to another disk creates independent bytes.'})
 write(root/'receipts/resource-materialization.json',{'status':'materialized-without-moving-active-inputs','newLinks':new,'reusedLinks':reused,'logicalBytes':total,'bulkBytesCopied':0,'sourcePathsRetained':True,'timeUtc':datetime.datetime.now(datetime.timezone.utc).isoformat()});print(json.dumps({'newLinks':new,'reusedLinks':reused,'bulkBytesCopied':0}))
if __name__=='__main__':main()
