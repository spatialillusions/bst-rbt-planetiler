# Overnight sleep and resume checkpoint — 23 October

**24 October recovery supersedes the pause instructions below.** The helper failed before issuing automatic sleep; the old audit did not leave a final receipt. A fresh read-only recovery verifies the 749 committed owners, every 3,669,474 tile-content digest, all 2,996 evidence artifacts and all 21 frozen pins. The pending generation completed successfully. The sleep admission was revoked, and no sleep helper remains armed. The normal coordinator resumed unchanged and committed owner `z5_x23_y13`, reaching 750 owners; do not start a second manager from this historical note. See [recovery evidence](evidence/building-overnight-recovery-20261024.json) and the [current checkpoint](current-checkpoint.md). The old audit failure cause is unknown; its failure alone is not evidence of archive corruption. The following text retains the original request and recovery procedure as history.

The user explicitly requested a graceful overnight sleep. New development work is stopped. Building coordinator **15424**, creation **2026-10-23T15:08:45.5527890Z**, was stopped while waiting for its generation child, so no further owners can start. **749/1,024 owners** are committed. Current owner **z5_x23_y13** is allowed to finish; its generation/measurement processes are **20840 / 23988 / 19888** as observed before pause. These identities are historical observations; recheck actual handles/command lines before any action.

Automatic sleep is conditional on completion of the current writer, the committed-assembly audit and a final process/provenance check. Follow the durable local status at `test-output/pause-evening-20261023-v1`. The final receipt is `test-output/building-shards/global-buildings/work/pause-evening-20261023.json`; if it is absent or reports failure, inspect the helper log before starting anything. This document records the **sleep request**, not proof that sleep or all checks have already completed.

All three owned terrain preview servers on 8083–8085 are stopped. Both complete regional original ABT runs, the tiny compatibility run and the point-placement diagnostic are terminal; every private PostgreSQL cluster and owned cgroup was stopped. Failed OOM/timeout test units retain history but have no live workers. The unrelated system PostgreSQL service is unchanged. No Windows restart, WSL reconfiguration or global land-cover restart was requested.

The read-only committed-assembly audit verifies SQLite quick-check, every committed owner tile-content digest, every durable evidence hash and all 21 current frozen building pins. The unfinished owner stays outside the assembly until the normal manager validates and ingests it. Its successful generation/measurement is checked separately before the automatic sleep helper marks it complete. No live partial database is treated as a static full-output hash.

## Resume tomorrow

1. Read the local final pause receipt/helper log and observe actual processes. If a writer/helper is still live, do not start another manager or kill a PID from this note.
2. Keep the existing plan, partial assembly, source manifests, frozen building profile and **all 21 pins unchanged**. No hardware/path/signature migration is needed for ordinary sleep.
3. Resume with the original launcher after the user asks to continue. It verifies/skips committed owners, validates/ingests the pending successful archive, then proceeds at the original resource settings:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-BuildingShards.ps1 `
  -Plan test-output/building-shards/global-buildings/plan.json `
  -Output test-output/candidates/global-buildings.mbtiles `
  -WorkDirectory test-output/building-shards/global-buildings/work `
  -RawManifest test-data/prepared/overture-inputs/global/manifest.json `
  -Threads 12 -Heap 4g -ReserveFreeGiB 64 -MaximumScratchGiB 16 -MaximumOutputGiB 64
```

4. Verify a new owner commits and all 21 pins still match. If the pending generation failed, preserve it and inspect the final receipt before attempting normal resume; do not delete/quarantine files blindly.
5. Continue from [complete regional oracle results](regional-landcover-oracle-operations.md). Resource-tier execution now works, but regional fidelity fails: 412 reference-only / 245 candidate-only polygon instances and 11 differing label instances. Begin with the retained tiny actual label graphs/original point expectations. No point-placement fix or new converter run on that diagnostic was completed before the sleep request.

Current converter artifact remains `b48cebec77285a7f47d089243a7ab6692cf0990b61e24838a797622740f3f51e`; the independent building job keeps **de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715**. The last checks pass 65 Python tests, unchanged Java 191 and Node 39. All new code, manifests, raw diagnostic input and handover notes are preserved in Git; terminal native archives/receipts and local helper status remain under the ignored evidence directories. The full global basemap goal is paused at the user's request, not completed.
