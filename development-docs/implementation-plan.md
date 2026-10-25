# Planetiler RBT phased implementation plan

**Active large-build priority:** [LP-01 through LP-07](europe-large-build-performance.md) records exact-source admission and the running complete Europe core, with automatic parallelism and streaming performance/resource measurements. Finish full core QA, remaining families and composition, then use measured largest groups and stage costs for planet admission and output-preserving optimizations. Monthly cross-project orchestration is deferred to `D:\GitHub\bst-mapbundle-pipeline`; it must not displace the current capacity trial.

**Latest Europe/native milestone:** [EF-01 through EF-08](europe-family-preparation-and-native-checks.md) completes the 444,642-tile cemetery family, verified dam source/index, complete auxiliary inventory, 117-owner availability and the complete **8.02-GB land-cover source** with node/member/publication/cache proofs. All 797,702 cemetery context parts are preserved across different emitted footprints. All current jobs are terminal. Review adoption/index refresh, actual building export, core/LC geometry, final composition and planet admission remain open. [WN-01 through WN-08](washington-park-native-attribution.md) adds independent normal park import/SQL/export, all-source attribute regression and complete remaining tile-order/clipping diagnostics. All 171 Python/271 Java checks pass in their declared scopes; do not turn these component proofs into final release acceptance.

**Latest source gate:** [EC-07 is complete](europe-source-publication-20261025.md): final member/order/count audits, publication, independent consumer and identical-command cache proof all pass; supervisor is terminal. Earlier source-running statements below are historical. EC-08 residual attribution, EC-09 Europe geometry admission and EC-10 performance remain open.

**Current regional/scale milestone:** [EC-01–10](europe-completion-and-us-basemap-operations.md) records completed Europe dependency recovery, immutable building reuse/versioned portable discovery, a validated Washington 59-layer family assembly, 30 style pairs and independently verified source review. Europe full-source audit/publication/cache remains live. Native/context/absence/style residual and Europe/planet generation gates remain open.

**Current source gate:** [EM-01–07](europe-member-recovery-handover.md) implements and tests area/waterway batching and both native completion paths. All 167 Python tests pass; actual Europe recovery is live with 21 gaps/three parent relations independently reproduced and matched. A successful dependency supplement, full source publication and Europe generation admission are separate remaining gates.

**Platform requirement, 25 October:** all new conversion work must support Windows and Linux and separate acquisition from disconnected operation. Follow [HP-01–05](hardware-portability-and-offline-plan.md) for the implemented automatic worker policy, remaining controller adoption, OS execution/native adapters, logical data roots, dependency bundles and clean offline acceptance. Core/family automatic controls and offline cached Maven validation pass; complete Linux and offline deployment remain open.

**Current military fidelity phase:** [MC-01–04 complete; MC-05–06 remain](military-clipping-and-build-handover.md). Original observers preserve every 18,906 native polygon payloads; all 190 original clipped streams across 175 cases now match. Standard Maven and isolated builds pass **252 tests each**, with bounded test heaps and explicit source search paths. Final military exact matches are **18,615 / 18,906**; 291 residuals, two earlier raw-pilot losses, label carriers/buffers/sequences and source/controller adoption prevent promotion. No change to Europe/planet admission gates.

**US military fidelity milestone:** [MR-01–03 complete; MR-04–07 remaining](military-raw-renderer-qualification.md) adds opt-in raw military rendering through z13 using original line-detail12/output-detail14 and export-specific import ordering. Exact original polygon matches improve **7,825→18,050 / 18,906**; **247 Java tests** pass and disabled output remains exact. Three previously matching losses and 856 residuals keep adoption open. Resolve label carrier/buffer/sequence, source/controller adoption and broader US/style gates before claiming full parity.

**25 October completed milestone:** [Sweden basemap handover and remaining phases SB-01–09](sweden-basemap-visual-qualification.md) closes uniform land-cover conservation, all-59-layer assembly/full QA, real assembly preview provenance, six-case/five-style visual comparisons, offline gallery and an archive-identical eight-source-worker experiment. **596,926 tiles / 198,057,315 instances / zero errors**; **70 image pairs** are observations, not unconditional parity acceptance. Continue US military/source/context and largest-task/Europe capacity work before the planet. Existing broader phase exit criteria remain in force.

**25 October: complete corrected Sweden core is verified.** Fresh core v7 passes **346,896 tiles / 21,953,879 instances / zero errors**, **797.5s / 14.89 GiB** within 32 GiB. Every payload in 52 unaffected layers is conserved; all 22 ocean changes and three OSM built-up changes are independently attributed. All 138,826 ocean and 70,131 built-up payloads match their bounded diagnostic controls. The new built-up cases match 64,919 native binary topologies and all three exact final roots; the lone raw WKB difference is signed zero. Legacy replay reproduces all three old outputs in 24/24 trials. **245 Java / 127 Python tests pass**; default mode stays legacy. [Country proof, current uniform land-cover primary, recovery and next junior phases](country-core-uniform-qualification.md). Full 59-layer/style/context/largest-task/Europe/planet gates remain open. Earlier running/core-blocker entries below are historical.

**25 October update: ocean native attribution completed.** All 22 observed ocean changes now have complete source/coalescer controls: 1,186 identical source inputs, 50 repaired outputs independently matching native topology, and 4,218 actual tile binary unions matching normalized native WKB. The three existing Tokyo/Washington cases also match all 75,422 native binary operations. Full corrected ocean comparison preserves all 138,826 payloads against the uninstrumented corrected run. Tests pass **238 Java / 122 Python**; the previously qualified 45 Node tests have unchanged maintained code. The correction stays **default off**: explicit signed graph-key mode, mode-bound dam context and full-country/native/style adoption remain open. [Completed evidence, rejected controls and junior implementation phases](ocean-correction-native-qualification.md). The earlier ocean investigation entries below are historical. Shared geodata migration is complete.

**Latest, 25 October: geodata centralized and verified.** `test-data` and `test-output` are now compatibility junctions to **D:/geodata/projects/bst-rbt-planetiler/inputs** and **outputs**. Existing shared OSM/RBT/TERRAIN copies pass complete byte comparisons; three hard-linked archives reclaim **375.4 GB** of duplicate storage. All **61,011** original file metadata/identity checks, **27,518** small-file hashes, **5,331** historical artifact hashes and all **512** raw building source registrations pass. The junction-aware v17 profile passes **231 Java / 119 Python / 45 Node tests** and preserves every **2,181 regional payload / 1,149 native operation**. [Storage layout, current profile, receipts and recovery](geodata-storage-operations.md). Stable target and historical manifests remain unchanged; experimental ocean correction stays off. Existing ocean/native/style/largest-task/Europe/planet gates remain open.

