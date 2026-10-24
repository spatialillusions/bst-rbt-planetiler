# Complete regional land-cover oracle and remaining mismatches

**24 October, regional labels and forest edges verified:** [Label/edge operations](regional-label-and-edge-fidelity.md) now matches **all 7,981 original regional labels** and recovers **150 additional exact original polygon instances**, with zero previously matching polygons lost and no missing tiles. Complete polygon parity remains open: **262 reference-only / 245 candidate-only instances**, plus ordering/visual/global gates. The final managed archive passes complete QA; checks pass **199 Java / 65 Python / 39 Node**, and every **1,961 ordinary Stockholm/Tokyo tile blob** remains unchanged. [Evidence](evidence/regional-label-and-edge-20261024.json). Building manager 21472 is confirmed live at **804/1,024 owners**, observed 2026-10-24T08:45:24.8172556Z, with all **21 frozen pins** unchanged. No new global land-cover run was launched.

23 October 2026. Original ABT now executes import, unchanged land-cover SQL, original OGR/Tippecanoe export and original bundling on the **complete frozen 13,636,782-byte Stockholm land-cover parent**. Both original worker variants finish, stop their private databases and leave no cgroup processes. The converter finishes on exactly the same PBF, with all experimental modes explicit. **Regional fidelity is not accepted.** [Evidence](evidence/regional-landcover-oracle-20261023.json).

| Phase | Status | Evidence / next work |
|---|---|---|
| Aggregate Linux resource tier | Complete | Real normal/timeout/whole-group OOM controls; kernel limits checked before admission and before regional database creation. |
| Complete identical regional input | Complete | Manifest `config/abt-landcover-regional-fixtures.json`; source SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`; all 70,306 ways / 3,170 relations retained. Thirty relation IDs are bounded diagnostics, not input filters. |
| Original full regional executions | Complete | One/two workers; 59,836 imported rows, 56,449 preprocessed sources, 143,053 polygon SQL rows and 1,762 label SQL rows. |
| Full archive comparison | Complete, fails fidelity | Original: 2,181 tiles, 174,279 polygons / 7,981 labels. Converter: 2,180 tiles, 174,112 polygons / 7,981 labels. Exactly 173,867 polygons / 7,970 labels match. |
| Native variation | Measured | Original canonical features match completely; polygon sequence differs in 56 tiles; 2,125/2,181 compressed tile blobs match. Label sequence is identical. |
| Resolve regional differences | Open | 412 reference-only / 245 candidate-only polygon instances, 11 differing label instances, 536 polygon tile sequences. Native variation does not waive these mismatches. |
| Label isolation | Original input/oracle prepared | Four unchanged named ways plus relation 3389063 frozen in `landcover-point-placement.osm.pbf` (3,779 bytes). Original tiny SQL/export/bundle completed; converter reproduction and fix remain pending. |
| Visual/default/global adoption | Open | Full regional data equality, representative five-style controls, resource benchmarks and source reviews still required. |

The neighbourhood's exact 1,312-feature comparison remains valid within that smaller scope. The full parent adds connected polygons and shapes absent from that sample; do not generalize its passing regression to this regional result.

## Aggregate resource tier

`scripts/wsl/run-cgroup-bounded.py` creates one fresh transient **user** service with 12 GiB `MemoryMax`, 9 GiB `MemoryHigh`, zero swap, 512 tasks, four CPU equivalents, whole-group OOM/stop policy and a 30-minute deadline. No root privileges or persistent WSL configuration changes are used. An admission helper waits until the supervisor records and checks actual kernel limits and invocation identity. The regional runner independently checks those limits, its main PID/invocation, cleanup policy and deadline before creating a database. It verifies the private postmaster belongs to the same group. Daemonized PostgreSQL/dblink/export descendants inherit the cap. These semantics follow [systemd resource controls](https://www.freedesktop.org/software/systemd/man/latest/systemd.resource-control.html), [OOMPolicy](https://www.freedesktop.org/software/systemd/man/latest/systemd.service.html#OOMPolicy=) and [kernel cgroup v2 accounting](https://www.kernel.org/doc/html/latest/admin-guide/cgroup-v2.html).

The regional inner limits are 16 MiB PBF, 1,740 seconds, 8 GiB work and 20 GiB free-space reserve. A 600-second private statement timeout replaces the tiny tier's 60 seconds; original ABT SQL remains unchanged. The supervisor also watches the combined work/log budget, checks invocation identity before stopping its own unit and retains terminal resource/cleanup evidence. Memory limits are kernel enforced; disk/time observation has polling intervals. System PostgreSQL on 5432 is untouched; cases use fresh ext4 directories and private sockets on 55432.

`--resource-tier regional` requires both land-cover layers, actual SQL/export/bundle and no detailed cascade capture. It streams rows through server cursors in batches of 16 into ordered counts/hashes. Limits: 200,000 total rows, 512 MiB serialized stream and 16 MiB per row. Exact `areaFloat32Hex` is retained in the hashed row encoding. No unbounded geometry array is written into the receipt. The actual full stream is **144,815 rows / 143,143,047 bytes**. The tiny tier retains its 256 KiB SQL input and detailed capture limits.

The real 192 MiB OOM probe uses two 128 MiB children: each individual request is below the cap, but the group is over it. OOM policy kills the whole group. A first probe with the normal 75% high threshold reached its deadline under reclaim throttling; the hard-boundary probe uses `--memory-high-percent 100` and records `oom-kill`. This does not change the production regional default. Normal, OOM and timeout cases verify no owned children remain; the unrelated PostgreSQL server remains online. The successful native aggregate peaks are **1,325,031,424 bytes (two workers)** and **955,183,104 bytes (one worker)**. These include cgroup accounting/file cache, not merely summed process RSS.

## Reproduce after the user resumes

Stage/verify `config/abt-landcover-regional-fixtures.json` with the existing stager; its raw assembly contract remains separate from downstream acceptance. The verified Linux stage is `/home/blackmoon/rbt-oracle/cases/landcover-stockholm-regional-v1`. Use fresh run and supervision names:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-cgroup-bounded.py `
  --work-directory /home/blackmoon/rbt-oracle/supervision/FRESH_REGIONAL `
  --watched-directory /home/blackmoon/rbt-oracle/runs/FRESH_REGIONAL -- `
  /usr/bin/python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-reproduce-v1/runtime `
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-landcover-regional-fixtures.json `
  --case landcover-stockholm-regional `
  --staged /home/blackmoon/rbt-oracle/cases/landcover-stockholm-regional-v1 `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_REGIONAL `
  --workers 2 --cartographic-sql landcover `
  --export-runtime /home/blackmoon/rbt-export-oracle-v1 --bundle --resource-tier regional
