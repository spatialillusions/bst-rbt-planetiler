import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';
import { generatedPath,repositoryRoot } from '../../scripts/lib/output-path.mjs';

test('stratified cemetery comparison samples deterministically across all five zooms and excludes other layers',()=>{
  const root=fs.mkdtempSync(generatedPath(path.join(repositoryRoot,'test-output/cemetery-strata-test-')));
  try {
    const name=Buffer.from('cemetery_label'),layer=Buffer.concat([Buffer.from([10,name.length]),name,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,128,1,120,2])]);
    const tile=Buffer.concat([Buffer.from([26,layer.length]),layer]);
    const archive=path.join(root,'fixture.mbtiles'),db=new DatabaseSync(archive);
    db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID');
    db.prepare('INSERT INTO tiles VALUES(?,?,?,?)').run(13,4096,4095,tile);db.close();
    const outputs=[];
    for(let i=0;i<2;i++) {
      const output=path.join(root,'report'+i+'.json');
      execFileSync(process.execPath,['scripts/compare-cemetery-strata.mjs','--candidate',archive,'--reference',archive,'--output',output],{cwd:repositoryRoot,stdio:'pipe'});
      outputs.push(JSON.parse(fs.readFileSync(output,'utf8')));
    }
    assert.deepEqual(outputs[0],outputs[1]);const report=outputs[0];
    assert.equal(report.occupiedGridCells,1);assert.equal(report.candidateZ13TilesScanned,1);assert.equal(report.status,'diagnostic-complete');assert.equal(report.parityAccepted,false);
    assert.deepEqual(report.cases.filter(c=>c.id==='grid-6,3').map(c=>c.xyz[0]),[9,10,11,12,13]);
    assert.equal(report.summary.cemetery_label.equivalentPaths,1);assert.equal(report.summary.cemetery_polygon.candidate,0);
    const frozen=path.join(root,'frozen.json');
    execFileSync(process.execPath,['scripts/compare-cemetery-strata.mjs','--candidate',archive,'--reference',archive,'--selection-from',path.join(root,'report0.json'),'--output',frozen],{cwd:repositoryRoot,stdio:'pipe'});
    const fixed=JSON.parse(fs.readFileSync(frozen,'utf8'));assert.deepEqual(fixed.cases,report.cases);assert.deepEqual(fixed.summary,report.summary);assert.match(fixed.selectionSource.sha256,/^[0-9a-f]{64}$/);
  } finally {fs.rmSync(generatedPath(root),{recursive:true,force:true});}
});