**Latest, 25 October: country parallelism verified; ocean precision reduction isolated.** Accepted six-native-worker Sweden land cover preserves the entire archive and all 81,016 native operations in **15.5 minutes / 12.30 GiB**, versus earlier 22.0-minute two-worker and 34.9-minute serial configurations. Core v6 is now terminal: **346,896 tiles / 21,953,879 instances / zero errors**, with complete payload conservation in all **53 non-ocean layers**, **814.032s / 14.03 GiB**. Ocean changes remain rejected. Identical-settings ocean-only repeats differ in four of 138,826 payloads; exact source captures and a 120-call single-threaded replay isolate variation inside JTS precision reduction, independently of a thread race. A standalone map reproducer now identifies mixed-coordinate node lookup misses; a key-normalization pilot stabilizes all 120 repairs, but three broader coalescer tests/native geometry differences prevent adoption. The correction remains default off. Its actual ocean-only repeat preserves all 138,826 payloads between runs, with full QA; three reduced source cases match native GEOS topology exactly. It changes 22 ocean payloads against each old baseline, whose complete attribution remains open. New v16 passes 228 Java tests with explicit candidate regressions; the production v14 baseline is unchanged. [Detailed reproducer, completed evidence and next junior phases](ocean-precision-reduction-handover.md). Production v14 tests remain **225 Java / 45 Node / 115 Python**; diagnostic observer controls are separately qualified. All country/probe jobs are terminal. Largest-task, source preparation, remaining utilization, original/US/native/style/context, Europe and planet gates remain open. No planet build is admitted.

**Latest, 24 October: complete Sweden multithreading qualification passes.** Corrected six-native-worker LC preserves the **entire 1.01-GB archive**, all **188,178 tiles / 10,619,606 instances**, every source level and **81,016 native operations**. Guarded time improves **34.9 / 22.0 / 15.5 minutes** across the earlier serial, two-worker and six-worker configurations; latest peak aggregate commit is **12.30 GiB** within 32 GiB. All six children close. **225 Java / 45 Node / 115 Python tests** pass; the full Python suite was rerun after the primary became idle. Two rejected Windows monitoring failures and fixes remain documented. Parallel auxiliary adapters preserve all **14 layers / 26,771 features**, in **27.5s versus 40.0s**, without replacing canonical inputs. [Recovery, remaining utilization work and next core handover](parallel-execution-recovery.md) records the exact artifacts. **Core v6 is running**, with four source workers and explicit eight join/water/render/QA workers, a fresh exact-profile dam context, 24g heap / 32-GiB generation cap. Full country-core preservation, the two existing ocean residuals, original/US/native/style/context, preparation/terrain and largest-task/Europe/planet gates remain open. No planet build is admitted.

**Latest, 24 October, complete Sweden water qualification:** [PW-06a](parallel-water-processing.md) passes full generation/publication/QA and all **191,452 country water payloads / 447,667 instances** with exact bytes, IDs and order. Actual join time is **2m33s versus 4m57s**, generation **820.563s versus 983.157s**, peak job commit **15.03 GiB**. **210 Java tests** and deliberate loss/carrier negative controls pass. [PW-06b / OC-01–05](ocean-country-renderer-residuals.md) remain open for two genuine ocean geometry differences among 346,896 tiles; isolated old/new ocean processing is identical and simple coalescer input reversal does not explain them. Do not promote the whole profile or start a planet run on the strength of water conservation alone.

**24 October, parallel water implementation and measured controls:** [PW-01–08 handover](parallel-water-processing.md) now implements bounded connectivity readers and deterministic parallel union, passes **210 Java tests**, preserves all **5,657 country unions / 853,852 original roots / 1,569 regional tile blobs**, and measures union **51.9s → 29.7s**, graph **163.8s → 52.3s**. The regressed first cache design is retained as rejected evidence. Fresh **core v5** is running with a separately frozen profile/context, eight water workers and the unchanged 24g/32-GiB budget. PW-06 whole-country qualification, remaining serial-family/source-thread work, Europe and planet gates remain open.

**24 October, supported global building and Sweden family publication complete:** [Building publication](global-building-publication.md), [Sweden core evidence](evidence/sweden-core-publication-20261024.json) and [land-cover evidence](evidence/sweden-landcover-publication-20261024.json) close these generation/assembly/full-QA operations, with zero archive errors. Sweden's four independent components are available for supported composition, subject to the new core performance trial. The actual former land-cover crash tile now passes. This does not close the 59-layer merged-country, native/style/context or complete-planet acceptance gates.

**24 October, US hydrographic source/export control and real projection correction:** [Junior phases US-H01?H11](us-hydrographic-native-comparison.md) record original raw auxiliary import/SQL/export, all 16 domestic classes, exact real-source geometry/zoom accounting, input-order-dependent NGA names and explicit number-carrier residuals. The corrected USGS clamp/wrap rule matches all **7,163 original synthetic tiles / 7,881 instances**, preserves **all 7,472 actual-source tile blobs**, passes **99 Python tests**, and retains ten identical five-style image pairs. Country, remaining military/roads/shooting controls, wire-carrier/default-grid adoption, Europe and planet gates remain open.

**24 October, physical file-cache pressure diagnosed and serial retries queued:** [Recovery phases](country-cache-headroom-retry.md) preserve core v3?s host-headroom failure and the correctly unstarted land-cover v2 handoff. The qualified **24g/32-GiB** tier and runtime 8-GiB guard remain. A verified live serial coordinator waits for full building QA/publication, then runs fresh core v4 and repaired land cover v3 with 40-GiB available-physical admission. The independent 203-test / 2,181-tile renderer preservation evidence remains valid; country/style/original/Europe/planet acceptance remains open.

**24 October, land-cover empty-command repair and regional preservation pass:** [Repair phases/evidence](landcover-empty-command-repair.md) verifies the failing SDK component and original empty-feature behavior, **203 Java tests**, and **all 2,181 unchanged regional tile blobs / zero QA errors**. A guarded handoff queues the fresh full Sweden retry after supported core v3 publication. Full country generation/QA and exact failing-tile validation remain open; final native/style/Europe/planet gates are unchanged.

**24 October, unexpected restart recovery:** [Recovery operations](unexpected-restart-recovery.md) supersede the earlier live core v2/building observations. Preserve interrupted zero-filled receipts; fresh core v3 and supported building integrity/QA recovery are running. The existing source reviews and their 202-test gate are committed as `4ca1f36`. No interrupted archive is promoted without complete publication evidence.

**24 October, country source failures independently reviewed and fresh core v2 running:** Both failed relations have complete source graphs but the actual original Imposm assembler rejects them. [Source review and retry operations](sweden-core-source-review.md) records exact country-SHA/ID/GeometryException reviews, a matching fresh dam context and **202 passing Java tests**. The rejected v1 archive separately passes **346,896 tiles / 21,953,879 instances** in diagnostic QA and is not promoted. Fresh **core v2 started at 13:17 UTC**, with unchanged input/CC5 profile/24g heap/32-GiB cap. The land-cover raw-decoding repair, full country/US/style and world acceptance remain open. Global building QA continues after all 1,024 owners committed. [Evidence](evidence/sweden-core-source-review-20261024.json).

**24 October, original military oracle and curve correction verified; country work continues:** The [original military comparison](military-native-comparison.md) executes unchanged SQL/export/bundling over all **825 DISDI polygons** under a verified **4-GiB cgroup**, with native full QA and cleanup. A separately versioned GDAL linear adapter fixes a demonstrated curve-approximation defect and matches **all 4,484 original label instances**; one extra label, five coincident-point ordering cases and substantial polygon residuals remain. **201 Java / 90 Python tests** pass, and all **18,926 default military tile blobs** are conserved. The [Sweden land-cover run failed](sweden-landcover-encoding-failure.md) on a non-polygonal raw tile followed by an extent assertion, below its RAM cap; its independent **54-layer core is now running**. All **1,024 building owners** are committed and global archive QA is live. Country, US-branch/style and planet acceptance remain open. [Evidence](evidence/military-native-20261024.json).

