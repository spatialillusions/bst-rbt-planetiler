import hashlib
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib.family_proofs_v4 import inspect_family

def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()
def write(path,value):Path(path).write_text(json.dumps(value),encoding='utf-8')

class FamilyProofTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.root=Path(self.temp.name);self.contract='a'*64;self.credits='b'*64
        self.archive=self.root/'family.mbtiles';self.profile=self.root/'frozen-profile.jar';self.profile.write_bytes(b'frozen test artifact');self.profile_sha=sha(self.profile)
    def tearDown(self):self.temp.cleanup()
    def database(self,layers,owned=False):
        with closing(sqlite3.connect(self.archive)) as connection,connection:
            connection.execute('CREATE TABLE metadata(name TEXT,value TEXT)')
            metadata={'format':'pbf','json':json.dumps({'vector_layers':[{'id':name} for name in layers]})}
            if owned:metadata['rbt:assembly']='unique-tile-ownership'
            connection.executemany('INSERT INTO metadata VALUES(?,?)',metadata.items())
            if owned:connection.execute('CREATE TABLE _rbt_shards(tiles INTEGER,evidence TEXT)')
    def build(self,layers):
        return {'status':'partial-development','processingFailures':0,'sdkGeometryFailureCount':0,'profileArtifactSha256':self.profile_sha,'contractSha256':self.contract,'enabledLayers':layers,'sourceCreditsSha256':self.credits,'osmParentSourceSha256':'c'*64,'osmSourceSha256':'d'*64}
    def artifact(self,name,value):
        path=self.root/name;write(path,value);return {'path':str(path),'sha256':sha(path)}
    def family(self,name='cemeteries'):
        layers={'cemeteries':['cemetery_polygon','cemetery_label'],'landcover':['landcover_polygon','landcover_label']}[name];self.database(layers)
        build=self.build(layers);build['profileArtifactPath']=str(self.profile)
        evidence=[self.artifact('family.mbtiles.build.json',build),self.artifact('archive.validation.json',{'status':'pass','errors':0,'archiveBytes':self.archive.stat().st_size,'tiles':1,'layers':{layers[0]:2}}),self.artifact('metrics.json',{'exitCode':0}),{'path':str(self.profile),'sha256':self.profile_sha}]
        selection={'completeLayers':layers,'contextScope':'complete-parent-input'}
        source=self.root/'subset.osm.pbf'
        evidence.append(self.artifact('subset.osm.pbf.source.json',{'status':'complete','sha256':'d'*64,'parentSourceSha256':'c'*64,'sourceSelection':selection}))
        self.state={'status':'validated-family-development','family':name,'sourceSelection':selection,'parentSourceSha256':'c'*64,'signature':{'sourceSha256':'d'*64,'input':str(source)},'artifacts':evidence,'outputBytes':self.archive.stat().st_size,'outputSha256':sha(self.archive)}
        self.receipt=Path(str(self.archive)+'.family.json');write(self.receipt,self.state)
    def owned(self):
        self.database(['building_polygon'],owned=True)
        evidence=[self.artifact('owner.mbtiles.build.json',self.build(['building_polygon'])),self.artifact('owner.validation.json',{'status':'pass','errors':0,'tiles':2}),self.artifact('metrics.json',{'exitCode':0})]
        with closing(sqlite3.connect(self.archive)) as connection,connection:connection.execute('INSERT INTO _rbt_shards VALUES(?,?)',(1,json.dumps({'profileArtifactSha256':self.profile_sha,'artifacts':evidence})))
        report=self.artifact('assembled.validation.json',{'status':'pass','errors':0,'archiveBytes':self.archive.stat().st_size,'tiles':1,'layers':{'building_polygon':2}})
        source=self.artifact('sources.json',{})
        self.state={'status':'partial-development','processingFailures':0,'profileArtifactSha256':self.profile_sha,'ownership':{'owners':1,'tiles':1},'signature':{'pins':{str(self.root/'config/layer-contract.json'):self.contract,str(self.root/'config/source-credits.json'):self.credits,str(self.profile):self.profile_sha}},'validationReport':report['path'],'validationReportSha256':report['sha256'],'sourceManifest':source['path'],'sourceManifestSha256':source['sha256'],'outputBytes':self.archive.stat().st_size,'outputSha256':sha(self.archive)}
        (self.root/'config').mkdir();(self.root/'config/layer-contract.json').write_bytes(b'contract');(self.root/'config/source-credits.json').write_bytes(b'credits')
        self.contract=sha(self.root/'config/layer-contract.json');self.credits=sha(self.root/'config/source-credits.json')
        pins=self.state['signature']['pins'];pins[str(self.root/'config/layer-contract.json')]=self.contract;pins[str(self.root/'config/source-credits.json')]=self.credits
        build=self.build(['building_polygon']);write(evidence[0]['path'],build);evidence[0]['sha256']=sha(evidence[0]['path'])
        with closing(sqlite3.connect(self.archive)) as connection,connection:connection.execute('UPDATE _rbt_shards SET evidence=?',(json.dumps({'profileArtifactSha256':self.profile_sha,'artifacts':evidence}),))
        self.state['outputSha256']=sha(self.archive)
        self.receipt=Path(str(self.archive)+'.build.json');write(self.receipt,self.state)
    def inspect(self):return inspect_family(self.archive,sha,self.contract,self.credits)
    def test_complete_family_and_durable_profile_copy_are_accepted(self):
        self.family();self.assertEqual(set(self.inspect()['layers']),{'cemetery_polygon','cemetery_label'})
    def test_complete_landcover_is_accepted_but_cannot_claim_a_different_family(self):
        self.family('landcover');self.assertEqual(set(self.inspect()['layers']),{'landcover_polygon','landcover_label'})
        self.state['family']='cemeteries';write(self.receipt,self.state)
        with self.assertRaisesRegex(ValueError,'Unsupported/incomplete'):self.inspect()
    def test_changed_evidence_is_rejected(self):
        self.family();write(self.root/'metrics.json',{'exitCode':1})
        with self.assertRaisesRegex(ValueError,'Evidence SHA'):self.inspect()
    def test_missing_sdk_loss_counter_is_rejected_even_with_updated_hash(self):
        self.family();path=self.root/'family.mbtiles.build.json';build=json.loads(path.read_text());del build['sdkGeometryFailureCount'];write(path,build)
        self.state['artifacts'][0]['sha256']=sha(path);write(self.receipt,self.state)
        with self.assertRaisesRegex(ValueError,'loss counters'):self.inspect()
    def test_changed_archive_and_legacy_unreceipted_build_are_rejected(self):
        self.family();self.state['outputSha256']='0'*64;write(self.receipt,self.state)
        with self.assertRaisesRegex(ValueError,'archive identity'):self.inspect()
        self.receipt.unlink()
        with self.assertRaisesRegex(ValueError,'complete owned'):self.inspect()
    def test_owned_assembly_accepts_halo_qa_and_checks_all_owner_evidence(self):
        self.owned();self.assertEqual(self.inspect()['layers'],['building_polygon'])
        write(self.root/'metrics.json',{'exitCode':9})
        with self.assertRaisesRegex(ValueError,'Evidence SHA'):self.inspect()
    def test_incomplete_owned_assembly_is_rejected(self):
        self.owned();self.state['ownership']['owners']=2;write(self.receipt,self.state)
        with self.assertRaisesRegex(ValueError,'owner totals'):self.inspect()

if __name__=='__main__':unittest.main()
