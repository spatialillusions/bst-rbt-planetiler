"""Export selected logical resources as verified ordinary files, never links."""
import argparse,datetime,hashlib,json,os,shutil,sys,uuid
from pathlib import Path
sys.path.insert(0,str(Path(__file__).parent/'lib'))
from sea_ice_package_v2 import read,write,sha,logical,contained,clean_work
def inventory(root,roles=None):
 root=Path(root).resolve();catalog=read(root/'resources.json');rows=[dict(r) for r in catalog['files'] if not roles or r['role'] in roles]
 if not roles or 'sea-ice' in roles:
  package=root/'sea-ice';manifest=read(package/'package.json')
  for entry in manifest['files'].values():rows.append({'path':'sea-ice/'+entry['path'],'bytes':entry['bytes'],'sha256':entry['sha256'],'role':'sea-ice'})
  rows.append({'path':'sea-ice/package.json','bytes':(package/'package.json').stat().st_size,'sha256':sha(package/'package.json'),'role':'sea-ice'})
 seen=set()
 for row in rows:
  if row['path'] in seen:raise ValueError('Duplicate export destination')
  seen.add(row['path']);source=logical(root,row['path'])
  if source.stat().st_size!=row['bytes']:raise ValueError('Changed source size '+row['path'])
 return rows
def export(root,output,roles=None,reserve_gib=8):
 root=Path(root).resolve();output=Path(output).absolute();rows=inventory(root,roles);needed=sum(r['bytes'] for r in rows)
 if output.exists():raise ValueError('Fresh offline export directory required')
 if output.resolve().is_relative_to(root):raise ValueError('Offline export must be outside the source resource root')
 if shutil.disk_usage(output.parent).free<needed+reserve_gib*1024**3:raise ValueError('Target lacks requested data size plus free-space reserve')
 stage=output.parent/(output.name+'.copying-'+uuid.uuid4().hex[:8]);stage.mkdir();receipt_file=output.parent/(stage.name+'.source.json');journal=output.parent/(stage.name+'.cleanup.jsonl');completed=[]
 write(receipt_file,{'status':'copying','sourceRoot':str(root),'target':str(output),'logicalBytes':needed,'roles':roles,'ownedStage':str(stage)})
 try:
  for row in rows:
   source=logical(root,row['path']);before=source.stat();target=contained(stage,stage/row['path']);target.parent.mkdir(parents=True,exist_ok=True);h=hashlib.sha256()
   with source.open('rb') as inp,target.open('xb') as out:
    while block:=inp.read(4*1024*1024):out.write(block);h.update(block)
   after=source.stat();digest=h.hexdigest()
   if (before.st_ino,before.st_size,before.st_mtime_ns)!=(after.st_ino,after.st_size,after.st_mtime_ns):raise ValueError('Source changed during transfer '+row['path'])
   if row.get('sha256') and digest!=row['sha256']:raise ValueError('Source no longer matches recorded content '+row['path'])
   if sha(target)!=digest:raise ValueError('Destination hash mismatch '+row['path'])
   if os.path.samefile(source,target):raise ValueError('Offline export must be independent copied bytes')
   completed.append({**row,'sha256':digest})
  write(stage/'resources.json',{'schemaVersion':1,'kind':'verified-independent-offline-resource-collection','files':completed,'logicalBytes':needed,'sourceLinksMaterialized':True,'allFileHashesVerified':True})
  write(stage/'resource-root.json',{'schemaVersion':1,'owner':'bst-rbt-planetiler offline resources','sourceLinksMaterialized':True,'snapshotsImmutable':True})
  readme=root/'README.md'
  if readme.exists():shutil.copyfile(readme,stage/'README.md')
  stage.rename(output);write(receipt_file,{'status':'verified-independent-offline-copy','target':str(output),'logicalBytes':needed,'files':len(completed),'allFileHashesVerified':True,'noLinksInExport':True});return read(receipt_file)
 except BaseException as error:
  reclaimed=clean_work(stage,output.parent,journal);write(receipt_file,{'status':'failed-export-terminal-scratch-pruned','error':str(error),'filesCompleted':len(completed),'exclusiveScratchBytesReclaimed':reclaimed,'journal':str(journal)});raise
def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--data-root',required=True,type=Path);p.add_argument('--output',type=Path);p.add_argument('--roles',help='Comma-separated roles; omit for all selected resources');p.add_argument('--plan',action='store_true');p.add_argument('--reserve-gib',type=int,default=8);a=p.parse_args();roles=a.roles.split(',') if a.roles else None;rows=inventory(a.data_root,roles)
 if not rows:raise ValueError('No resources selected')
 if a.plan:print(json.dumps({'files':len(rows),'copyBytes':sum(r['bytes'] for r in rows),'requiredAdditionalReserveGiB':a.reserve_gib,'roles':sorted({r['role'] for r in rows})},indent=2));return
 if not a.output:raise ValueError('Explicit fresh --output required; use --plan first')
 print(json.dumps(export(a.data_root,a.output,roles,a.reserve_gib),indent=2))
if __name__=='__main__':main()
