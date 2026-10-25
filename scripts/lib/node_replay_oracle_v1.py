"""Bounded independent raw-file oracle; never casts an entire key bucket.

Sorted, deduplicated queries allow parallel page reads rather than a single
thread faulting an unordered multi-billion-element mmap. No SDK getter used.
"""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import numpy as np


def lower_bound(keys,queries,*,chunk_queries=65536):
    if type(chunk_queries) is not int or not 1<=chunk_queries<=65536:raise ValueError('Invalid query chunk bound')
    query=np.asarray(queries)
    if query.dtype.kind not in 'ui' or query.ndim!=1 or np.any(query<0):raise ValueError('Use nonnegative integer queries')
    result=np.empty(len(query),dtype=np.int64)
    for start in range(0,len(query),chunk_queries):
        values=query[start:start+chunk_queries]
        lo=np.zeros(len(values),dtype=np.int64);hi=np.full(len(values),len(keys),dtype=np.int64)
        while True:
            active=np.flatnonzero(lo<hi)
            if not active.size:break
            middle=lo[active]+(hi[active]-lo[active])//2
            less=keys[middle]<values[active]
            lo[active[less]]=middle[less]+1
            hi[active[~less]]=middle[~less]
        result[start:start+len(values)]=lo
    return result


def gather_longs(path,positions,*,workers=8,window_bytes=4096):
    positions=np.asarray(positions)
    if (positions.ndim!=1 or positions.dtype.kind not in 'ui' or np.any(positions<0) or
            np.any(positions[1:]<=positions[:-1])):raise ValueError('Use sorted distinct nonnegative value positions')
    if type(workers) is not int or not 1<=workers<=20:raise ValueError('Invalid oracle worker count')
    if type(window_bytes) is not int or not 8<=window_bytes<=65536 or window_bytes%8:raise ValueError('Invalid oracle I/O window')
    path=Path(path);size=path.stat().st_size
    if size%8 or len(positions) and int(positions[-1])>=size//8:raise ValueError('Value position outside complete long file')
    result=np.empty(len(positions),dtype='>i8');slots=window_bytes//8
    def read_range(index):
        lo=index*len(positions)//workers;end=(index+1)*len(positions)//workers;reads=read_bytes=0
        with path.open('rb',buffering=0) as stream:
            while lo<end:
                base=int(positions[lo])//slots*slots;limit=min(base+slots,size//8)
                hi=min(end,int(np.searchsorted(positions,limit,side='left')))
                stream.seek(base*8);block=stream.read((limit-base)*8)
                if len(block)!=(limit-base)*8:raise ValueError('Short raw oracle read')
                values=np.frombuffer(block,dtype='>i8');result[lo:hi]=values[positions[lo:hi]-base]
                reads+=1;read_bytes+=len(block);lo=hi
        return {'reads':reads,'bytes':read_bytes}
    with ThreadPoolExecutor(workers) as pool:stats=list(pool.map(read_range,range(workers)))
    return result,{'workers':workers,'windowBytes':window_bytes,'positions':len(positions),
        'readCalls':sum(s['reads'] for s in stats),'bytesRead':sum(s['bytes'] for s in stats)}
