# Conservative dam dependency query prefilter

`DamDependencyIndex` already reused one dependency and target prepared statement
per reader thread. The added filter bypasses SQLite only when the query envelope
cannot overlap any occupied quarter-degree cell for its road/water family. A
surviving probe executes the identical prepared RTree query and returns its
original result. It never clips, fixes or rewrites source geometry, changes
source IDs, or alters dam surface/label rules.

Occupancy is built from the **stored float RTree envelopes**, after the existing
index SHA-256, quick-check and exact source/profile/coordinate/mapping identity
checks. SQLite RTree outward rounding is therefore retained. Saturating monotone
cell coordinates keep envelopes touching the dateline/poles or extending beyond
the geographic world conservative. Two fixed bitsets use less than 256 KiB.
They are populated before the index is returned and subsequently read only.
Unknown families, invalid geometry envelopes, missing target IDs, changed index
hashes and mismatched profile identities retain their existing failure behavior.

The filter adds `prefilterSkippedDependencies` and `sqliteDependencyQueries` to
dam index diagnostics; existing kept/skipped dependency totals remain identical.
Changing the packaged profile still changes its SHA-256. Existing prepared dam
contexts must be regenerated or rejected for the newly selected artifact; no
identity waiver or re-labeling is introduced.

The opt-in microbenchmark in `geometry.DamEnvelopePrefilterTest` uses 5,000
synthetic global target boxes and 100,000 deterministic source envelopes. About
2% deliberately hit known targets; sparse misses and periodic wide envelopes
exercise the reject path and large queries. Six paired trials alternate order.
The first pair is warmup. Every trial compares the entire accepted source-probe
ID BitSet against the original prepared SQL oracle, not merely its count.

On the Windows qualification machine, warmed medians in the retained r3 result:

| Measurement | Original prepared SQL | Prefilter + same SQL |
| --- | ---: | ---: |
| Wall time per 100,000 probes | 296.3274 ms | 11.1649 ms |
| Thread CPU | 296.875 ms | 15.625 ms |
| Process CPU | 328.125 ms | 15.625 ms |
| Executed SQLite probes | 100,000 | 2,283 |
| Accepted source-probe IDs | 2,001 | 2,001 |
| Process read / write traffic during warmed trial | 0 / 0 B | 0 / 0 B |

Wall time fell about 96.2% in this isolated cached-query workload. Windows CPU
counters have coarse granularity at the faster duration. The shared benchmark
process's exact original kernel job peak committed process memory was
295,460,864 bytes; it is a combined-process peak, not an independently attributed
peak for each variant. The retained per-trial kernel snapshots and I/O deltas
make these limits explicit. This is not a measured planet speedup or a physical
disk throughput claim.

Reproduce with the maintained generated SDK overlay and Maven arguments:

```text
-Dtest=DamEnvelopePrefilterTest,DamDependencyIndexTest,DamTest,DamTargetReceiptTest
-Drbt.dam.benchmark=true
-Drbt.dam.benchmark.output=<owned-output>/benchmark.json
```

Boundary fixtures cover the exact float-rounded RTree edges, crossing dependency
envelopes, whole source geometry, statement binding resets, missing target/error
paths and context identity changes. Dam emission comparison additionally checks
ordered feature IDs, attributes, exact geometry and WKB. The benchmark is opt-in;
normal unit runs skip its timing workload. Compact qualification evidence is in
`test-output/dam-prefilter-qualification/benchmark-r3.json` in the isolated
checkout, retained for review; generated SQLite fixtures are automatically
removed by JUnit. Remove the ignored build cache after integrated qualification.

Duplicate source geometry repair/area/point-on-surface work remains unchanged.
The point-target branch calls the source geometry getter twice, and polygon
repair can overlap other layer consumers; getter caching, repair policy and
consumer precision need separate measurement before attempting shared results.