**24 October, 54-layer country controller and native integration verified:** [Core operations](country-core-operations.md) verifies the actual country source/dam index and **13 auxiliary manifests / 28 files**, enforces memory/disk/source/QA gates and publishes supported `.core.json` receipts. Two real native controls preserve **all 20 tile blobs / 118 instances**, and the real core + land-cover assembly passes **2,185 tiles / 182,361 instances**, zero errors. **87 Python tests pass**; four unchanged exclusive-slot cases retain their prior proof while Sweden holds the slot. The empty-layer ownership bug is fixed and covered. A verified live handoff waits for successful land-cover publication before starting the **24g/32-GiB actual country core**; full country output/acceptance remains pending. [Evidence](evidence/country-core-20261024.json).

**24 October, expanded memory tier verified and Sweden land-cover pilot started:** The [64-GB host tier](expanded-windows-memory-operations.md) enforces a 32-GiB aggregate committed-memory budget around a 24g Java heap, with exclusive admission and physical-memory headroom guards. All **85 Python tests** pass. The fresh regional control preserves **all 2,181 compressed tile blobs / 182,243 feature instances** with zero QA errors. The named upstream Sweden land-cover pilot is running from the verified complete-parent source; its generation/QA/publication remain pending. The remaining 54-layer controller, final assembly, native/style acceptance and Europe/planet gates remain open. [Evidence](evidence/expanded-memory-20261024.json).

**24 October, repaired Sweden input and further families verified:** [Member-completion operations](country-member-completion-operations.md) publishes the **2,802,062,483-byte** same-planet input with zero missing nodes/schema-required area/river members, exact supplement overlap/count checks and successful cache verification. All **81 Python tests** pass. A fresh matching dam index passes its full target audit and actual read-only consumer; the Sweden cemetery family passes **22,693 tiles / 128,901 instances**, using complete global cemetery context. Buildings remain fully validated. [All 59 layer gates](sweden-layer-validation.md) still require the remaining core/land-cover generation, final assembly and five-style/native acceptance. [Evidence](evidence/sweden-member-completion-20261024.json).

**24 October, country building reuse implemented and input gap caught:** [Owner export operations](building-owner-export-operations.md) implements signed, short-read snapshots with exact committed-tile digest conservation and supported family merge. All **79 Python tooling tests** pass; real native export/cache/budget-rejection and disjoint-layer merge controls pass. Sweden buildings are **published and fully validated: 382,473 tiles / 165,354,929 building features**, with exact owner payload conservation and successful unchanged cache verification. The first OSM extraction finished but its audit correctly rejected **72 missing required river ways**; [input operations](country-input-operations.md) records identical-planet dependency recovery. No country basemap or new global family is claimed. [Evidence](evidence/sweden-owner-export-20261024.json).

**24 October, US branch validation expanded:** [US acceptance phases US-01-06](us-regression-and-large-area-verification.md) adds source-verified Potomac/Quantico, Fort Irwin, Niagara and Guantanamo cases, including DISDI installations, USGS names, US road rules and negative shooting-range eligibility controls. Source definitions/inventory are complete; native/candidate outputs and five-style acceptance remain open. Large-area validation uses small original references plus source/coverage, context, partition and stress checks; no matching-size original Europe/planet build is required.

**24 October, Sweden preparation started:** [Country input operations](country-input-operations.md) implements a frozen-parent, bounded extraction with required-member verification and stage-boundary recovery. The input is still being prepared; no complete Swedish archive is claimed. All **70 Python tooling tests** pass. The read-only auxiliary audit verifies **11 manifests / 26 files** and all **21 independent building pins**; all **12 Sweden-covering building owners** are committed but country export/verification remains pending. Continue [Sweden, Europe, then planet](country-to-planet-validation.md); all country exit gates remain open. [Evidence](evidence/sweden-preparation-20261024.json).

**24 October, next scale gates:** Follow [Sweden, Europe and planet validation](country-to-planet-validation.md): complete Sweden across all applicable core layers and auxiliary sources, then Europe as the larger capacity/context gate, then the planet. Preserve the local planet snapshot and identical-input native comparisons. Sweden input preparation has started; full-country tile generation has not. The existing building job continues independently.

**24 October, regional labels and forest edges verified:** [Label/edge operations](regional-label-and-edge-fidelity.md) now matches **all 7,981 original regional labels** and recovers **150 additional exact original polygon instances**, with zero previously matching polygons lost and no missing tiles. Complete polygon parity remains open: **262 reference-only / 245 candidate-only instances**, plus ordering/visual/global gates. The final managed archive passes complete QA; checks pass **199 Java / 65 Python / 39 Node**, and every **1,961 ordinary Stockholm/Tokyo tile blob** remains unchanged. [Evidence](evidence/regional-label-and-edge-20261024.json). Building manager 21472 is confirmed live at **804/1,024 owners**, observed 2026-10-24T08:45:24.8172556Z, with all **21 frozen pins** unchanged. No new global land-cover run was launched.

**24 October, resumed and resource goal clarified:** Overnight automatic sleep failed before issuing the sleep command. A fresh quiescent recovery audit passes all **3,669,474 committed tile digests, 2,996 evidence artifacts and 21 frozen pins** across 749 owners. The normal coordinator resumed, validated/committed the pending owner and reached **750/1,024 owners**; live records supersede this observation. [Recovery evidence](evidence/building-overnight-recovery-20261024.json). The [planet hardware goal](planet-hardware-goal.md) is verified faithful output on the existing **64 GiB machine**, with longer runtime acceptable, against ABT's documented 384 GB planet tier / 128+ GB workable floor. Complete regional fidelity and full-planet capacity remain open; no completed-planet or measured speedup claim.

23 October, managed options verified: [managed land-cover operations](managed-landcover-mode-operations.md) now forwards and signs the seven experimental settings, pins their helpers/native runtime and rejects ignored or unrecorded settings. Actual managed/direct output preserves every **29 small-control tile blob**; unchanged cache reuse passes and changed point grid rejects without altering the archive. Managed defaults preserve all **1,843 Stockholm tile blobs / 178,387 features**, with complete QA and zero source/processing/SDK losses. **63 Python tests** pass; Java/Node remain at their verified **191/39** passes. Defaults are unchanged. Full regional original-ABT/context, visual acceptance, aggregate resources, default adoption and global gates remain open. [Evidence](evidence/managed-landcover-modes-20261023.json).

23 October, neighbourhood comparison verified: [new phased operations](neighborhood-landcover-native-operations.md) matches **all 1,312 original land-cover features and complete per-layer sequences in 29 tiles** with the explicit experimental combination. The two genuine native worker runs differ in one polygon sequence; regression requires one whole native execution, never mixed per-tile baselines. Adjacent coalescing, preserved uncut point keys/grid and GEOS hole ordering close the expanded sample differences. Checks pass **191 Java / 61 Python / 39 Node**; all **1,961 ordinary regional tile blobs / 207,190 features** remain unchanged. Twenty five-style pairs retain small texture differences (worst TOPO 532/262,144 threshold pixels); full context, visual acceptance, managed signatures, aggregate resources and global gates remain open. [Evidence](evidence/neighborhood-landcover-native-20261023.json).

