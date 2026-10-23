# Disjoint family archive assembly

23 October land-cover extension: the supported family gate now accepts the exact `landcover_label`/`landcover_polygon` pair with complete-parent source/publication proofs. [The real mixed-coverage control](landcover-family-operations.md) combines global cemetery v3 with the byte-verified Stockholm land-cover family: **926,546 tiles / 7,797,822 features / zero QA errors**, 445 combined tiles and 926,101 unchanged single-source blobs. All four layer payload hashes/counts are conserved. Output is 510,377,984 bytes, SHA `91af51f8c2248f7edbc3e019995982eddd2cfa0a0535238e29f29d61caa57363`. Land cover remains regional in this control; global emission/reference acceptance is open.

Latest control after [mapping/rank corrections](cemetery-reference-assessment.md): `cemeteries-stockholm-buildings-control-v4.mbtiles` uses global cemeteries v3 plus the same four-owner Stockholm building input. It passes full conservation/QA with **925,148 tiles / 7,624,119 features / zero errors**, nine combined tiles and 925,139 unchanged blobs. Output is 496,050,176 bytes, SHA `bc137a3b416ecfa9c97fa6a43c9385c2396657d9c1f38f6999e5a8385fdcd626`. Work is `test-output/family-assemblies/cemeteries-stockholm-control-v4`. Earlier v2/v3 controls below remain valid historical assembly evidence; use v4 for the latest source semantics. Its cemetery/building profile SHAs differ, as permitted by the common contract/provenance checks.

This implements the assembly work in P6-04/P9 without changing the phase exit gates. Read [independent cemetery operations](independent-family-operations.md) and [owned building operations](building-ownership-operations.md) first. Family generation preserves its complete source context; assembly combines the resulting **different layer names**. It does not perform spatial source partitioning, rank recalculation, geometry unions, or feature merging within a layer.

## Implemented behavior

The supported entry point is [merge-independent-families.py](../scripts/merge-independent-families.py). It accepts 2–64 validated, disjoint input archives. Current accepted publications are:

- Complete independent cemetery or land-cover family archives with `.family.json` receipts, the exact supported layer pair, zero processing/SDK losses, source-context receipts, frozen profile evidence, successful metrics and complete archive QA.
- Complete owned-building assemblies with `.build.json` receipts, all ownership cells committed, complete assembly QA and every owner's durable build/metrics/QA evidence. Owner generation may include halo tiles; only its owned coordinates enter the assembly. Each owner must have an explicit zero SDK loss counter.

Legacy ordinary candidates without these proofs are rejected. Each source archive is opened read-only. Full archive and evidence SHA checks run before and after assembly. Source profiles may differ, but all sources must use the current layer contract/source credits and the required MVT extent (4096 through z12, 16384 at z13). Each family's frozen profile SHA remains in the final receipt.

The internal [wire stage](../scripts/lib/archive-layer-merge.mjs) streams indexed coordinates in zoom/x/TMS-y order. It refuses an SQLite temporary sort, duplicate source coordinates, layer ownership shared across archives, undeclared layers, contours and unsupported/truncated containers. It bounds compressed/decompressed tiles and combined uncompressed tile messages at 128 MiB. SQLite has a hard page-count output ceiling; the manager also guards free space, output and work-directory budgets once per second.

An isolated tile retains its original complete compressed blob. Overlapping tiles get a new gzip container with the original complete MVT `Layer` messages. Feature IDs, geometry commands, dictionaries, property wire types and feature order remain byte-identical inside each layer. Layer names are sorted in combined tiles. The merger then reads back every stored tile and compares coordinate-framed SHA-256 streams for every complete layer payload, plus tile/feature counts. This detects dropped, changed or misplaced payloads. A separate Java `ValidateArchive` scan checks all decoded geometry/schema/extent data before publication.

Metadata contains the union of layer declarations, source credits and outer coverage bounds. **Outer bounds describe the union, not coverage shared by every family.** `rbt:family_coverage` preserves each family's individual bounds, zooms and context scope. The final `.merge.json` keeps input archive hashes, proof hashes, profiles, validator/implementation pins and all validation artifacts. Its status is `validated-family-assembly-development`, with `parityAccepted: false`.