```

Existing terminal Linux cases: `lc-stockholm-regional-{two,one}-v1`; supervision `stockholm-regional-{two,one}-v1`. Verified Windows copies (bundle, both original layer archives, execution and supervision receipts) are under `test-output/abt-oracle/stockholm-regional-{two,one}-v1`. The managed converter is `test-output/candidates/regional-original-stockholm-geos-v1.mbtiles`, work `test-output/independent-families/regional-original-stockholm-geos-v1`, frozen profile SHA `b48cebec77285a7f47d089243a7ab6692cf0990b61e24838a797622740f3f51e`. Its seven explicit options are recorded in its family receipt; see [managed reproduction](managed-landcover-mode-operations.md). Bounds are world on both sides, retaining every complete input feature's overhanging geometry.

Both selected original and candidate complete archive QA scans pass. Candidate processing/SDK/diagnosed-source/partial-source losses are all zero. Independent original bundle-to-per-layer conservation has not yet been re-audited for this expanded case. The default tiny seven-relation oracle was rerun after adding the tier and retains all **27 original compressed tile blobs and feature sequences**. Full tooling checks pass **65 Python tests**; Java and Node are unchanged from their verified 191/39 passes.

## Continue diagnosis, without weakening acceptance

The candidate/reference comparison is `stockholm-regional-two-v1/candidate-comparison.json`; residual diagnostic matching is `residual-diagnostic.json`. Nearby geometry matching is diagnostic only, not source identity or accepted parity. The missing candidate tile is **12/2244/1214**. Polygon differences span z7–13 and include both changed areas/shapes and fewer output instances; do not call all 167 count differences dropped source objects. Many low-zoom forest differences are larger than final encoding differences and must be traced through import, source cascade, dissolve and renderer separately.

The 11 label instances have differing coordinates for **Kilingholmen, Kalvholmen and Slåtterängen**. Their attributes/areas match. The raw diagnostic includes ways **14884502, 205002922, 363682912, 1247014374**, plus the unchanged Nytorps relation control. Its SHA is `e5853d343b4a2e63e99ab6b52a20f52ebba4edf9f5fa2c7562b5ddbbc605dae3`, manifest `config/abt-landcover-point-fixtures.json`, native Linux case `lc-point-placement-v1`, Windows copy `test-output/abt-oracle/point-placement-v1`. Actual original SQL point and unjoined cascade geometries are retained there. Next: reproduce with the frozen converter, compare raw imported geometry and geographic/projected round trips, then test GEOS/JTS point-on-surface scan choices against original expectations. A projection-rounding explanation is only a hypothesis at this point; no Java fix has been made.

Do not mix native variants per tile, drop vertices, loosen numeric comparisons, transplant reference geometry into converter output or increase caps to hide failures. Re-run full regional controls after a meaningful fix, retaining earlier failed comparisons. Current observed times are not a controlled performance comparison: native runs used WSL/Linux, the converter used Windows, and other work was concurrent. No speed or hardware advantage is established.