23 October, 17:33 UTC: [RLC-08](real-landcover-native-operations.md) is complete on the retained named fixture: original import winding/extreme-vertex rotation and once-per-emitted-feature Hilbert indexing remove every remaining sample sequence difference. All **97 native features / 27 tile sequences** match with GEOS union. **185 Java tests** pass, including 203 independent original C++ import cases, and all default regional tile bytes are conserved. RLC-10 now has 20 actual five-style pairs plus repeat/geometry-command diagnostics; final command/ring ordering still affects textured fills. RLC-09–12 broader context, visual acceptance, signatures/default adoption, resources and global gates remain open. [Evidence](evidence/polygon-import-sequence-20261023.json).

23 October, 17:11 UTC: [named real native work packages RLC-01–12](real-landcover-native-operations.md) add complete actual source graphs, both original layer exports, original bundling/metadata and one/two-worker repeatability. RLC-01–07 match every one of **97 native feature instances / 27 tiles** geometrically with explicitly optional source/renderer/GEOS kernels. RLC-08 remains open for **five polygon sequence differences**; RLC-09–12 cover broader source context, five-style verification, managed signatures/default adoption and equivalent resource/global tests. All **183 Java / 59 Python / 39 Node** checks pass, including 880 independent native component expectations. Default regional output preserves every 1,961 compressed tile blob. Building manager 15424 has reached 596 owners with all 21 pins unchanged; no new global land-cover attempt or global acceptance is claimed.

23 October, 16:03 UTC: [original export work packages EXP-01–10](original-layer-export-operations.md) extend the actual oracle through original OGR/Tippecanoe. EXP-01–06 pass on the frozen tiny polygon case, including every original decoded tile/field/path/sequence, native repeatability, drift guards, **176 Java tests** and unchanged default regional archives. Polygon-grid and land-cover reduction pilots remain off by default. EXP-07–10 now prioritize named real cases, both layers, serializer/accumulation order, original bundling, broader context/adoption and controlled resource benchmarks. This does not close the global phase or full ORACLE-03–07 gates. The original building manager continues from 559 verified committed owners with unchanged frozen pins/settings.

23 October, 15:34 UTC: [native land-cover SQL operations](native-landcover-sql-operations.md) completes SQL-01–06 on the identical tiny source: actual original SQL, repeated native output expectations, a focused geographic polygon-normalization fix, **171 passing Java tests**, and complete unchanged Stockholm/Tokyo tile/sequence controls. OGR/Tippecanoe, broader same-source cases and adoption remain SQL-07–09 / ORACLE-03–07 gates. [Building resume evidence](evidence/building-resume-after-wsl-20261023.json) confirms 553 owners and all 21 original-experiment pins; the manager continues. [Land-cover metadata operations](landcover-metadata-update-operations.md) removes redundant first-level Java geometry work with its separate whole-archive controls; no global speedup is claimed.

23 October continuation: [shared-Java recovery](shared-java-building-recovery.md) verifies the complete checkpoint backup, byte-identical runtime trees and narrowly scoped transactional pin transition. The building manager has resumed from 527 verified owners with the original frozen profile. [External terrain handover](terrain-overlay-handover.md) now records all 30 final circle-marker reports / 150 style pairs and representative visual inspection; whole-source/global terrain gates remain open. WSL and actual original Imposm import work, while full ABT SQL/export and global parity remain incomplete.

23 October after restart: [WSL/Imposm operations](wsl-imposm-oracle-operations.md) implements Linux readiness, identical staged input verification, pristine native builds and original ABT-generated normal import before cartographic SQL/export. Independent expected geometry reveals two converter omissions among the 54 source failures; the focused duplicate-member pilot recovers those while preserving every Stockholm tile byte. W1–W7 are complete; W8/W9 and the full ORACLE-03–07 gates remain open. Building pin reconciliation and the cancelled land-cover job are separate recovery work, with no global restart or new source waiver claimed here.

23 October scope extension: the user supplied finished contours and peaks, identified the sibling generator and authorized necessary edits there. [External terrain handover](terrain-overlay-handover.md) adds EXT-01–05: source identity, structural QA, byte-preserving composition, independent contour/peak display tests and eventual global publication. Four regional windows pass strict selected-overlay QA/conservation; all 39 Node tests pass. Final marker renders and whole-source/global acceptance remain open. The user subsequently requested pausing work and restarting Windows for WSL; earlier keep-running instructions and live-job snapshots below are superseded by that request and the latest restart checkpoint.

23 October ORACLE-02 continuation: [input staging operations](abt-oracle-input-staging.md) now provides an implemented manifest/stager/verifier for the first complete raw relation case, with six offline failure/drift controls and actual staged-byte verification. Linux execution, shared auxiliary inputs and broader fixture contracts remain open. Restart readiness is captured read-only; no global job has been stopped and no restart scheduled by this work.

23 October P4/P6/P8/P9 follow-up: [land-cover source audit and VW controls](landcover-simplification-and-source-audit.md) adds bounded complete-subgraph diagnostics for 54 global failures and an optional indexed VW simplifier with exact original-JTS/whole-archive controls. Stockholm/Tokyo bytes remain identical; the active global attempt is in deferred joins with source/union acceptance still open. S1 and VW-01–05 identify remaining original-Imposm, large-real-input and global measurement gates. Existing phase task IDs/exit gates remain open.

23 October P4/P6/P8 continuation: [tiny polygon operations](tiny-polygon-reduction-operations.md) adds an independently compiled original C++ oracle (280 controls), a default-off cemetery renderer pilot, complete regional/window controls and a fully validated global diagnostic. Exact paths improve in the frozen sample but unmatched reference features increase, so default adoption remains rejected. Global labels and all z13 tile bytes are conserved. TINY-04–07 and ORACLE-01–07 record the remaining actual ABT/import/order and upstream regression work; existing phase exit gates stay open.

23 October P6/P8/P9 continuation: [native whole-group GEOS controls](native-landcover-union-operations.md) now reproduce six independent kernel outputs, while leaving default JTS unchanged. Complete global land-cover source checks pass, and the [first guarded whole-family attempt](landcover-family-operations.md) is running with a sorted node-map capacity plan. Global union/source audits, actual ABT same-input comparison and complete basemap gates remain open.

23 October P6/P8 follow-up: [land-cover partition diagnostics and exact controls](landcover-family-operations.md) implement a bounded experiment while retaining the default rejection limit. Ordinary real output is byte-identical; experimental whole-cell regrouping changes some polygon topology/areas and is deliberately unaccepted. The [six-cell GEOS kernel evidence](evidence/landcover-cell-kernel-control-20261023.json) supplies concrete cases for the actual ABT oracle work. Complete global source filtering has reached node/member verification; global emission and phase exit gates remain open.

23 October user direction: [real ABT oracle and upstream regression plan](abt-oracle-and-upstream-regression-plan.md) expands P2-05, P8-01/P8-04/P8-05 and P9-02/P9-06 into executable work packages. Once the pending WSL restart/distribution setup is complete, run the actual ABT pipeline and Planetiler on identical frozen PBF/auxiliary inputs. Maintain a fixed regression baseline separately from newer-upstream detection/adoption. Existing phase/task IDs and open exit gates remain unchanged.

20:49 UTC progress evidence: [base filtering, all-tile controls and geometry experiments](planet-input-and-geometry-checkpoint.md). P9-01/P9-03 now have implemented guarded input preparation and a Tokyo pilot; their global exit gates remain open. P8 repeatability improved only in an experimental mode with visual regressions, so the normal default is retained.

Read the [handover](README.md) first. All unchecked tasks are planned work. Task IDs are stable references for issues, pull requests, and evidence folders. Current work is owned by Codex; future handover assignments remain open.

