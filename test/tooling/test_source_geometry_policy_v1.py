"""Reject incomplete, contradictory or changed omission evidence at publication."""
import copy,hashlib,json,sys,tempfile,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'scripts'))
from lib.source_geometry_policy_v1 import verify

class SourcePolicyTests(unittest.TestCase):
    def test_explicit_non_osm_source_requires_no_osm_journal(self):
        build = dict(
            failureExamples=[],
            sourceGeometryPolicy={'policy': 'repair', 'osmAuditRequired': False},
            osmPbfSourceRead=False,
            partialSourceGeometryAudit=[],
        )
        self.assertIsNone(verify(build, 'absent.mbtiles', 'a' * 64, 'b' * 64))

    def test_non_osm_policy_rejects_contradictory_or_incomplete_evidence(self):
        original = dict(
            failureExamples=[],
            sourceGeometryPolicy={'policy': 'repair', 'osmAuditRequired': False},
            osmPbfSourceRead=False,
            partialSourceGeometryAudit=[],
        )
        changes = [
            ('osmPbfSourceRead', True),
            ('osmPbfSourceRead', None),
            ('osmPbfSourceRead', 0),
            ('partialSourceGeometryAudit', [{'id': 1}]),
            ('partialSourceGeometryAudit', None),
            ('failureExamples', ['failure']),
            ('sourceGeometryPolicy', {'policy': 'repair', 'osmAuditRequired': False, 'extra': True}),
            ('sourceGeometryPolicy', {'policy': 'repair', 'osmAuditRequired': True}),
        ]
        for key, value in changes:
            with self.subTest(key=key, value=value):
                build = copy.deepcopy(original)
                build[key] = value
                with self.assertRaises(ValueError):
                    verify(build, 'absent.mbtiles', 'a' * 64, 'b' * 64)

    def fixture(self):
        temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup);root=Path(temp.name).resolve();archive=root/'output.mbtiles'
        rows=[dict(kind='unusable-polygon',source='osm',type='relation',id=11,reason='osm_source_polygon_unusable',referencesComplete=True),dict(kind='retained-partial',source='osm',type='relation',id=12,unclosedRings=2,closedRings=1)]
        raw=''.join(json.dumps(r)+'\n' for r in rows).encode();journal=Path(str(archive)+'.source-geometry.jsonl');journal.write_bytes(raw)
        summary=Path(str(archive)+'.source-geometry.json')
        policy=dict(formatVersion=1,policy='repair',algorithm='complete-source-imposm-recovery-v1',sourceStageStatus='complete-source-stage',sourceStageSealed=True,failure=None,provenance=dict(inputSha256='a'*64,profileIdentity='b'*64,inputBytes=100),maximumUnusablePolygons=10,maximumPartialPolygons=10,maximumJournalBytes=1024**2,unusablePolygonCount=1,partialPolygonCount=1,journalBytes=len(raw),journal=str(journal),summary=str(summary),journalSha256=hashlib.sha256(raw).hexdigest(),classifiedSdkLosses={'feature_polygon_osm_source_polygon_unusable':1})
        partial=dict(source='osm',type='relation',id=12,unclosedRings=2,closedRings=1,handledByPolicy=True,reviewed=False)
        build=dict(failureExamples=[],sourceGeometryPolicy=policy,partialSourceGeometryAudit=[partial],diagnosedSourceGeometryFailures=[],geometryDiagnostics={'feature_polygon_osm_source_polygon_unusable':1},sdkGeometryFailures={},sdkGeometryFailureCount=0)
        summary.write_text(json.dumps(dict(policy,status='complete-source-stage',processingFailures=0,unexpectedSdkLosses={},unclassifiedPartialCount=0)))
        return archive,build,journal,summary
    def test_accepts_conserved_typed_outcomes(self):
        archive,build,_,_=self.fixture();result=verify(build,archive,'a'*64,'b'*64)
        self.assertEqual((1,1),(result['unusable_polygons'],result['partial_polygons']))
    def test_changed_truncated_or_duplicated_journal_is_rejected(self):
        for mutate in (lambda x:x[:-1],lambda x:x+x.splitlines(keepends=True)[0],lambda x:x.replace(b'11',b'13')):
            with self.subTest(mutation=mutate):
                archive,build,journal,_=self.fixture();journal.write_bytes(mutate(journal.read_bytes()))
                with self.assertRaises(ValueError):verify(build,archive,'a'*64,'b'*64)
    def test_unexpected_losses_and_identity_drift_are_fatal(self):
        for key,value in [('processingFailures',1),('unexpectedSdkLosses',{'feature_polygon_unknown':1}),('unclassifiedPartialCount',1)]:
            archive,build,_,summary=self.fixture();data=json.loads(summary.read_text());data[key]=value;summary.write_text(json.dumps(data))
            with self.assertRaises(ValueError):verify(build,archive,'a'*64,'b'*64)
        archive,build,_,_=self.fixture();build['geometryDiagnostics']['feature_polygon_unknown']=1
        with self.assertRaises(ValueError):verify(build,archive,'a'*64,'b'*64)
        with self.assertRaises(ValueError):verify(build,archive,'c'*64,'b'*64)
    def test_legacy_id_review_cannot_replace_general_evidence(self):
        archive,build,_,_=self.fixture();build['partialSourceGeometryAudit'][0]['handledByPolicy']=False
        with self.assertRaises(ValueError):verify(build,archive,'a'*64,'b'*64)
        archive,build,_,_=self.fixture();build['diagnosedSourceGeometryFailures']=[{'id':11}]
        with self.assertRaises(ValueError):verify(build,archive,'a'*64,'b'*64)

if __name__=='__main__':unittest.main()
