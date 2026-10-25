# Washington relation 19520997: exact source review

25 October 2026. A fresh managed Washington land-cover run correctly rejected publication for one unreviewed partial-ring diagnostic. No processing or SDK geometry errors occurred. This review preserves the actual original importer behavior; it does not declare complete original tile/style parity.

The complete land-cover input is **17,644,533 bytes**, SHA256 `81228cdbd25871689e6ff1d67ed6a34b0a88be7cc41fa0f58a01e61007faeba9`, selected from the verified Washington parent `1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`. Its source-reference audits pass. Relation **19520997** has two member ways: a closed ring with 981 references and an open two-node fragment. Its complete raw subgraph has **982 nodes / two ways / one relation**, no missing node references.

Raw fixture: [`washington-partial-rings.osm.pbf`](../src/test/resources/fixtures/washington-partial-rings.osm.pbf), 8,699 bytes, SHA `cec31c7fd4daf7fa1cdf1fcc7eff000fc89aa057fdaf73b0a81700be7c3d9374`. The [oracle manifest](../config/abt-washington-partial-rings-fixtures.json) freezes its bytes and original revisions. All original member order/tags and node coordinates are preserved. Native `getid --add-referenced` and `check-refs` verified the subgraph.

The actual unchanged ABT-generated normal Imposm import runs on those identical bytes, using ABT `7117cab284c90e975eacc3908c583587b3024748` and Imposm `3d25f252a2d7627e1a2600b281c46cc8ec183698`. It produces exactly one target row, OSM ID **-19520997**, class **natural**, subclass **wood**, a valid nonempty **981-point Polygon in EPSG:4326**, geographic area approximately **3,261,977.106 square metres**. The private database stops, its 4-GiB/400%-CPU cgroup is empty/stopped, and source/binary/mapping checks pass. This is the real normal import, not a Java-generated expectation or a full ABT tile export.

Windows copies of the native receipts are `test-output/washington-partial-source-v1/original-execution.json` and `original-supervision.json`; the original ext4 run is `/home/blackmoon/rbt-oracle/runs/washington-partial-rings-v1`. The [independent expected fixture](../src/test/resources/fixtures/washington-partial-rings-imposm.json) contains the complete raw graph and original database EWKB, with hashes of both native receipts.

[`WashingtonPartialRingsTest`](../src/test/java/org/releasablebasemaptiles/rbt/WashingtonPartialRingsTest.java) reconstructs our source polygon from those raw nodes/members through the actual Imposm-compatible port. It checks valid/nonempty 981-point geometry against normalized independent original EWKB at **1e-14 world-coordinate tolerance**. It checks the same retained geometry both before and after the explicit review, with exactly one closed/one unclosed ring recorded. Unknown/unreviewed diagnostics remain rejected. The complete isolated suite passes **268 tests / zero skips**; production profile SHA remains `bb92451b548232dad8c69f7643f6fcdb613237d5d0e790a33121c01e4f49cc77`, with no changed production entries.

The narrow development review in `config/source-geometry-exceptions.json` applies only to the exact **17,644,533-byte family input hash**, relation identity and expected diagnostic text. It preserves the already generated partial geometry and reports `reviewed=true`; it neither drops the relation nor fills an invented ring. The profile rehashes the input before accepting a matching review. It does not authorize a different input, relation version, diagnostic, Europe/planet source or release claim. Future source changes require a complete equivalent-subgraph and original-behavior review.

The first rejected archive and all its metrics/diagnostics remain under `test-output/washington-basemap-v4`; the earlier v3 driver rejected an incorrectly separated negative bounds argument before generation. Fresh retries use new work/output namespaces. Do not edit executed drivers or relabel the rejected receipt as successful.

Verification steps:

- [x] Extract complete same-source graph and independently verify node references.
- [x] Stage checksum-pinned fixture and execute normal original ABT-generated Imposm import under enforced aggregate limits/private cleanup.
- [x] Retain native EWKB and raw graph; test our actual polygon and review diagnostics independently in all 268 Java tests.
- [x] Run the fresh complete managed Washington land-cover family with the narrow review; zero processing/SDK losses, 1,496 verified native calls and full QA pass.
- [x] Compare the entire approved archive against the rejected complete archive: both 12,263,424 bytes / SHA `c7ad2a9f21b51c46a68fbbb71cf85a2924a68789b82784437ef2042fa25aa7a5`. Review changed publication status only.
- [x] Complete cemetery/building/core assembly, every opaque payload/feature count, precise family footprints and eight-worker full QA; [actual assembly/style proof](europe-completion-and-us-basemap-operations.md).
- [ ] Finish broader US road/shooting/border/context and the named park/route visual residual attribution. Source-review and visual execution are not release acceptance.