Current owner: Codex for tasks in progress. See the [execution log](execution-log.md) for exact commands and measurements. Unchecked tasks may have partial implementations; phase exit gates remain open until every required behavior is verified.

## Phase overview

| Phase | Outcome | Starting status | Depends on |
|---|---|---|---|
| 0 | Reproducible toolchain and safe workspace | In progress: portable pinned toolchain builds and tests | Existing workspace inventory |
| 1 | Complete, validated, pinned source inputs | In progress: download tooling exists | 0 for toolchain fixes; downloads can continue now |
| 2 | Executable output contract and reference comparison harness | In progress: contract, inspector and five-style rendering work | 0; local reference assets |
| 3 | Working profile skeleton and precision/geometry feasibility decisions | In progress: archive integration, 16K precision and bounded polygon repair pass; complete equivalence open | 0, initial contract from 2; tiny fixtures |
| 4 | Source adapters, extraction, normalization, and bounded lookup data | In progress: full NGA recovery, global place index and scoped native filter complete; broader global contexts open | 1 for required sources; 3 |
| 5 | Direct and moderately enriched layer families | In progress: per-row processors; final parity open | 2, 3, required adapters from 4 |
| 6 | Production-quality water, ocean, land-cover, and cross-feature geometry | In progress: water and land-cover cascade; cross-feature work open | Early spikes in 3; 4; relevant 5 work |
| 7 | Enriched labels, airports, and administrative rules | In progress: all label, airport and administrative families; policy/geometry acceptance open | 4; relevant geometry from 5/6 |
| 8 | Complete regional parity and reproducible regression suite | In progress: four regional candidates; latest Stockholm/Tokyo full scans pass; parity open | 5, 6, 7 |
| 9 | Measured planet build and release handover | Independent global families complete/running; complete 59-layer high-zoom build and release remain open | 8 for release; capacity experiments can run alongside 8 |

Do not wait for every global download to finish before writing synthetic tests or building the skeleton. A regional milestone can use the required subset, clearly labeled incomplete. The final regional and planet gates require all source families and all 59 layers.

## First developer work packages

Start with these small, reviewable packages. They do not require global downloads to complete.

| Package | Tasks | Concrete first deliverable | What should not be claimed yet |
|---|---|---|---|
| A | P0-01, P0-03, P0-04 | Toolchain/setup notes and a preflight command that verifies tools, source revisions, paths, and capacity | A working tile profile |
| B | P0-02 | Download lifecycle tests using a tiny local HTTP fixture server, with safe stop/restart and diagnosed recovery behavior | Complete global data acquisition |
| C | P2-01, P2-02 | Machine-readable 59-layer contract and a read-only inspector that reproduces the known reference observations | Correct rendering or full semantic parity |
| D | P2-03, P2-04 | One reproducible contour-free reference render and a small relation-complete regional fixture | A validated candidate |
| E | P3-01 through P3-04 | Tiny candidate plus precision and union experiment results, ready for architecture review | Planet-scale speed or fidelity |

For each package, open a branch, assign an owner, read the relevant pinned upstream rules, and write down expected test results before implementation. Keep changes limited to that package. A junior developer should bring a failing reproducer and the exact upstream rule to the reviewer when geometry or policy semantics are unclear; do not invent fallback behavior to get a green test.

## Proposed repository layout

Most core paths below now exist. The actual package is `org.releasablebasemaptiles.rbt`; `Build.ps1` and `Run-Rbt.ps1` are the portable build/runner entry points. Bounded join infrastructure and the source-family adapters exist, while planet-scale contexts and final equivalence remain open. Use the [current checkpoint](current-checkpoint.md) and execution log as the current command reference.

```text
config/
  auxiliary-sources.json          existing pinned download catalog
  layer-contract.json            proposed output contract, Phase 2
  comparison-cases.json           proposed rendering/geometry cases, Phase 2
  build-config.example.properties proposed profile options, Phase 3
src/main/java/<chosen-package>/
  RbtMain.java                    entry point and source ordering
  RbtProfile.java                 profile dispatch and lifecycle
  layers/                         layer-family processors
  sources/                        parsers and source normalization
  joins/                          bounded spatial/name matching
  geometry/                       generalization and union logic
src/test/
  java/                           unit, profile, and archive tests
  resources/fixtures/             small synthetic test data
scripts/
  New-SourceCatalog.ps1            existing; bootstrap/portability work needed
  Get-AuxiliarySources.ps1         existing foreground downloader
  Start-AuxiliaryDownloads.ps1     existing background launcher
  Test-AuxiliarySources.ps1        existing source-status/hash check
  ...                             new wrappers must be documented when added
test-data/                        ignored, downloaded/reference inputs
test-output/                      ignored, build and comparison artifacts
development-docs/                 tracked plan, contracts explanation, decisions
```

The proposed architecture is a starting structure. Select the Java package and exact command names in Phase 3 and document them before other developers depend on them.

## Phase 0 — Establish a reproducible workspace

**Outcome:** a second developer can obtain the pinned source rules, build the chosen Planetiler dependency, and run the available source tools without relying on the original developer's PATH or REPL session.

- [x] **P0-01 — Record and provision the toolchain.** Choose the supported development/build environment and pin the JDK, Maven entry point, GDAL, osmium, TileServer GL runtime/image, and test renderer versions. The inspected Planetiler parent POM sets Java release 25 and revision `0.10.3-SNAPSHOT`; do not assume older Java guidance applies. Verify `java -version`, `javac -version`, Maven, GDAL, osmium, and container/runtime commands actually execute. The initial PATH lacked the required tools; the portable toolchain now supplies Java, Maven, Node, Python, GDAL and osmium. Docker is not required for the supported native Windows development path. Git was accessed through `C:\Program Files\Git\cmd\git.exe`.
- [ ] **P0-02 — Harden downloader lifecycle and recovery.** Review the existing scripts before treating them as production tooling. Add an explicit graceful stop/restart path that tracks and stops only its own curl children, releases its lock, and preserves partial data. Make launch success confirm child startup/lock acquisition; PID existence alone is insufficient. Test the cases in the operations guide. Leave the active transfer alone while implementing isolated tests.
- [x] **P0-03 — Make research inputs reproducible.** Add a setup command that obtains both upstream revisions and required submodules, or vendors the reviewed rule/config subset with attribution. The research clones and inspection JSON live in ignored directories; reviewed rules and core overlay inputs are now vendored with provenance. `New-SourceCatalog.ps1` now reads the vendored rule directory and its provenance; normal builds do not regenerate the catalog. Make these dependencies explicit or configurable. Never regenerate the catalog during a normal build.
- [ ] **P0-04 — Establish storage and output conventions.** Keep reference files read-only during all build/test commands. Reserve separate candidate, temporary, extracted-source, and comparison directories. Make input, temp, and output paths configurable; allow a separate build volume. Preserve `.gitignore` exclusions for raw/generated data.
- [x] **P0-05 — Commit a clean starting checkpoint.** Review and commit the current small config/scripts/docs after checks. Add CI that validates JSON and PowerShell syntax and checks documentation links; later phases extend it with Java/tests. Do not add downloaded data or nested research repositories.

**Verification:** a fresh checkout can reproduce the small tooling setup; source-status reporting works even while files are incomplete; a downloader lifecycle test leaves no child transfers or falsely complete sidecars. Tool versions and a clean working-tree check are saved.

