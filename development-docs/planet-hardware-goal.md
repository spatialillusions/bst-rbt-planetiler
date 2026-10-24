# Planet hardware goal and ABT baseline — 24 October 2026

The user's primary resource goal is a faithful full-planet build on the existing **64 GiB Windows machine with the 4 TB D: build volume**. Longer runtime than ABT is acceptable. Fidelity and complete input/layer coverage remain required. A speedup is a separate possible benefit, not an acceptance requirement.

The [upgraded-host memory policy](host-memory-budget.md) now budgets a **24-GiB heap for the next fresh heavy build**, with a 32-GiB whole-job planning allowance, concurrent building reserve and Windows headroom. An exclusive 36-GiB heap / 44-GiB primary-job tier requires its own preflight. These are prospective budgets; active country/building signatures and current kernel limits are unchanged.

ABT's [Performance & Sizing](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/docs/install/performance.md) documents a planet tier of **48 vCPUs, 384 GB RAM and 2+ TB NVMe**, and a workable floor of **32+ vCPUs / 128+ GB RAM**. These are upstream hardware recommendations, not our measurements or proof of a strict minimum. Completing our full build on this host would demonstrate operation below both documented RAM tiers; do not claim that ABT necessarily consumes 384 GB or cannot run with less. Preserve the upstream GB labels separately from this host's GiB measurement. [Source hashes and revision](evidence/abt-hardware-baseline-20261024.json).

## Implementation and acceptance checklist

- [x] Verify upstream guidance against a pinned revision and record the user's runtime/memory priority.
- [ ] Finish same-input regional fidelity gates before accepting production settings. Retain required detail, filters, layers and sources.
- [x] Define initial 64-GB resource reservations for Windows, WSL and concurrent jobs; see the upgraded-host policy. Do not treat a Java heap cap as the entire build's memory usage.
- [ ] Implement/test the larger enforced resource tier and record actual launch-time admission/whole-tree measurements; schedule large families sequentially where needed.
- [ ] Complete every full-planet preparation/build/assembly/validation stage on this machine. Family shards and documented resumable stages are acceptable. Record failures, retries and all prerequisites.
- [ ] Measure combined process/native/off-heap memory and WSL use, host available memory/commit, swap/pagefile use and temporary/output disk high-water marks. Record sampling method and limits; separate RAM from virtual-memory limits and disk-backed data. Check that the workflow remains usable without sustained paging pressure.
- [ ] Record end-to-end elapsed time and per-stage timings, including preprocessing, assembly and verification. Separate cold runs, cached reuse and incremental recovery.
- [ ] Verify the completed planet archive's coverage, source diagnostics, contracts and representative five-style comparisons; preserve manifests, input hashes, logs and final output checksum.
- [ ] Report demonstrated host capacity against the **documented** ABT tiers. Claim measured memory or runtime superiority only with a controlled comparable ABT measurement; a second full ABT planet run is not required to establish that our build completes on this host.

Whole-planet land-cover/water dissolves remain the main capacity uncertainty. Bounded disk-backed processing must preserve complete connected groups and their geometry. Regional success, partial building ownership completion and low heap limits do not establish the final planet result.
