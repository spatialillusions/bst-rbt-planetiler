# Complete Sweden land-cover parallelism qualification

**Latest accepted configuration:** corrected six-native-worker v4 conserves the entire same archive, all 188,178 tile payloads / 10,619,606 instances, every source level and all 81,016 native operation/context/WKB records. It completes in **930.547s (15.5 minutes)** with **13,204,742,144 peak committed bytes (12.30 GiB)**, versus 1,322.203s for two native workers and 2,095.907s for the earlier serial build. All six children close normally. Profile v14 is `7423b90ceb7e77e1a5eee1abb1d0ee8a377dbbf0bf93b91fb63aac51e17f2726`; source/join/render/native/QA workers are **8/6/6/6/8**, heap **18g**, aggregate cap **32 GiB**. [Recovery and next core handover](parallel-execution-recovery.md) records two rejected monitoring failures and their regression controls. Complete verification is `test-output/native-receipt-recovery-v1/complete.json` plus its archive/native reports.

| Configuration | Guarded country generation/controller/QA | Peak aggregate commit |
| --- | ---: | ---: |
| Earlier serial converter | 2,095.907s | 9.90 GiB |
| Two-native-worker v1 | 1,322.203s | 14.49 GiB |
| Corrected six-native-worker v4 | 930.547s | 12.30 GiB |

These are complete unchanged-data configuration measurements. Source concurrency, heap, cache and overlapping helper work differ; the figures do not isolate one algorithm. Six workers reduce elapsed time about **29.6%** against two and **55.6%** against the earlier serial build. The entire output SHA remains `3e743948f89a51d8815b6716ddd89ae48e2320e1a8f678a163f8606334cb2aea`. The two-worker evidence below remains the first accepted country control.


24 October 2026. The two-native-worker implementation conserves the **entire Sweden MBTiles file**, including all **188,178 tile payloads / 10,619,606 instances**, while reducing guarded generation/controller/QA time from **2,095.907s to 1,322.203s** (about 37%). Every source level and every native input/output operation agrees. This qualifies converter preservation for this LC configuration, not original RBT/style parity or planet capacity.

## Inputs and accepted output

| Item | Identity |
| --- | --- |
| Selected source | `test-data/extracts/sweden-landcover-v1.osm.pbf`, 847,747,060 bytes |
| Selected source SHA-256 | `0c027f16fbb18adad7cdcf32690197c51ebd6440568f167e1e4f74ade1366916` |
| Complete processing-parent SHA-256 | `312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e` |
| Bounds / zooms | `9.75,54.5,25.0,69.6`, z4 through z13 |
| Original successful converter baseline | `test-output/candidates/sweden-landcover-upstream-v3.mbtiles` |
| Qualified candidate | `test-output/candidates/sweden-landcover-parallel-v1.mbtiles` |
| Both archive sizes | 1,009,152,000 bytes |
| Both whole-file SHA-256 values | `3e743948f89a51d8815b6716ddd89ae48e2320e1a8f678a163f8606334cb2aea` |
| Candidate frozen profile | `56c69881ac11f3ff3fa7d2cc75aed351a9bfaf35f617d9d7c9ee369017b3fb4a` |
| Qualified source / join / render / native / QA workers | 4 / 8 / 8 / 2 / 8 |
| Heap / aggregate committed-memory cap | 24g / 32 GiB |

All eight cartographic options remain unchanged: upstream tags, Imposm segments, PostGIS VW/MakeValid, whole-group GEOS union, Tippecanoe polygon and point grids, Imposm point placement and LC tiny-polygon reduction. Experimental component repartition remains off.

## Completed checks

- [x] Supported publication and full QA: **10,316,897 polygon instances / 302,709 labels**, zero errors or processing/SDK losses.
- [x] Complete eight-worker archive comparison, including exact numeric carriers, IDs, coverage and sequence: **all 188,178 compressed payloads identical**, no missing or changed features. The comparison takes **15.031s** under an 8-GiB guard and peaks at **537,718,784 committed bytes**.
- [x] Complete native operation multiset: **60,732 MakeValid calls + 20,284 whole-group unions = 81,016 requests**. Operation, context, input geometry/vertex/byte counts and WKB SHA-256, and output vertex/byte counts and WKB SHA-256 all agree. Scheduling and worker assignment may differ. Both native children close successfully.
- [x] Complete source accounting: **1,013,979 deferred source rows**, every zoom's metadata/geometry updates, cell parts/groups, cross-cell pairs/clusters and emitted polygon count agree.
- [x] Native comparison uses a bounded SQLite ledger, not a planet-sized in-memory set. Successful native evidence and controller source are included in the versioned family publication. Changed WKB, lost duplicates, wrong contexts and unclosed sessions are rejected by the new tests; full Python suite **102 tests** passes.
- [x] Preserve the earlier evidence and stable target. Generation uses the tested isolated profile; it does not resolve the separate two ocean geometry residuals in core v5.

