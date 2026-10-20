import test from 'node:test';
import assert from 'node:assert/strict';
import { assertCandidateStatus } from '../../scripts/lib/candidate-status.mjs';
test('comparison accepts only a recorded successful development build',()=>{
  assert.equal(assertCandidateStatus({status:'partial-development',processingFailures:0}).processingFailures,0);
  for(const manifest of [null,{}, {status:'rejected-processing-failures',processingFailures:3},{status:'partial-development',processingFailures:1},{status:'partial-development',processingFailures:'0'}]) assert.throws(()=>assertCandidateStatus(manifest));
});
