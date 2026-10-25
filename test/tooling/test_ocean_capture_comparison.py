import gzip
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('ocean_capture_comparison',ROOT/'scripts/compare-ocean-source-captures.py')
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class OceanCaptureComparisonTest(unittest.TestCase):
    def test_source_identity_keeps_full_width_string_and_tile(self):
        row = {'xyz':[11,1092,520],'source':'ocean','sourceLayer':'water_polygons',
               'sourceId':'18446744073709551615','featureId':'0',
               'requestedPrecisionScale':16,'stage':'render'}
        self.assertEqual('18446744073709551615',MODULE.source_key(row)[3])
        row['sourceId'] = 18446744073709551615
        with self.assertRaisesRegex(ValueError,'string carrier'):
            MODULE.source_key(row)

    def test_source_frame_digest_rejects_changed_wkb(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); raw = b'captured WKB bytes'
            frame = root/'frame.wkb.gz'; frame.write_bytes(gzip.compress(raw))
            snapshot = {'vertices':5,'bytes':len(raw),'sha256':hashlib.sha256(raw).hexdigest(),'path':str(frame)}
            row = {'xyz':[6,34,19],'source':'ocean','sourceLayer':'water_polygons','sourceId':'123',
                   'featureId':'0','requestedPrecisionScale':16,'stage':'render',
                   'pre':snapshot,'post':dict(snapshot),'inputAfterSha256':snapshot['sha256']}
            metadata = root/'call.json'; metadata.write_text(json.dumps(row),encoding='utf-8')
            self.assertEqual('123',MODULE.checked_source(metadata)[0][3])
            frame.write_bytes(gzip.compress(b'changed frame bytes'))
            with self.assertRaisesRegex(ValueError,'digest/length'):
                MODULE.checked_source(metadata)

    def test_layer_wire_carrier_change_is_not_geometry_equality(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary); a = root/'a.json.gz'; b = root/'b.json.gz'
            feature = {'idSignedDecimal':'0','idUnsignedDecimal':'0','scale':0,'geometryType':'POLYGON',
                       'commands':[9,0,0,26,2,0,0,2,1,1,15],'tags':{'value':1},
                       'tagCarriers':{'value':'java.lang.Integer'}}
            a.write_bytes(gzip.compress(json.dumps({'features':[feature]}).encode()))
            feature['tagCarriers']['value'] = 'java.lang.Long'
            b.write_bytes(gzip.compress(json.dumps({'features':[feature]}).encode()))
            result = MODULE.compare_layer((a,b,[5,17,9],'post'))
            self.assertFalse(result['exactAttributesAndCarriers'])
            self.assertFalse(result['exactSequence'])


if __name__ == '__main__':
    unittest.main()
