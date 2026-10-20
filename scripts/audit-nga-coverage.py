"""Record geographic coverage independently from ZIP/CSV integrity checks."""
import json
from datetime import datetime, timezone
from pathlib import Path
import duckdb

ROOT = Path(__file__).resolve().parents[1]
con = duckdb.connect()
results = []
for family in ('administrative_regions','hydrographic','populated_places'):
    state = json.loads((ROOT/'test-data/prepared/auxiliary'/('nga_geonames_'+family)/'prepared.json').read_text(encoding='utf-8-sig'))
    source = ROOT/state['validations'][0]['path']
    rows = con.execute("SELECT cc_ft,count(*) FROM read_csv(?,delim='\t',header=true,all_varchar=true,nullstr='') GROUP BY cc_ft ORDER BY count(*) DESC",[str(source)]).fetchall()
    counts = dict(rows)
    missing = [code for code in ('SWE','NLD','JPN') if not any(code in (key or '').split(',') for key in counts)]
    snapshot = ROOT/'test-data/auxiliary/nga-rest/global'/family/'snapshot.json'
    remote = json.loads(snapshot.read_text(encoding='utf-8')) if snapshot.exists() else None
    results.append({'family':family,'originalRows':sum(counts.values()),'originalCountryGroupCount':len(counts),'missingRegressionCountries':missing,'originalTopCountries':rows[:15],'restSnapshotRows':remote['count'] if remote else None,'status':'incomplete-geographic-coverage' if missing else 'needs-global-coverage-review'})
report = {'checkedUtc':datetime.now(timezone.utc).isoformat(),'publisherDocumentation':'https://geonames.nga.mil/geonames/GNSData/','results':results,'note':'The original catalog files remain byte-identical. Their structural preparation is complete, but geographic source acceptance failed. The REST acquisition is tracked separately and must finish/count-verify before global use.'}
destination = ROOT/'test-output/research/nga-coverage-audit.json'
destination.parent.mkdir(parents=True,exist_ok=True)
destination.write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
print(json.dumps(report,indent=2))
