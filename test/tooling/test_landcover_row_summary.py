"""Large original SQL controls must stream and fail closed at reviewed budgets."""
import importlib.util
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('row_summary',ROOT/'scripts/wsl/landcover-row-summary.py');summary=importlib.util.module_from_spec(spec);spec.loader.exec_module(summary)

class Cursor:
    def __init__(self,rows):self.rows=rows
    def __enter__(self):return self
    def __exit__(self,*args):pass
    def execute(self,query):self.query=query
    def __iter__(self):return iter(self.rows)

class Connection:
    def __init__(self,hex_value='4962c183'):
        self.base=('grass',None,None,None,13,928856.2,hex_value,4326,True,False,'ST_MultiPolygon',5,'010203')
    def cursor(self,name):return Cursor([self.base] if name.endswith('polygon') else [(7,'Real label',*self.base)])

class LandcoverSummaryTest(unittest.TestCase):
    def test_every_row_is_hashed_with_exact_float4_bits_and_no_geometry_payload_retained(self):
        called=[];limits={'rowBytes':1024,'captureRows':2,'captureBytes':2048}
        result=summary.capture(Connection(),lambda:called.append(True),limits)
        self.assertEqual(2,result['rows']);self.assertEqual(2,len(called));self.assertEqual(16,result['serverCursorBatchRows'])
        self.assertEqual({'13':1},result['layers']['landcover_polygon']['byZoom'])
        changed=summary.capture(Connection('4962c184'),lambda:None,limits)
        self.assertNotEqual(result['layers']['landcover_polygon']['orderedRowsSha256'],changed['layers']['landcover_polygon']['orderedRowsSha256'])
        self.assertNotIn('ewkbHex',str(result));self.assertFalse(result['allRowsCapturedInReceipt'])
        for field,value in [('rowBytes',8),('captureRows',1),('captureBytes',8)]:
            with self.assertRaisesRegex(ValueError,'bounded'):summary.capture(Connection(),lambda:None,dict(limits,**{field:value}))