**Exit gate:** P0 tasks pass and the supported environment is documented. Downloads may remain in progress.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 1 — Finish and validate source acquisition

**Outcome:** all required datasets are locally available, identifiable, and readable by their intended adapters. See [source operations](source-data-and-operations.md) for the current commands and source inventory.

- [x] **P1-01 — Initial source inventory and download tooling.** Catalog generated from the pinned RBT auxiliary configs; Overture building release/object list pinned; physical centerline archive copied; four PowerShell scripts added. Evidence: `config/auxiliary-sources.json` and `scripts/`. This does not close the hardening or full-validation tasks.
- [ ] **P1-02 — Finish all 535 catalog entries.** Inspect the current run before launching a replacement. Resolve failed/invalid files explicitly. On a complete pass, `Test-AuxiliarySources.ps1 -VerifyHashes` must exit 0 with every entry complete. Record the catalog hash and completed source manifests. Do not switch release IDs to repair a single missing object.
- [ ] **P1-03 — Validate actual data content.** Safely extract ZIPs to source-specific directories; inspect member paths before extraction. Test decompression/CRC and expected members, not just the ZIP central directory. Read expected GeoPackage layers and geometries; read all required Parquet columns and row groups; validate CSV/text headers, encodings, delimiters, coordinate columns, and sample records. Reject HTML or an error page returned as HTTP 200.
- [ ] **P1-04 — Normalize source preparation.** Create restartable conversion/extraction jobs with input checksums, tool versions, CRS, row counts, output checksums, and failure states. Convert DISDI FileGDB and bundled FlatGeobuf only if the selected reader requires it. Read Overture GeoParquet directly where possible; avoid a global FlatGeobuf copy just to match RBT's implementation path.
- [ ] **P1-05 — Freeze source provenance for a build.** Create a small build-input manifest that references each raw/prepared input's hash, the RBT rule revision, Overture release, and OSM header timestamp/size/hash when available. Record attribution/license metadata from upstream inputs. Separate a documented source refresh from a normal build. Never mix Overture releases in one directory.

**Verification:** all download checks pass, adapters can open the expected logical layers, and prepared outputs reproduce from the same inputs. A deliberately truncated archive/Parquet and an HTML response are rejected without becoming `complete`.

**Exit gate:** every required source passes content validation. A partial subset is allowed only for explicitly labeled early development runs.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 2 — Define the output contract and reference harness

**Outcome:** developers can determine whether a change preserves RBT semantics and appearance before optimizing it.

- [ ] **P2-01 — Generate and review the layer contract.** Combine reference metadata, decoded features, active `export/*.json`, OSM mappings, SQL transformations, and style expressions. Record all 59 layer IDs, geometry types, fields/types/null behavior, class vocabularies, effective zoom predicates, area units, naming rules, and attribute omission. Use the layer ID inside each export JSON; filenames such as `adm0_labels.json` do not equal the emitted singular layer name. Record effective minzoom after both the layer range and feature filter are applied.
- [x] **P2-02 — Turn inspection into a committed tool.** Implement a read-only MBTiles/MVT inspector that handles gzip, TMS storage, flat or normalized MBTiles schemas, per-layer extents, geometry commands, field types, and feature counts. The committed inspector reproduces the initial research and extends it to 51 samples across z0?13. Select tiles through the `tiles` interface when possible; avoid depending on physical table layout.
- [x] **P2-03 — Establish reference rendering.** Pin TileServer GL and its rendering dependencies. Validate that all configured styles/assets exist. Generate a comparison configuration for the five supplied styles; handle the missing `RBT-OVERLAY` directory explicitly. Produce comparison style copies that remove contour layers on both sides and retain the identical terrain source and font/sprite assets. See the rendering protocol in the test guide.
- [ ] **P2-04 — Create geographic and synthetic fixtures.** Commit tiny deterministic PBF/auxiliary fixtures covering each rule family. Generate regional extracts from the local planet using complete multipolygon relations and a processing margin. Version the extraction command and input manifest. Add the geographic cases and adjacent-tile checks from the test guide to `comparison-cases.json`.
- [ ] **P2-05 — Build difference reporting.** Compare schema, attributes, geometries, labels, rendered pixels, and tile sizes. Label differences `implementation`, `source-date`, `precision`, `renderer`, or `unresolved`; attach evidence. For critical ambiguous cases, build controlled RBT oracle outputs from identical fixtures/inputs rather than attributing everything to source age. Save before/after/difference images and machine-readable results.

**Verification:** deliberately wrong field types, an XYZ/TMS inversion, a missing layer, mismatched extents, and a visible seam each fail a targeted harness check. The reference/reference render comparison passes under a fixed environment.

**Exit gate:** the contract is reviewed, baseline renders are reproducible, and the harness can detect injected errors. Numeric visual/geometry budgets are recorded per case before a parity gate can pass.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 3 — Build the engine skeleton and resolve high-risk feasibility

**Outcome:** a small fixture produces a valid MBTiles archive, with explicit solutions for precision and cross-feature generalization.

- [x] **P3-01 — Create the Java project and runner.** Add portable Maven build files, `RbtMain`, profile dispatch, source registration, configuration validation, logging, and tests. Choose a fixed Planetiler artifact or build from the pinned revision. A mutable `SNAPSHOT` label alone does not pin dependency bytes; preserve the resolved artifact/transitive dependency identities. Initialize required upstream submodules when building the upstream reactor.
- [x] **P3-02 — Emit the first test layers.** Implement a minimal road and water fixture path with zooms 0–13, configurable inputs/temp/output, profile metadata, and MBTiles output. Refuse to overwrite any configured input/reference path. Read the output through the inspector and TileServer GL. Partial-profile development output must be marked incomplete in its build manifest.
- [x] **P3-03 — Resolve the output-extent gap.** Inspect actual reference extents across every relevant zoom and layer family. Test stock Planetiler's 4,096 output against the reference's observed 16,384 at zoom 13, including overzoomed views. The preferred compatibility target preserves reference detail. If a core change is required, isolate it and cover scaling, clipping, encoding/decoding, repair, and postprocessing in tests. Merely changing an extent header or multiplying already-rounded coordinates cannot recover precision. Record the decision and any explicitly accepted remaining difference.
- [ ] **P3-04 — Spike water and land-cover generalization early.** On tiny connected polygons and a challenging real extract, compare buffered tile-local union against RBT's pre-tiling unions and cascaded simplification. Measure seams, holes, class/label preservation, tile size, time, and memory. If tile-local behavior fails, choose partitioned pre-tiling processing with boundary reconciliation. Do not implement dozens of layers around an unverified geometry assumption.
- [ ] **P3-05 — Define the lifecycle and memory contract.** Specify source order, when lookup indexes are ready, how deferred OSM-to-OSM joins are processed, and when state is released. Register only required OSM relation metadata. Define deterministic IDs/tie-breaks where needed and thread-safe read-only indexes. Establish per-stage counts and error reporting; geometry exceptions must appear in reports rather than silently passing the gate.

**Verification:** clean build/test on the chosen environment; deterministic semantic output for the tiny fixture; precision tests at all output extents; an adjacent-tile union fixture passes; no archive is mistaken for complete while layers are missing.

**Exit gate:** a reviewer confirms the precision and geometry strategies can meet the fidelity target. If not, record the blocking experiment and resolve it before committing to the full architecture.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 4 — Implement source adapters and enrichment infrastructure

