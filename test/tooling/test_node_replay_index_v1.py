import hashlib
from pathlib import Path
import random
import sys,tempfile,unittest
import numpy as np
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.node_replay_index_v1 import build_part


class NodeReplayIndexTest(unittest.TestCase):
    def setUp(self):self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name)
    def tearDown(self):self.tmp.cleanup()
    def part(self,keys,bucket=0,node_start=0,sparse_start=0,group_start=0):
        p=self.root/'keys';p.write_bytes(np.array(keys,dtype='>u4').tobytes())
        previous=None;slots=occupied=0
        for key in keys:
            slots+=key-previous if previous is not None and key>>8==previous>>8 else 1
            if previous is None or key>>8!=previous>>8:occupied+=1
            previous=key
        return {'path':str(p),'bucket':bucket,'keys':len(keys),'sparseValueSlots':slots,
            'occupied256IdGroups':occupied,'keyStreamSha256':hashlib.sha256(p.read_bytes()).hexdigest(),
            'groupStart':group_start,'nodeStart':node_start,'sparseStart':sparse_start}
    def values(self,result,name):
        return np.fromfile(result['files'][name]['path'],dtype='u1' if name=='pads' else '>u8').tolist()

    def test_known_sparse_gaps_and_empty_group_carry_next_group(self):
        p=self.part([1,3,255,256,258,513,1024]);r=build_part(p,self.root/'out',chunk_keys=2,chunk_groups=2)
        self.assertEqual([0,3,5,6,6],self.values(r,'sorted'))
        self.assertEqual([0,255,258,259,259],self.values(r,'sparse'))
        self.assertEqual([1,0,1,0,0],self.values(r,'pads'))
        self.assertEqual((7,260,5),(r['nodes'],r['sparseEnd'],r['groups']))

    def test_every_chunk_boundary_preserves_identical_indexes(self):
        p=self.part([0,3,8,254,255,256,260,511,512,770,1025])
        results=[build_part(p,self.root/str(n),chunk_keys=n,chunk_groups=n) for n in (1,2,3,4,8,100)]
        for name in ('sorted','sparse','pads'):
            self.assertEqual(1,len({Path(r['files'][name]['path']).read_bytes() for r in results}))

    def test_bucket_and_global_prefixes_above_32bit_slots_are_exact(self):
        start=(2<<23)-2;p=self.part([17,20,256],bucket=2,node_start=2**32+3,sparse_start=2**32+9,group_start=start)
        r=build_part(p,self.root/'out',chunk_keys=1,chunk_groups=1)
        self.assertEqual([2**32+3]*3+[2**32+5],self.values(r,'sorted'))
        self.assertEqual([2**32+9]*3+[2**32+13],self.values(r,'sparse'))
        self.assertEqual([17,17,17,0],self.values(r,'pads'))
        self.assertGreater(r['minimumNodeId'],2**32)

    def test_randomized_keys_match_independent_scalar_sdk_put_model(self):
        keys=sorted(random.Random(98).sample(range(4096),200));p=self.part(keys)
        r=build_part(p,self.root/'out',chunk_keys=7,chunk_groups=3)
        offsets=[];pads=[];sorted_offsets=[];slot=0;last=-1;last_offset=0
        for ordinal,key in enumerate(keys):
            group,offset=key>>8,key&255
            if group!=last:
                while len(offsets)<=group:offsets.append(slot);pads.append(offset);sorted_offsets.append(ordinal)
                last=group;last_offset=offset
            else:
                slot+=offset-last_offset-1;last_offset=offset
            slot+=1
        self.assertEqual(offsets,self.values(r,'sparse'));self.assertEqual(pads,self.values(r,'pads'))
        self.assertEqual(sorted_offsets,self.values(r,'sorted'))

    def test_changed_digest_and_cardinality_reject_without_touching_source(self):
        p=self.part([1,3,512]);original=Path(p['path']).read_bytes()
        for i,key in enumerate(('keyStreamSha256','keys','sparseValueSlots','occupied256IdGroups')):
            bad=dict(p);bad[key]='0'*64 if key=='keyStreamSha256' else bad[key]+1
            with self.assertRaises(ValueError):build_part(bad,self.root/str(i))
            self.assertEqual(original,Path(p['path']).read_bytes())

    def test_descending_duplicate_out_of_bucket_and_truncated_keys_reject(self):
        for i,keys in enumerate(([3,1],[1,1],[2**31])):
            p=self.part(keys)
            with self.assertRaises(ValueError):build_part(p,self.root/str(i))
        p=self.part([1]);Path(p['path']).write_bytes(b'123')
        with self.assertRaises(ValueError):build_part(p,self.root/'truncated')

    def test_empty_bucket_is_empty_and_cannot_overwrite_output(self):
        p=self.part([],bucket=9,group_start=123,node_start=99,sparse_start=101)
        r=build_part(p,self.root/'out');self.assertEqual(0,r['groups']);self.assertEqual(101,r['sparseEnd'])
        with self.assertRaises(ValueError):build_part(p,self.root/'out')

    def test_bounds_and_nonmonotonic_group_start_reject(self):
        p=self.part([1])
        for i,options in enumerate(({'chunk_keys':True},{'chunk_groups':0},{'chunk_groups':1048577})):
            with self.assertRaises(ValueError):build_part(p,self.root/str(i),**options)
        p['groupStart']=1
        with self.assertRaises(ValueError):build_part(p,self.root/'overlap')


if __name__=='__main__':unittest.main()
