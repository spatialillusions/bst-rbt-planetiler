"""Reconstruct pinned SDK 256-ID lookup indexes from conserved sorted IDs.

Diagnostic outputs only. Coordinate files are never opened for writing and no
input is truncated. All offsets are counts of values, not byte offsets. Dense
empty groups deliberately carry the *next* occupied group's index/padding,
matching the actual SDK put loops. Full key hashes/cardinalities must match.
"""
import hashlib
from pathlib import Path
import numpy as np


def build_part(part, output, *, chunk_keys=1_048_576, chunk_groups=1_048_576):
    for name,value in (('chunk keys',chunk_keys),('chunk groups',chunk_groups)):
        if type(value) is not int or not 1<=value<=1_048_576:
            raise ValueError('Invalid bounded '+name)
    source=Path(part['path']);output=Path(output)
    if output.exists():raise ValueError('Use fresh index-part output')
    bucket=part['bucket'];start=part['groupStart'];node_start=part['nodeStart']
    sparse_start=part['sparseStart']
    for name,value in (('bucket',bucket),('group start',start),('node start',node_start),('sparse start',sparse_start)):
        if type(value) is not int or value<0:raise ValueError('Invalid '+name)
    if bucket>=10:raise ValueError('SDK SmallLongs has ten 31-bit ID buckets')
    before=source.stat()
    if before.st_size%4:raise ValueError('Truncated ID bucket')
    output.mkdir(parents=True,exist_ok=False)
    paths={name:output/(name+'.bin') for name in ('sorted','sparse','pads')}
    total=occupied=0;cursor=start;position=sparse_start;previous=None;digest=hashlib.sha256()
    minimum=maximum=None
    with source.open('rb') as stream,paths['sorted'].open('xb') as sorted_out,\
            paths['sparse'].open('xb') as sparse_out,paths['pads'].open('xb') as pads_out:
        while True:
            keys=np.fromfile(stream,dtype='>u4',count=chunk_keys)
            if not keys.size:break
            digest.update(keys.tobytes())
            if int(keys[-1])>=2**31 or not bool(np.all(keys[1:]>keys[:-1])) or (previous is not None and int(keys[0])<=previous):
                raise ValueError('Node IDs must be strictly ordered in a 31-bit bucket')
            ids=keys.astype(np.uint64)+(bucket<<31)
            if minimum is None:minimum=int(ids[0])
            maximum=int(ids[-1])
            increments=np.ones(keys.size,dtype=np.uint64)
            same=(keys[1:]>>8)==(keys[:-1]>>8)
            increments[1:][same]=(keys[1:]-keys[:-1])[same]
            if previous is not None and previous>>8==int(keys[0])>>8:
                increments[0]=int(keys[0])-previous
            positions=np.cumsum(increments,dtype=np.uint64)+position-1
            fresh=np.ones(keys.size,dtype=np.bool_)
            fresh[1:]=(ids[1:]>>8)!=(ids[:-1]>>8)
            if previous is not None:fresh[0]=previous>>8!=int(keys[0])>>8
            selected=np.flatnonzero(fresh)
            if selected.size:
                groups=ids[selected]>>8
                if int(groups[0])<cursor:raise ValueError('Overlapping/out-of-order index groups')
                sorted_positions=selected.astype(np.uint64)+node_start+total
                sparse_positions=positions[selected]
                pads=(ids[selected]&255).astype(np.uint8)
                end=int(groups[-1])+1
                while cursor<end:
                    stop=min(end,cursor+chunk_groups)
                    chosen=np.searchsorted(groups,np.arange(cursor,stop,dtype=np.uint64),side='left')
                    sorted_out.write(sorted_positions[chosen].astype('>u8').tobytes())
                    sparse_out.write(sparse_positions[chosen].astype('>u8').tobytes())
                    pads_out.write(pads[chosen].tobytes())
                    cursor=stop
                occupied+=int(selected.size)
            position=int(positions[-1])+1;total+=int(keys.size);previous=int(keys[-1])
    after=source.stat()
    if (before.st_size,before.st_mtime_ns)!=(after.st_size,after.st_mtime_ns):raise ValueError('ID source changed')
    if total!=part['keys'] or position-sparse_start!=part['sparseValueSlots']:
        raise ValueError('Rebuilt node/sparse cardinality differs')
    if digest.hexdigest()!=part['keyStreamSha256']:raise ValueError('Conserved ID bucket digest differs')
    if occupied!=part['occupied256IdGroups']:raise ValueError('Occupied group count differs')
    groups=cursor-start
    for name,path in paths.items():
        if path.stat().st_size!=groups*(1 if name=='pads' else 8):raise ValueError('Dense index length differs')
    result={'bucket':bucket,'groupStart':start,'groups':groups,'nodeStart':node_start,'nodes':total,
        'sparseStart':sparse_start,'sparseEnd':position,'occupiedGroups':occupied,'minimumNodeId':minimum,
        'maximumNodeId':maximum,'keyStreamSha256':digest.hexdigest(),'files':{}}
    for name,path in paths.items():
        with path.open('rb') as f:h=hashlib.file_digest(f,'sha256').hexdigest()
        result['files'][name]={'path':str(path.resolve()),'bytes':path.stat().st_size,'sha256':h}
    return result