| Zoom | Eligible source rows | Emitted dissolved polygons before tile clipping |
| --- | ---: | ---: |
| 13 | 965,617 | 833,192 |
| 12 | 715,229 | 645,536 |
| 11 | 441,802 | 406,295 |
| 10 | 220,917 | 204,672 |
| 9 | 129,069 | 117,717 |
| 8 | 65,361 | 62,747 |
| 7 | 34,245 | 37,744 |
| 6 | 487 | 926 |
| 5 | 21 | 20 |
| 4 | 3 | 3 |

## Performance and remaining limits

Peak aggregate committed memory increases from **10,631,720,960 bytes (9.90 GiB)** to **15,561,007,104 bytes (14.49 GiB)**. This is a speed/memory tradeoff within the 32-GiB tier, not a claim of lower memory than the serial converter. The host has approximately 64 GiB and admission observed 53.0 GiB available. Historical baseline and new measurements have different cache/load conditions; report the actual pair and scope rather than an isolated algorithm-only speedup.

The new finish renderer uses **18,045 bounded batched spools**, renders **2,817,112 instances**, peaks at **9,786,337 spool bytes**, and spends **99.271s** in ordered replay. Eight compute workers are observed; native concurrency peaks at two. Largest submitted group task is **29.430s**, including native-slot/IO/validation time. The complete native request histogram's largest input is **779,660 vertices**. Neither this nor a 2,000,000-vertex fail-fast limit proves global connected-component capacity. One native kernel call still executes on one CPU; the larger-area workload and long-tail gates remain required.

## Six-worker configuration trial: rejected publication

- [x] Regional configuration control: eight SDK source workers, six join/render/native workers, 2g heap / 16-GiB aggregate cap. All **2,181 compressed payloads / 1,149 native requests / source levels** match, six native children are observed and close successfully. The 33.547s regional resource measurement overlaps the Python test suite and is not an isolated speed comparison.
- [x] Admit fresh Sweden trial with **18g heap + 12 GiB reserved native processes + 2 GiB overhead = 32 GiB**. Observe 53.84 GiB available host physical memory before launch.
- [x] Retain failed `sweden-landcover-parallel-v2-six-native` without publication: after 796.907s, Windows denied replacement of a worker status JSON. This caused EOF, an aborted native pool and incomplete output. Peak aggregate commit was 12,949,405,696 bytes; neither RAM capacity nor native geometry preservation is qualified by this failed run.
- [x] Corrected v4 preserves every payload/source/native operation against the qualified two-worker candidate, within the aggregate cap and with useful elapsed improvement. The failed v2 and v3 experiments remain separate and unpublished.
- [ ] Qualify complete-country core joins and composition, remaining source-preparation/terrain paths, representative original/US/style/context fixtures, Europe and largest tasks before a planet build.

## Operational handover

Two-worker country work: `test-output/independent-families/sweden-landcover-parallel-v1`; resource and archive-comparison JSON use the same prefix directly under `test-output`. The final native/source ledger and tests are in `test-output/sweden-landcover-parallel-v1-conservation-v2`; v1 is retained with a subsequently fixed SQLite handle-cleanup issue in its standalone audit tool. The actual data comparison already passed; v2 reruns the corrected tool and passes the negative controls.

The rejected trial uses work `test-output/independent-families/sweden-landcover-parallel-v2-six-native`, resource `test-output/sweden-landcover-parallel-v2-six-native.resource.json`, and matching candidate/log names. Inspect current receipts and actual process identities before pausing or restarting; do not reuse historical PIDs. The profile, native helpers and running producer are frozen inputs. Development documentation and independent new tools may be edited without changing those inputs.

The corrected v4 primary and both complete comparisons are now terminal successes. For a future relevant code/configuration change, run the complete archive comparison with `compare-generated-archives-parallel.mjs --require-sequence`, then `compare-landcover-threading.py` using both `.build.json` files and that comparison report. Use fresh report/work/receipt paths. Capture Node stdout/stderr through Python or disable only Node's known SQLite experimental-warning class to avoid PowerShell treating that warning as a native-command error; the comparison's own report and resource child exit code are the actual checks.
