# Same-snapshot country member completion

24 October 2026. The first Sweden smart extraction was rejected because retained river relation **8411603** lacked **72 required main-stream ways**. Its bytes and failed audit remain untouched. The fresh repaired input is now published and verified; see [country source operations](country-input-operations.md) and [evidence](evidence/sweden-member-completion-20261024.json).

## Why smart extraction needed another step

The native regression reproduces this exact class of gap: an in-region tributary retains its parent waterway relation, although that parent's own main-stream ways are outside the processing box. `types=multipolygon,boundary,waterway` does not establish arbitrary transitive completeness. The original pipeline correctly rejected this input at its member audit.

The diagnostic recovered only the missing ways and their referenced nodes from the **identical frozen planet**. It verified the retained relation's original version, tags and member list before recovery. Actual supplement: **72 ways / 7,607 nodes / 78,591 bytes**, SHA `04167b20c1ed8ff223470aab6d8f6312c8b46104fd8c14f2a4625a414283393c`. Its native node check and private memory job pass. Recovery took **1,148.34 seconds** with literal kernel job-memory peak **1,523,257,344 bytes**; that counter is committed memory, not resident RAM. No OSM source refresh or dropped relation was used.

[Osmium merge](https://docs.osmcode.org/osmium/latest/osmium-merge.html) requires sorted same-snapshot input. Same-ID/version objects with conflicting content are unsafe. The new completion workflow therefore verifies every overlapping supplement node's metadata, tags and integer coordinates against the preserved base; also verifies way references/tags, the exact requested-way inventory and required referenced nodes. **21 nodes overlap identically**, with zero existing ways incorrectly declared missing. Duplicate, conflicting, oversized or unexpected supplement objects reject before merge.

## Reproduce and inspect

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-CountryCompletion.ps1
Get-Content test-data/download-logs/country-completion-sweden-validation-v1-run.json
Get-Content test-output/extraction/sweden-publish-v2/native-run.json
Get-Content test-data/extracts/sweden-processing-v2.osm.pbf.source.json
```

The launcher runs `scripts/complete-country-members.py` with the original recipe, preserved rejected work and completed recovery work. Native stages are **base file information → bounded merge-input check → merge → node references → required-member audit → merged file information**. Each stage uses a private **8-GiB aggregate committed-memory job**, a combined six-hour deadline, an **8-GiB host available-memory guard**, **16-GiB output / 24-GiB work / 4-GiB context** budgets and **64+80 GiB free/concurrent-job reservations**. This is source preparation, not a 24-GiB Java generation stage.

The publisher checks both the original successful extraction command/config and the successful diagnostic command/resource receipt. It verifies all original evidence hashes, frozen recipe/outline, parent fingerprint, supplement bytes and helper/runtime pins. Input sizes/mtimes are guarded in flight and content hashes rechecked before publication. It does not overwrite the rejected original, its failed reports or the planet.

The merge added **7,586 new nodes and 72 ways**, leaving relation count unchanged. Native full file scans confirm ordered single-version inputs/output and exact object-count conservation. All nodes and all schema-required area/river members then pass. This verifies native execution, input identity, overlap and counts plus complete required-member audits; it is not an independent per-object comparison of all 328 million original nodes. The tiny native control independently compares the entire resulting object union.

## Published Sweden input

`test-data/extracts/sweden-processing-v2.osm.pbf`:

- **2,802,062,483 bytes**, SHA-256 `312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`.
- **328,651,611 nodes / 29,842,927 ways / 872,436 relations**.
- Zero missing node references; **zero missing required mapped-area members / zero missing required river members**.
- Six missing references remain in **unmapped/ignored area relations**, explicitly reported. This is not a claim that every retained OSM relation type is complete.
- Processing/comparison bounds and the frozen country outline remain unchanged. Complete source objects reach far outside the processing rectangle: the data envelope spans `-180,-60,180,83.875172`. That envelope does not mean global feature coverage or global dissolve/rank/containment closure.

The final `.source.json`, `.area-check.json` and `.river-check.json` bind this exact output SHA. The source manifest records parent planet identity, recovery chain, bounded resource receipts, exact object inventory/conservation, all completed stage artifacts and the explicit finite-context limitation. Cache verification of the real output passes without changing bytes. Full-country layer generation and visual acceptance are still open.

## Stop and recovery rules

Revalidate PID identity before stopping a live run; native records and handles supersede historical counts. A successful native merge writes `merge.complete.json`, binding its SHA and evidence to the complete signature. An identical rerun verifies/reuses this checkpoint and repeats post-merge checks. Interrupted or failed native merge output without that checkpoint is rejected; preserve it and select fresh work/output paths.

Every attempt has separate logs/resource receipts, so resumed JSON scans cannot append multiple documents into one supposed report. Final publication writes a pending receipt, renames the verified data, restores checked sidecars and publishes the final manifest. An identical rerun can repair the narrow rename/sidecar boundary. Changed signed capacity/memory settings, helpers/source/request, changed staging bytes or altered evidence reject. Do not delete evidence to make an incompatible run appear fresh.

## Test evidence and next steps

The full **81-test Python suite passes** (`test-output/country-completion-preflight-v3/python-suite.log`). New native tests run the actual initial smart extractor, reproduce rejection for the retained parent river, recover outside ways/nodes with raw tags, and compare the whole tiny merged object set to the original input. They also verify conflicting same-ID/version node rejection, exact overlap, expected counts, cache reuse, changed-budget rejection without archive mutation, final publication recovery and reuse of an interrupted merged checkpoint with separate attempt logs.

Use this completed input for new source preparation and emitting runs. Fresh filtered dam targets and a matching dam index now pass their audits and actual read-only consumer; old global dam receipts have different source/profile identities. The two Sweden cemetery layers also pass data QA from complete global context. Next implement the full supported core-family generation/assembly path and complete the [59-layer Sweden checklist](sweden-layer-validation.md), exact controls and five-style review. The [US source branches](us-regression-and-large-area-verification.md), Europe and planet gates remain required.
