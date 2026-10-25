import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib import mmap_registry_v1 as registry

TOKEN='a'*32
BIRTH=registry.EPOCH_FILETIME+123456789*10000


class MmapRegistryV1Test(unittest.TestCase):
    def document(self):
        return {'schema':'rbt-mmap-registry-v1','token':TOKEN,'pid':123,
            'processStartEpochMilli':'123456789','revision':'2','state':'active',
            'registeredViewCount':'1','retiredViewCount':'0',
            'maps':[{'group':'1','base':'65536','offset':'0','length':'65536','fileBytes':'131072','state':'active'}]}

    def decode(self,value):
        raw=value if type(value) is bytes else json.dumps(value).encode()
        return registry.decode(raw,directory=Path.cwd(),token=TOKEN,pid=123,creation_filetime=BIRTH)

    def test_valid_exact_decimal_fields_and_idle_final_state(self):
        result=self.decode(self.document())
        self.assertEqual((123,2,1,0,65536),(result.pid,result.revision,result.registered_views,result.retired_views,result.maps[0].base))
        value=self.document();value.update(maps=[],state='idle',retiredViewCount='1')
        self.assertEqual((),self.decode(value).maps)

    def test_exact_large_file_offsets_do_not_pass_through_floating_point(self):
        value=self.document();offset=2**53+65536
        value['maps'][0].update(offset=str(offset),fileBytes=str(offset+65536))
        self.assertEqual(offset,self.decode(value).maps[0].offset)

    def test_owner_schema_token_and_start_time_must_match(self):
        for changes in ({'schema':'other'},{'token':'b'*32},{'pid':124},{'pid':True},
                        {'processStartEpochMilli':'123456799'}):
            with self.subTest(changes=changes):
                with self.assertRaises(ValueError):self.decode({**self.document(),**changes})

    def test_wrong_failed_unknown_and_inconsistent_top_states_reject(self):
        for state in ('failed','retiring','idle',None):
            with self.assertRaises(ValueError):self.decode({**self.document(),'state':state})

    def test_unknown_missing_duplicate_json_fields_and_bad_utf8_reject(self):
        value=self.document();del value['schema']
        for document in (value,{**self.document(),'extra':1},b'{"schema":1,"schema":2}',b'\xff'):
            with self.assertRaises((ValueError,UnicodeError)):self.decode(document)

    def test_decimal_syntax_types_and_bounds_reject(self):
        for value in (True,1,1.0,None,'-1','01',' 1','1.0','1e3',str(2**63)):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):registry.decimal(value,'test')

    def test_map_geometry_state_unknown_fields_and_lifecycle_counts_reject(self):
        for changes in ({'base':'65537'},{'offset':'1'},{'length':'0'},
                        {'length':str(2**31)},{'fileBytes':'1'},{'state':'unknown'},{'extra':'bad'}):
            value=self.document();value['maps'][0].update(changes)
            with self.subTest(changes=changes):
                with self.assertRaises(ValueError):self.decode(value)
        for changes in ({'registeredViewCount':'0'},{'retiredViewCount':'2'},{'maps':{}}):
            with self.assertRaises(ValueError):self.decode({**self.document(),**changes})

    def test_duplicate_address_and_same_batch_overlapping_offsets_reject(self):
        for changes in ({},{'base':'196608'}):
            value=self.document();value['registeredViewCount']='2'
            value['maps'].append({**value['maps'][0],**changes})
            with self.assertRaises(ValueError):self.decode(value)

    def test_distinct_batches_can_map_same_file_offset(self):
        value=self.document();value['registeredViewCount']='2'
        value['maps'].append({**value['maps'][0],'base':'196608','group':'2'})
        self.assertEqual(2,len(self.decode(value).maps))

    def test_inconsistent_batch_file_sizes_and_virtual_overlap_reject(self):
        for changes in ({'base':'196608','offset':'65536','fileBytes':'196608'},
                        {'base':'65536','group':'2'}):
            value=self.document();value['registeredViewCount']='2'
            value['maps'].append({**value['maps'][0],**changes})
            with self.assertRaises(ValueError):self.decode(value)

    def test_byte_map_and_revision_limits_reject(self):
        with self.assertRaises(ValueError):self.decode(b' '*(registry.MAX_BYTES+1))
        value=self.document();value['maps']*=registry.MAX_MAPS+1
        with self.assertRaises(ValueError):self.decode(value)
        with self.assertRaises(ValueError):
            registry.decode(json.dumps(self.document()).encode(),directory=Path.cwd(),token=TOKEN,
                pid=123,creation_filetime=BIRTH,minimum_revision=3)

    def test_owned_arguments_are_not_registry_authority(self):
        raw=json.dumps(self.document()).encode()
        for changes in ({'token':'bad'},{'pid':True},{'creation_filetime':True},{'minimum_revision':True}):
            args=dict(directory=Path.cwd(),token=TOKEN,pid=123,creation_filetime=BIRTH,minimum_revision=1)
            args.update(changes)
            with self.assertRaises(ValueError):registry.decode(raw,**args)

    def setup_directory(self,root):
        root=Path(root);(root/'registry.json').write_text(json.dumps(self.document()),encoding='utf-8')
        return registry.read(root,token=TOKEN,pid=123,creation_filetime=BIRTH)

    def test_atomic_claim_publishes_exact_token_and_releases_owned_file(self):
        with tempfile.TemporaryDirectory() as temporary:
            snapshot=self.setup_directory(temporary)
            with registry.Claims(snapshot,{1}):
                self.assertEqual((TOKEN+'\n').encode(),(Path(temporary)/'1.lease').read_bytes())
            self.assertFalse((Path(temporary)/'1.lease').exists())

    def test_retiring_absent_and_invalid_groups_are_not_claimed(self):
        with tempfile.TemporaryDirectory() as temporary:
            snapshot=self.setup_directory(temporary)
            for groups in ([],{2},{True},[1,True],'1'):
                with self.assertRaises(ValueError):registry.Claims(snapshot,groups)
            value=self.document();value['maps'][0]['state']='retiring'
            (Path(temporary)/'registry.json').write_text(json.dumps(value))
            changed=registry.read(temporary,token=TOKEN,pid=123,creation_filetime=BIRTH)
            with self.assertRaises(ValueError):registry.Claims(changed,{1})

    def test_changed_revision_during_claim_removes_new_claim_and_rejects(self):
        with tempfile.TemporaryDirectory() as temporary:
            snapshot=self.setup_directory(temporary)
            value=self.document();value['revision']='3'
            (Path(temporary)/'registry.json').write_text(json.dumps(value))
            with self.assertRaisesRegex(ValueError,'changed'):registry.Claims(snapshot,{1})
            self.assertFalse((Path(temporary)/'1.lease').exists())

    def test_existing_or_replaced_claim_is_not_overwritten_or_deleted(self):
        with tempfile.TemporaryDirectory() as temporary:
            snapshot=self.setup_directory(temporary);path=Path(temporary)/'1.lease'
            path.write_bytes(b'other')
            with self.assertRaises(FileExistsError):registry.Claims(snapshot,{1})
            self.assertEqual(b'other',path.read_bytes());path.unlink()
            claims=registry.Claims(snapshot,{1});path.write_bytes(b'replaced')
            with self.assertRaises(ValueError):claims.close()
            self.assertEqual(b'replaced',path.read_bytes())

    def test_failure_marker_blocks_read_and_unchanged_check(self):
        with tempfile.TemporaryDirectory() as temporary:
            snapshot=self.setup_directory(temporary)
            (Path(temporary)/'failed.marker').write_text('failed')
            with self.assertRaises(ValueError):registry.unchanged(snapshot)


if __name__=='__main__':unittest.main()
