from pathlib import Path
import sys,tempfile,unittest
import numpy as np
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.node_replay_oracle_v1 import lower_bound,gather_longs


class NodeOracleTest(unittest.TestCase):
    def test_bigendian_search_matches_small_native_oracle_at_every_chunk_boundary(self):
        keys=np.array([1,3,255,2**31-1],dtype='>u4');q=np.array([0,1,2,3,254,255,256,2**31-1,2**31],dtype=np.uint64)
        for chunk in (1,2,4,65536):
            self.assertEqual(np.searchsorted(keys.astype(np.uint64),q).tolist(),lower_bound(keys,q,chunk_queries=chunk).tolist())

    def test_huge_virtual_key_array_is_never_converted_or_copied(self):
        class Keys:
            def __len__(self):return 2**33
            def __array__(self,*args,**kwargs):raise AssertionError('Whole key-array conversion forbidden')
            def __getitem__(self,index):
                assert len(index)<=2
                return np.asarray(index,dtype=np.uint64)*2
        q=np.array([0,1,2**32+1,2**34],dtype=np.uint64)
        self.assertEqual([0,1,2**31+1,2**33],lower_bound(Keys(),q,chunk_queries=2).tolist())

    def test_search_empty_and_invalid_queries(self):
        self.assertEqual([0,0],lower_bound(np.array([],dtype='>u4'),np.array([0,1])).tolist())
        for query in (np.array([-1]),np.array([1.5]),np.array([[1]])):
            with self.assertRaises(ValueError):lower_bound(np.array([1]),query)
        with self.assertRaises(ValueError):lower_bound(np.array([1]),np.array([1]),chunk_queries=True)

    def test_parallel_gather_matches_exact_all_signed_raw_long_values(self):
        with tempfile.TemporaryDirectory() as folder:
            p=Path(folder)/'values';values=(np.arange(100000,dtype=np.int64)*9876543210123).astype('>i8')
            values[0]=-(2**63);values[1]=2**63-1;p.write_bytes(values.tobytes())
            positions=np.unique(np.r_[0,1,np.arange(5,99999,37),99999]).astype(np.int64)
            for workers in (1,4,8):
                actual,stats=gather_longs(p,positions,workers=workers,window_bytes=4096)
                self.assertEqual(values[positions].tobytes(),actual.tobytes())
                self.assertEqual(len(positions),stats['positions']);self.assertLessEqual(stats['bytesRead'],stats['readCalls']*4096)

    def test_gather_rejects_aliases_order_negative_outside_and_truncation(self):
        with tempfile.TemporaryDirectory() as folder:
            p=Path(folder)/'values';p.write_bytes(np.arange(10,dtype='>i8').tobytes())
            for positions in ([1,1],[2,1],[-1],[10]):
                with self.assertRaises(ValueError):gather_longs(p,np.array(positions))
            p.write_bytes(b'12345')
            with self.assertRaises(ValueError):gather_longs(p,np.array([0]))

    def test_gather_empty_and_bounds(self):
        with tempfile.TemporaryDirectory() as folder:
            p=Path(folder)/'values';p.write_bytes(b'')
            result,stats=gather_longs(p,np.array([],dtype=np.int64));self.assertEqual(0,len(result));self.assertEqual(0,stats['bytesRead'])
            for option in ({'workers':True},{'window_bytes':9},{'window_bytes':65537}):
                with self.assertRaises(ValueError):gather_longs(p,np.array([],dtype=np.int64),**option)


if __name__=='__main__':unittest.main()