## Run and verify

From the repository root, after building the profile, use a fresh output/work pair:

```powershell
& .tools/geo/python.exe scripts/merge-independent-families.py `
  --input test-output/candidates/global-cemeteries.mbtiles `
  --input test-output/candidates/stockholm-owned-buildings-merge-input.mbtiles `
  --output test-output/candidates/cemeteries-stockholm-buildings-control-v2.mbtiles `
  --work-directory test-output/family-assemblies/cemeteries-stockholm-control-v2 `
  --maximum-output-gib 1 --maximum-scratch-gib 1 `
  --reserve-free-gib 64 --additional-reserved-gib 80
```

The example is a development control: cemetery coverage is global, while buildings cover only 18.08,59.26,18.11,59.29 at z11–13. It must not be presented as a complete global basemap. The additional 80 GiB reserve charges the concurrent global building job's possible 64 GiB output growth and 16 GiB scratch. Reassess concurrent workloads before changing this charge. Current output/work guards permit only paths under this checkout's `test-output`; adding a different volume requires deliberate path and per-volume capacity handling first.

Inspect these artifacts before using a result:

1. `progress.json` is `complete`, and the recorded native child has exited.
2. `wire.validation.json` is `pass`; `combinedTiles + copiedTiles == tiles`; each layer's feature count agrees with its source QA.
3. `archive.validation.json` is `pass` with zero errors and the expected tile/feature/layer totals.
4. The final `.merge.json` output size/SHA matches the archive, and all listed artifacts remain available with their recorded hashes.
5. `rbt:family_coverage` matches the intended scope before opening the archive with TileServer GL.

The manager freezes the validator JAR. It records and rechecks source, code/config and validator identities; changing them during a job rejects publication. A guard failure stops only the subprocess tree launched by that manager. A recorded historical PID alone is never permission to stop another process.

## Failure and restart

The initial implementation has no mid-merge resume or cached-output reuse. Failed partial databases, logs, plans and audits are retained. Verify that the manager/owned child exited; diagnose the failing stage; then choose a fresh output/work pair. Do not remove or overwrite reference archives, source families or active building work. A successful `.partial.mbtiles` is renamed only after all checks; a pending publication receipt is retained in the work directory in case final receipt publication is interrupted. An archive without its final matching receipt is unapproved: retain it and rerun to a fresh pair.

## Controls and remaining work

- [x] Five wire tests prove uint64 IDs above JavaScript's safe integer range, property wire types, geometry commands, single-source blob preservation, precision/ownership checks, malformed-input refusal and byte budgets.
- [x] Four archive tests cover actual SQLite overlap, read-only source preservation, coordinate-framed conservation, duplicate coordinates, false source QA counts, overlapping ownership, unbounded sort refusal and hard output ceilings.
- [x] Six provenance tests cover complete families, durable profile copies, artifact drift, missing SDK counters, unreceipted legacy builds, ownership totals and halo QA.
- [x] Actual global-cemetery plus Stockholm-owned-building control passes the complete archive scan: 925,317 tiles, 7,629,770 features, zero errors. Nine tiles combine layers; 925,308 blobs pass through unchanged. It contains 4,684 building, 3,783,937 cemetery-label and 3,841,149 cemetery-polygon tile-features.
- [ ] Assemble the completed **global** building family when its independent manager finishes. Run the same conservation/full-QA gates; do not consume the live partial database.
- [ ] Extend supported publication proofs deliberately for additional complete families. Avoid overlapping ownership even when their stored tile coordinates do not overlap: this API combines layers, not features.
- [ ] Add the remaining 56 non-building/non-cemetery layers, all-zoom source/reference comparisons and five-style visual controls. Structural/payload conservation is not RBT parity.
- [ ] Add restart/cached-output support only with immutable plans, input/proof checks and a tested transactional publication protocol.

The control's global cemetery source is a useful realistic streaming test, not an isolated benchmark or a claim of RBT speedup. See the latest [checkpoint](current-checkpoint.md) for exact hashes and test counts.
