"""Compare complete native SQL rows with candidate rows, including exact point coordinates."""
import argparse
from collections import Counter
import json
import math
from pathlib import Path
import struct

ROOT=Path(__file__).resolve().parents[1]
FIELDS=['name','desig_cd','class','name_rank','display','scalerank','min_label']

def point(hexadecimal):
    raw=bytes.fromhex(hexadecimal)
    if len(raw)<5 or raw[0] not in [0,1]:raise ValueError('Expected two-dimensional native EWKB point')
    order='<' if raw[0] else '>';kind=struct.unpack_from(order+'I',raw,1)[0];offset=5
    if kind==0x20000001:
        if len(raw)!=25 or struct.unpack_from(order+'I',raw,5)[0]!=4326:raise ValueError('Native point CRS/length differs')
        offset=9
    elif kind!=1 or len(raw)!=21:raise ValueError('Expected two-dimensional native EWKB point')
    xy=struct.unpack_from(order+'dd',raw,offset)
    if not all(map(math.isfinite,xy)):raise ValueError('Native point is nonfinite')
    return xy

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--reference',type=Path,required=True);p.add_argument('--candidate',type=Path,required=True);p.add_argument('--output',type=Path,required=True);args=p.parse_args()
    out=args.output.resolve()
    if out.exists() or not out.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Use a fresh generated row comparison')
    for source in [args.reference,args.candidate]:
        if source.stat().st_size>32*1024**2:raise ValueError('Row input exceeds 32 MiB')
    ref=json.loads(args.reference.read_text());cand=json.loads(args.candidate.read_text())
    if ref['columns']!=FIELDS+['geometryEwkb'] or cand['columns']!=FIELDS+['longitude','latitude'] or max(len(ref['rows']),len(cand['rows']))>10000:raise ValueError('Row schema/count differs')
    a=Counter(tuple(row[:-1])+point(row[-1]) for row in ref['rows']);b=Counter(tuple(row) for row in cand['rows']);left=a-b;right=b-a
    result={'status':'pass' if a==b else 'differences','nativeRows':sum(a.values()),'candidateRows':sum(b.values()),'matchedRows':sum((a&b).values()),'referenceOnly':sum(left.values()),'candidateOnly':sum(right.values()),'referenceExamples':list(left.items())[:50],'candidateExamples':list(right.items())[:50],'scope':'All original SQL attributes and exact double point coordinates; numeric int/double carriers compared by value; EWKB SRID wrapper validated then excluded'}
    out.parent.mkdir(parents=True,exist_ok=True);out.write_text(json.dumps(result,indent=2,ensure_ascii=False)+'\n',encoding='utf-8',newline='');print(json.dumps({k:v for k,v in result.items() if k not in ['referenceExamples','candidateExamples']}))

if __name__=='__main__':main()
