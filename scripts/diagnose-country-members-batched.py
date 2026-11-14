"""Batch recover audited area/waterway members from the identical planet.

Creates a bounded dependency supplement, never country publication. Native
PBF filters share hardware-selected I/O settings. Run under a platform-specific
aggregate resource supervisor; the qualified large-data adapter is Windows.
"""
import argparse
import importlib.util
import math
import os
from pathlib import Path
import shutil
import sys
from lib.country_osm import input_identity,read,sha
from lib.hardware_policy import detect_hardware,worker_argument
from lib import member_gap_inventory as inventory
from lib.owned_process import now,run

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('member_gap_locks',ROOT/'scripts/prepare-global-places.py')
common=importlib.util.module_from_spec(spec);spec.loader.exec_module(common)
write=common.write


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-work',type=Path,required=True)
    parser.add_argument('--config',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True)
    args=parser.parse_args();base=args.base_work.resolve();work=args.work_directory.resolve();allowed=(ROOT/'test-output').resolve()
    if (any(path==allowed or not path.is_relative_to(allowed) for path in [base,work])
        or work==base or work.is_relative_to(base) or base.is_relative_to(work)):
        raise ValueError('Use a separate generated diagnostic work directory')
    work.mkdir(parents=True,exist_ok=True)
    with common.lock(work/'manager.lock'):
        if any((work/name).exists() for name in ['request.json','diagnostic.json','missing-dependencies.osm.pbf']):
            raise ValueError('Retain old diagnostic products and choose fresh work')
        hardware=detect_hardware();requested=worker_argument(os.environ.get('OSMIUM_POOL_THREADS','auto'))
        threads=min(16,max(1,math.ceil(hardware['effectiveCpuCount']))) if requested=='auto' else requested
        execution={'requestedIoThreads':requested,'ioThreads':threads,'hardware':hardware,
                   'environment':{'OSMIUM_POOL_THREADS':str(threads),'OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING':'true'}}
        environment=os.environ.copy();environment.update(execution['environment']);os.environ.update(execution['environment'])
        tool=ROOT/'.tools/geo/Library/bin/osmium.exe' if os.name=='nt' else Path(shutil.which('osmium') or '/missing-osmium')
        if not tool.is_file():raise ValueError('Provision the matching platform osmium runtime before recovery')
        source=base/'country.staging.osm.pbf';checkpoint=read(base/'extraction.complete.json')
        recipe=read(args.config);parent=(ROOT/recipe['input']).resolve();started=now()
        area_path=Path(str(source)+'.area-check.json');river_path=Path(str(source)+'.river-check.json')
        paths=[Path(__file__),ROOT/'scripts/lib/member_gap_inventory.py',ROOT/'scripts/lib/hardware_policy.py',
               ROOT/'scripts/lib/country_completion.py',ROOT/'scripts/lib/country_osm.py',ROOT/'scripts/lib/storage_paths.py',ROOT/'scripts/lib/owned_process.py',
               ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/check-osm-context.py',
               ROOT/'config/osm-area-rules.json',ROOT/'config/osm-relation-member-rules.json',args.config.resolve(),
               base/'extraction.complete.json',area_path,river_path,tool,Path(sys.executable)]
        import osmium
        runtime=Path(osmium.__file__).parent
        paths += sorted(runtime.rglob('*.py'))+sorted(runtime.glob('*.pyd'))+sorted(runtime.glob('*.so'))
        if os.name=='nt':paths += [ROOT/'scripts/lib/windows_job.py',ROOT/'scripts/lib/windows_large_job.py',ROOT/'scripts/run-windows-memory-bounded.py',ROOT/'config/geo-environment-win-64.lock',Path(sys.base_prefix)/f'python{sys.version_info.major}{sys.version_info.minor}.dll']
        pins={str(path):sha(path) for path in paths}
        initial=source.stat();parent_initial=parent.stat()
        def host_available():
            if os.name=='nt':
                from lib.windows_large_job import host_memory
                return host_memory()['availablePhysicalBytes']
            return detect_hardware()['availableMemoryBytes']
        def guard():
            if shutil.disk_usage(work).free<144*1024**3 or host_available()<8*1024**3:
                raise RuntimeError('Dependency diagnostic reached reserved host capacity')
            if sum(path.stat().st_size for path in work.rglob('*') if path.is_file())>2*1024**3:
                raise RuntimeError('Dependency diagnostic exceeded 2-GiB work cap')
            if (source.stat().st_size,source.stat().st_mtime_ns)!=(initial.st_size,initial.st_mtime_ns) or (parent.stat().st_size,parent.stat().st_mtime_ns)!=(parent_initial.st_size,parent_initial.st_mtime_ns):
                raise RuntimeError('Recovery source/parent changed during scan')
        guard()
        if checkpoint.get('status')!='verified-native-extraction' or initial.st_size!=checkpoint['bytes'] or sha(source)!=checkpoint['sha256']:
            raise ValueError('Rejected country extraction checkpoint bytes differ')
        for proof in checkpoint['artifacts']:
            if sha(Path(proof['path']))!=proof['sha256']:raise ValueError('Original extraction evidence changed')
        parent_identity=input_identity(parent,recipe['inputSha256'],recipe['inputBytes'])
        audited=inventory.examples(read(area_path),read(river_path),checkpoint['sha256'],initial.st_size,
                                   pins[str(ROOT/'scripts/check-osm-context.py')],pins[str(ROOT/'config/osm-area-rules.json')],
                                   pins[str(ROOT/'config/osm-relation-member-rules.json')])
        relation_ids={rid for values in audited.values() for rid,way,role in values}
        write(work/'request.json',{'kind':'country-member-gap-batch-v2','startedUtc':started,'sourceSha256':checkpoint['sha256'],
                                  'parent':parent_identity,'relationIds':sorted(relation_ids),'execution':execution,'pins':pins})
        print('BATCH country relations '+str(len(relation_ids))+'; native I/O threads '+str(threads),flush=True)
        selected=inventory.relations(source,relation_ids);guard()
        river_rule=next(row for row in read(ROOT/'config/osm-relation-member-rules.json') if row['table']=='waterway_relation')
        required,refs=inventory.required(selected,read(ROOT/'config/osm-area-rules.json'),river_rule)
        print('BATCH country ways '+str(len(refs))+' required IDs in one native-filtered scan',flush=True)
        present=inventory.present_ways(source,refs);guard();missing=inventory.reproduce(required,present,audited)
        relation_file=work/'relation-ids.txt';relation_file.write_text(''.join('r'+str(rid)+'\n' for rid in sorted(relation_ids)),encoding='utf-8',newline='')
        original_file=work/'parent-relations.osm.pbf'
        run([tool,'getid',parent,'--id-file',relation_file,'--verbose','--no-progress','-o',original_file],work,'parent-relations',environment,guard,ROOT)
        if original_file.stat().st_size>64*1024**2:raise ValueError('Parent relation selection exceeds bounded transport')
        original=inventory.relations(original_file,relation_ids)
        if original!=selected:raise ValueError('Country and parent relation metadata/tags/member order differ')
        ids=work/'missing-way-ids.txt';ids.write_text(''.join('w'+str(ref)+'\n' for ref in sorted(missing)),encoding='utf-8',newline='')
        records=[{'relation':original[rid],
                  'presentRequiredWays':sorted({way for values in required.values() for rel,way,role in values if rel==rid and way in present}),
                  'missingRequiredWays':sorted({way for values in required.values() for rel,way,role in values if rel==rid and way in missing})} for rid in sorted(relation_ids)]
        write(work/'missing-inventory.json',{'status':'verified-country-gaps','sourceSha256':checkpoint['sha256'],'parent':parent_identity,
                                           'relations':records,'missingWays':len(missing),
                                           'areaMemberOccurrences':sum(audited['area'].values()),'waterwayMemberOccurrences':sum(audited['waterway'].values())})
        dependencies=work/'missing-dependencies.osm.pbf'
        print('RECOVER '+str(len(missing))+' missing ways and referenced nodes from the identical planet',flush=True)
        try:
            run([tool,'getid',parent,'--add-referenced','--id-file',ids,'--verbose-ids','--verbose','--no-progress','-o',dependencies],work,'dependencies',environment,guard,ROOT)
        except RuntimeError as error:
            # The pinned tool exits 1 for both missing IDs and processing errors.
            # Do not reinterpret an arbitrary failed read as original absence.
            if not dependencies.is_file() or dependencies.stat().st_size>64*1024**2:raise
            found=inventory.present_ways(dependencies,missing)
            native=read(work/'native-run.json');log=work/'dependencies.stderr.log'
            if log.stat().st_size>8*1024**2:raise
            absent=inventory.original_missing_ways(native,log.read_text(encoding='utf-8',errors='strict'),missing,found)
            write(work/'parent-missing-ways.json',{'status':'incomplete-original-planet-dependencies','parent':parent_identity,
                                                 'requestedWays':sorted(missing),'foundWays':sorted(found),'missingWays':sorted(absent),
                                                 'nativeExitCode':native['exitCode'],'nativeLogSha256':sha(log)})
            raise ValueError('Original planet lacks required ways; preserve evidence, do not publish a complete supplement') from error
        if dependencies.stat().st_size>64*1024**2:raise ValueError('Recovered dependency transport exceeds 64-MiB cap')
        found=inventory.present_ways(dependencies,missing)
        if found!=missing:
            write(work/'parent-missing-ways.json',{'status':'incomplete-original-planet-dependencies','parent':parent_identity,
                                                 'requestedWays':sorted(missing),'foundWays':sorted(found),'missingWays':sorted(missing-found)})
            raise ValueError('Original planet lacks required ways; preserve evidence, do not publish a complete supplement')
        run([tool,'check-refs',dependencies],work,'dependency-nodes',environment,guard,ROOT)
        from lib.country_completion import check_overlap
        overlap=check_overlap(source,dependencies,missing);guard();write(work/'supplement-overlap.json',overlap)
        if input_identity(parent,recipe['inputSha256'],recipe['inputBytes'])!=parent_identity or sha(source)!=checkpoint['sha256'] or any(sha(Path(path))!=digest for path,digest in pins.items()):
            raise ValueError('Diagnostic source/code changed during recovery')
        artifacts=[work/'request.json',work/'missing-inventory.json',ids,relation_file,original_file,work/'supplement-overlap.json',*work.glob('*.stdout.log'),*work.glob('*.stderr.log')]
        write(work/'diagnostic.json',{'kind':'country-member-gap-batch-v2','status':'complete-dependency-supplement-not-country-publication',
                                     'startedUtc':started,'completedUtc':now(),'sourceSha256':checkpoint['sha256'],'parent':parent_identity,
                                     'pins':pins,'execution':execution,'missingWays':len(missing),'path':str(dependencies),
                                     'bytes':dependencies.stat().st_size,'sha256':sha(dependencies),
                                     'artifacts':[{'path':str(path),'sha256':sha(path)} for path in artifacts],
                                     'next':'Merge same-snapshot supplement, repeat complete node/member checks and publish only fully verified country input.'})
        print('READY diagnostic dependency supplement; country publication remains pending',flush=True)


if __name__=='__main__':main()
