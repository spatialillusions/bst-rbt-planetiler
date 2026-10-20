"""Small offline recovery tests; Windows stdlib only, no full GIS environment needed."""
import gzip
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/get-nga-rest.py"
SPEC = importlib.util.spec_from_file_location("nga_rest",SCRIPT)
NGA = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(NGA)


class NgaRecoveryTest(unittest.TestCase):
    def test_completed_pages_survive_a_later_retry_round(self):
        config = {'service':'https://example.invalid/MapServer','fields':['objectid','lat_dd','long_dd','cc_ft'],'pageSize':1,'workers':1}
        metadata = {'fields':[{'name':name} for name in config['fields']],'advancedQueryCapabilities':{'supportsOrderBy':True}}
        attempts = {1:0,3:0}
        def request(url,params):
            if 'returnIdsOnly' in params:
                return {'objectIds':[1,3]}
            if 'returnCountOnly' in params:
                return {'count':2}
            if 'outFields' not in params:
                return metadata
            oid = 3 if '>= 3 ' in params['where'] else 1
            attempts[oid] += 1
            if oid == 3 and attempts[oid] == 1:
                raise ConnectionError('transient service disconnect')
            return {'features':[{'attributes':{'objectid':oid,'lat_dd':10,'long_dd':10,'cc_ft':'TST'}}]}
        with tempfile.TemporaryDirectory() as directory,patch.object(NGA,'request',side_effect=request):
            folder = Path(directory)
            NGA.run(config,{'id':'hydrographic','layer':1},None,folder)
            self.assertEqual(2,json.loads((folder/'records.source.json').read_text())['rows'])
            self.assertEqual({1:1,3:2},attempts)

    def test_only_bounded_regional_queries_may_be_empty(self):
        config = {'service':'https://example.invalid/MapServer','fields':['objectid','lat_dd','long_dd','cc_ft'],'pageSize':3000,'workers':1}
        metadata = {'fields':[{'name':name} for name in config['fields']],'advancedQueryCapabilities':{'supportsOrderBy':True}}
        with tempfile.TemporaryDirectory() as directory,patch.object(NGA,'request',side_effect=[metadata,{'objectIds':[]},{'count':0},{'count':0}]):
            folder = Path(directory)
            NGA.run(config,{'id':'hydrographic','layer':1},{'id':'washington','processingBounds':[-78,38,-76,40]},folder)
            self.assertEqual(0,json.loads((folder/'records.source.json').read_text())['rows'])
            self.assertEqual(1,len((folder/'records.tsv').read_text().splitlines()))
        with tempfile.TemporaryDirectory() as directory,patch.object(NGA,'request',side_effect=[metadata,{'objectIds':[]}]):
            with self.assertRaisesRegex(ValueError,'Empty/duplicate'):
                NGA.run(config,{'id':'hydrographic','layer':1},None,Path(directory))

    def test_pages_resume_and_repair_corrupt_bytes(self):
        response = {"features":[{"attributes":{"objectid":1}},{"attributes":{"objectid":3}}]}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)/"page.json.gz"
            with patch.object(NGA,"request",return_value=response) as request:
                self.assertEqual(2,NGA.page(path,"https://example.invalid/query",{},[1,3],["objectid"]))
                self.assertEqual(1,request.call_count)
                self.assertEqual(2,NGA.page(path,"https://example.invalid/query",{},[1,3],["objectid"]))
                self.assertEqual(1,request.call_count)
                path.write_bytes(b"corrupted")
                self.assertEqual(2,NGA.page(path,"https://example.invalid/query",{},[1,3],["objectid"]))
                self.assertEqual(2,request.call_count)
                with gzip.open(path,"rt",encoding="utf-8") as stream:
                    self.assertEqual(response,json.load(stream))

    def test_missing_duplicate_or_truncated_membership_never_becomes_complete(self):
        for ids, exceeded in (([1],False),([1,1],False),([1,3],True),([3,1],False)):
            with self.subTest(ids=ids,exceeded=exceeded),tempfile.TemporaryDirectory() as directory:
                path = Path(directory)/"page.json.gz"
                value = {"features":[{"attributes":{"objectid":oid}} for oid in ids],"exceededTransferLimit":exceeded}
                with patch.object(NGA,"request",return_value=value):
                    with self.assertRaises(ValueError):
                        NGA.page(path,"https://example.invalid/query",{},[1,3],["objectid"])
                self.assertFalse(path.exists())
                self.assertFalse(Path(str(path)+'.source.json').exists())


if __name__ == '__main__':
    unittest.main()
