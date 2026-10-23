import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {spawnSync} from 'node:child_process';
import {DatabaseSync} from 'node:sqlite';
import {generatedPath} from '../../scripts/lib/output-path.mjs';

test('fixed-window comparison includes reference-only coordinates and rejects different inputs',()=>{
  const root=fs.mkdtempSync(generatedPath('test-output/layer-window-test-'));
  try {
    const name=Buffer.from('utility_point');
    const layer=Buffer.concat([Buffer.from([10,name.length]),name,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,128,1,120,2])]);
    const tile=Buffer.concat([Buffer.from([26,layer.length]),layer]);
    const files={};
    for(const side of ['reference','baseline','candidate']){
      files[side]=path.join(root,side+'.mbtiles');const db=new DatabaseSync(files[side]);
      db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID');
      if(side==='reference')db.prepare('INSERT INTO tiles VALUES(13,4096,4095,?)').run(tile);
      db.close();
    }
    const build={status:'partial-development',processingFailures:0,sdkGeometryFailureCount:0,osmSourceSha256:'a'.repeat(64),profileArtifactSha256:'b'.repeat(64),tagCompatibility:'reference-2026-09',nodeCoordinates:'imposm'};
    for(const side of ['baseline','candidate'])fs.writeFileSync(files[side]+'.build.json',JSON.stringify(build));
    const run=output=>spawnSync(process.execPath,['--disable-warning=ExperimentalWarning','scripts/compare-layer-window.mjs',...Object.entries(files).flatMap(([key,value])=>['--'+key,value]),'--layers','utility_point','--bounds','0,-0.01,0.01,0','--minzoom','13','--maxzoom','13','--output',output],{encoding:'utf8',timeout:15000});
    const output=path.join(root,'report.json'),result=run(output);assert.equal(result.status,0,result.stderr);
    const report=JSON.parse(fs.readFileSync(output));assert.equal(report.levels[0].coordinates,1);assert.equal(report.levels[0].referenceOnlyCoordinates,1);
    for(const side of ['baseline','candidate']){assert.equal(report.levels[0].layers.utility_point[side].unmatchedReference,1);assert.equal(report.levels[0].layers.utility_point[side].candidateFeatures,0);}
    fs.writeFileSync(files.candidate+'.build.json',JSON.stringify({...build,osmSourceSha256:'c'.repeat(64)}));
    const rejected=path.join(root,'rejected.json');assert.equal(run(rejected).status,1);assert.equal(fs.existsSync(rejected),false);
  } finally {
    // generatedPath resolves and confines this freshly created fixture directory.
    fs.rmSync(generatedPath(root),{recursive:true,force:true});
  }
});