**Outcome:** source differences are normalized consistently, and joins have explicit units, selection rules, memory costs, and deterministic behavior.

- [ ] **P4-01 — Add GeoPackage/shapefile adapters.** Select exact logical source layers and column names from the catalog. Handle CRS/axis order, multipart geometries, empty/null geometry, and dateline/polar cases. Validate prepared vs raw counts and spatial bounds. Do not use every table in the Natural Earth package as an output source.
- [ ] **P4-02 — Add NGA, USGS, and OurAirports parsers.** Implement source-specific headers, encoding/BOM handling, quoting, null/empty values, coordinates, identifiers, retired records, and duplicate-name rows. Keep leading zeros in codes. Load airport/runway joins by source identifiers; validate duplicate and missing identifiers explicitly.
- [ ] **P4-03 — Add Overture buildings.** Map `class`, `subtype`, `has_parts`, `height`, and ground area; use building footprints, not a second parts layer. Preserve RBT's source geometry/eligibility and integer/boolean conversions. Test 1 m² eligibility plus 40,000 m² at z11, 6,400 m² at z12, and remaining eligible buildings at z13, including exact thresholds. Compare geodesic area calculations against RBT's `ST_Area_Spheroid` behavior.
- [ ] **P4-04 — Add bounded matching utilities.** Implement deterministic spatial/name lookups with explicit distance units and source precedence. Reproduce SQL degree-distance tests as degree-distance tests when that is the upstream rule; use geodesic calculations for upstream geography/metre operations. Preserve tie-breaks and matching fallbacks. Test near-threshold and equal-distance cases.
- [ ] **P4-05 — Retain internal OSM dependencies.** Continue reading OSM building/built-up/water/transport features required by utility, radar, dam, and other joins even though the visible building layer is Overture-derived. Make internal helper data separate from output layers. Stream or partition large OSM-to-OSM joins; do not put all planet building polygons into heap.

**Verification:** reader tests cover real source samples plus malformed records; joins have independently stated expected matches; high-latitude area/distance fixtures pass; internal helper layers never leak into MBTiles. Memory is measured on a representative regional source subset.

**Exit gate:** every source family needed by Phases 5–7 is readable and matching utilities have stable, reviewed semantics.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 5 — Port direct and moderately enriched layer families

**Outcome:** ordinary feature mapping is complete, with compatibility tested one family at a time. Use the complete [layer register](layer-porting-register.md); a family is not finished when only its most visible layer renders.

- [ ] **P5-01 — Transportation.** Port roads, road polygons, rail, ferries, runways, piers, station polygons/labels, and yards. Preserve construction/lifecycle classes, bridge/tunnel attributes, surface/ref formatting, ranking, and effective zoom thresholds. Road and rail enrichment can require geographic/name rules; do not label the entire family a tag-copy operation.
- [ ] **P5-02 — Infrastructure and utilities.** Port energy, pipelines, power lines/stations, pumping stations, grain storage, utility points, and radar. Include polygon-derived point features and the offshore/onshore lookup where used. Reproduce relevant fuzzy/name matching rather than substituting plain equality without tests.
- [ ] **P5-03 — Land use, recreation, and POIs.** Port parks, built-up areas, glaciers, cemeteries, ports, stadiums, POIs, and military installation polygons/labels. Preserve deduplication, containment, area-part fields, and label ranking. Move a complex subtask into the appropriate geometry/enrichment phase if needed, keeping its layer-register row open.
- [ ] **P5-04 — Complete each family's contract tests.** For each layer, record mapping YAML, SQL, export predicate, style dependencies, positive/negative fixtures, null/type tests, zoom boundaries, and a rendered comparison. Update only the verified columns in the layer register.

**Verification:** unit/profile/archive tests pass for each family; no unintended classes or attribute-type changes; paired line/polygon and polygon/label outputs are tested; shared global settings do not drop small features or labels that RBT retains.

**Exit gate:** Phase 5 layer families have reviewed mapping and automated test coverage. Any deferred cross-feature behavior remains an explicit open item and blocks that layer's final completion.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 6 — Port geometry generalization and cross-feature rules

**Outcome:** water, ocean, land cover, dams, locks, and other spatially dependent output preserve coverage, hierarchy, and continuity across tiles and processing partitions.

- [ ] **P6-01 — Water and ocean.** Port `005a_water_polygon.sql`, `005b_water_line.sql`, their classification/area/zoom rules, intermittent layers, and auxiliary ocean/small-scale sources. Reproduce touching-cluster `capped` members and merged z12+ replacements. Validate that the intended source replaces another at the correct zoom rather than drawing both. Coalescing or assembling a MultiPolygon is not a union.
- [ ] **P6-02 — Land-cover cascade.** Port class/leaf/wetland normalization, projected area calculations, per-level filtering, z13→z4 simplification, dissolve keys, and label retention. Preserve original area/ranking inputs where SQL requires them; do not derive eligibility from a clipped tile fragment. An optimized algorithm must be compared against the cascade, not assumed equivalent.
- [ ] **P6-03 — Dams, locks, and culverts.** Reproduce water-surface/waterway/dam relationships, geography buffers, length/intersection selection, point suppression/deduplication, and line/polygon/label combinations. Process joins with enough source context beyond tile/extract boundaries. Port any remaining containment joins from Phase 5.
- [ ] **P6-04 — Partition reconciliation and geometry robustness.** Verify union groups, snapping precision, invalid-geometry repair, holes/islands, dateline wrapping, and polar coverage. Add halo/boundary reconciliation for partitioned processing. Configure tile buffers independently from the processing margin; they solve different problems. Keep merger attribute/group selection aligned with SQL, so unrelated names/classes are not merged.
- [ ] **P6-05 — Profile resource use.** Record the expensive steps and their peak memory/temp disk on larger extracts. Apply bounded queues and spill/restart behavior where needed. Preserve fidelity checks while tuning worker counts, simplification, or union strategy.

**Verification:** synthetic topology cases and adjacent-tile mosaics pass; connected lakes/rivers retain real channels; no lost islands/holes or duplicated surface replacements; edge-of-extract results agree with a larger-context run in the comparison interior. Failed repairs are recorded and investigated.

**Exit gate:** all geometry families pass the reviewed geometry budgets and regional seam checks. No unresolved coverage or topology defects remain.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 7 — Port labels, airports, and administrative policy

**Outcome:** the same intended names, priorities, locations, and administrative representations reach the existing styles.

- [ ] **P7-01 — Place labels.** Port OSM/NGA/Natural Earth matching, source priorities, variant names, retirement/name-rank filters, capital handling, explicit overrides, numeric ranks, class ranks, and zoom predicates from `026_places.sql` and the export config. Exercise multiple candidates and ties. Keep small-place fallback behavior separate from city/town enrichment.
- [ ] **P7-02 — Hydrographic and physical labels.** Port NGA/USGS/Natural Earth selection and physical centerline geometry. Preserve designation codes, scale/min/max-label fields, naming precedence, and duplicate suppression. Verify text placement and geometry type with the existing styles.
- [ ] **P7-03 — Airports and heliports.** Port OurAirports/OSM matching, runway selection/aggregation, surface normalization, category/rank fields, hospital flags, and source priorities. Test international/local codes, absent codes, multiple runways, and overlapping OSM point/polygon representations. Preserve fields intentionally encoded as strings, including rank/elevation/runway values where specified.
- [ ] **P7-04 — Administrative layers.** Port all ADM0/1/2 line/label sources, enrichment, status fields, LSIB-related inclusion/exclusion, country-name formatting, and explicit geographic exceptions from `027_admin.sql`. Include the upstream supplement/QA rules and distinguish their warnings from hard failures. Do not replace FieldMaps geometry with raw OSM boundaries.
- [ ] **P7-05 — Review label output and sorting.** Test eligibility/rank attributes separately from renderer collision behavior. Maintain deterministic ordering/tie-breaks when it affects label priority. Finalize source attribution and non-contour metadata, including removal of a false `contours` entry from candidate metadata.

**Verification:** independently reviewed golden records for capital/rank/boundary exceptions; source matching tests pass; every label layer passes schema tests; reference/candidate renders use identical fonts, dimensions, terrain, renderer version, and camera settings.

**Exit gate:** all 59 layer implementations and their automated checks are complete in the layer register. No known administrative or naming-rule substitution is hidden as a rendering tolerance.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 8 — Complete regional parity and regression coverage

**Outcome:** complete regional candidates are demonstrably compatible before spending planet-scale resources.

- [ ] **P8-01 — Build the fixed regional suite.** Use pinned source manifests and cached prepared inputs for Stockholm, Rotterdam, Tokyo, Washington, connected Great Lakes water, disputed-boundary cases, antimeridian cases, and polar cases. Select/add feature-specific locations until all layers are exercised. Save processing bounds separately from comparison bounds.
- [ ] **P8-02 — Run complete structural and geometry validation.** Require every expected layer to be exercised across fixtures/cases; a sparse individual tile may legitimately omit layers. Validate metadata, TMS addressing, extents, schema/types, zoom transitions, numeric fields, polygon validity, tile-edge continuity, feature counts, and error summaries.
- [ ] **P8-03 — Compare all supplied styles.** Render each fixed case with the five styles at relevant low/mid/high zooms and overzoom. Use contour-free comparison copies. Produce overlays/difference images and case results; inspect geography and labels as well as global pixel metrics. Record all unexplained differences as failures.
- [ ] **P8-04 — Resolve differences by cause.** Use input IDs/timestamps and same-input oracle fixtures for source-date cases. Do not grant a blanket source-age exemption. Add a regression test for each implementation defect fixed. If a remaining algorithm difference is accepted, record the specific region/layers, measurable impact, and reviewer decision.
- [ ] **P8-05 — Exercise repeatability and failure recovery.** Repeat a small build with different worker counts; compare canonical decoded semantics. Interrupt/restart source preparation and generation as supported; confirm no incomplete final archive is labeled successful and references stay unchanged. Separate nondeterministic archive compression/order from semantic changes.

**Verification:** the acceptance matrix in the test guide passes, no unresolved differences remain, and a second developer can reproduce a regional comparison using the documented commands.

**Exit gate:** reviewer accepts regional parity and all 59 layer-register rows have complete evidence. Record any finite, explicit remaining compatibility exception before moving on.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Phase 9 — Benchmark, build the planet, and prepare release

**Outcome:** the complete global output has verified compatibility and measured resource requirements, and another developer can rebuild and operate it.

- [ ] **P9-01 — Confirm capacity before the planet run.** Measure regional temporary/output growth and account separately for OSM, auxiliary data, Overture, prepared files, node map, sort intermediates, final output, and comparison artifacts. Select a build volume that fits the measured estimate plus headroom. Use the current 4 TB D: build volume; its capacity must cover the measured high-water mark plus headroom, including retained reference/comparison assets. Do not remove the user's reference assets to make space.
- [ ] **P9-02 — Demonstrate host capacity and record benchmarks.** The primary resource acceptance is complete faithful output on the existing 64 GiB host, with longer runtime acceptable; follow the [hardware goal and measurement checklist](planet-hardware-goal.md). Compare demonstrated capacity with ABT's documented 384 GB tier / 128+ GB floor, clearly distinguished from measured consumption. Treat controlled runtime/speed comparisons as a separate result. Use the same source snapshots, geographic area, zoom range, layers, precision, contours exclusion, and cache policy for RBT and Planetiler wherever possible. Include Overture and all required preprocessing in end-to-end timings. Record stage timings, CPU, total peak memory including child processes/off-heap/mmap effects, temp disk high-water mark, and archive size. Label historical/unmatched baselines clearly.
- [ ] **P9-03 — Choose production defaults from measurements.** Evaluate a practical memory-mapped node-map configuration and bounded enrichment settings. Target the existing 64 GiB host with measured system headroom and bounded stage concurrency; tune worker counts from actual measurements. A larger host or faster completion is not required for resource-goal acceptance. Do not reduce precision, layer coverage, or feature eligibility to make benchmark numbers look better.
- [ ] **P9-04 — Generate the full candidate.** Freeze a build manifest and output path; use a fresh final candidate name. Retain logs, stage metrics, data hashes, tool versions, profile/core revisions, error counts, and output checksum. Resume only at documented stage boundaries. Verify global low-zoom coverage and stratified high-zoom cases, including empty/ocean tiles.
- [ ] **P9-05 — Run final release checks.** Open the candidate with TileServer GL, rerun the regional/schema/topology/visual suite, inspect reported errors, and confirm correct non-contour metadata/attribution. Future contours must be combined at the MVT layer-container level, retaining existing base layer payloads; never replace whole base tiles. The [disjoint family assembler](family-assembly-operations.md) proves this approach for supported non-contour families; contour-specific proofs/contract checks remain future work. Preserve the existing terrain source.
- [ ] **P9-06 — Complete operations and developer handover.** Add exact supported setup/build/test/serve commands, reproducible environment pins, source-refresh procedure, stop/recovery behavior, resource figures, limitations, and a small smoke dataset. Test a fresh checkout on a second machine/environment. Mark tasks complete only with evidence and reviewer sign-off.

**Verification:** a full global archive passes the checks; performance claims have matched or explicitly qualified baselines; source inputs and toolchain reproduce the build; no required layer is missing; output is ready for later contour integration.

**Exit gate:** complete global candidate and final evidence package accepted. Future contour generation/integration, non-Web-Mercator projections, and Esri cache conversion remain separate scopes.

**Evidence record:** owner `Codex` for work in progress; implementation commit `pending`; commands/results and local artifacts: [execution log](execution-log.md); reviewer/phase acceptance `pending`.

## Decision record template

Add an entry here or link a dedicated document when a task changes the agreed design. An unresolved decision is not a phase pass.

| Field | Required content |
|---|---|
| Decision ID and task | Stable ID, related phase/task |
| Problem | Specific compatibility or operational gap |
| Options tested | Inputs, algorithms/configurations, and alternatives |
| Evidence | Commands, semantic/visual results, memory/time/disk |
| Chosen behavior | Exact output behavior and reason |
| Compatibility impact | Layers, zooms, regions, retained precision, any exception |
| Reproduction | Input hashes, source/code revisions, test case |
| Owner and reviewer | Names, review date, implementation commit |

## Task completion evidence template

Copy this into the task's pull request and replace the phase's evidence record with its link or summary.

```text
Task ID:
Owner:
Implementation commit:
Input manifest / fixture revision:
Command(s):
Exit code and result:
Expected behavior checked:
Artifact path(s):
Differences or limitations:
Reviewer and review date:
Documentation / layer register updated:
```
