# Building checkpoint recovery after the shared Java migration

23 October 2026. The restart preserved the original global building output. Its previous manager had stopped because the account-wide Java migration changed two pinned helpers. Recovery is complete; use the ordinary manager to resume, rather than replaying the historical migration.

## Completed recovery

- [x] Verify all 526 committed owners, tile-content digests and historical evidence hashes against the saved pause receipt.
- [x] Compare all 431 files in the portable and shared JDK trees. Both are byte-identical Temurin 25.0.4.1+1; tree SHA-256 `e912e176999eaf0c5f8d1e50198d1c36d54c031203f3171ac01c7e7f4a67412d`.
- [x] Save and verify a complete 14,429,556,736-byte pre-migration database backup outside the active work directory. SHA-256 `c455a47a745e6646857b8903e203063383727b8288ccc3ac943419a9c6c95ab0`.
- [x] Verify all 512 raw-source sizes/mtimes and source receipt hashes. This step does not repeat the full 276 GB source hashing.
- [x] Validate pending owner `z5_x16_y14` with the original frozen profile and identical shared runtime. Commit its 45,653 owned tiles under the original signature before migrating the signature.
- [x] Replace only the reviewed hashes for `Use-Toolchain.ps1` and `build-building-shards.py`; add pins for their two shared-runtime resolver dependencies. Transactionally retain the original signature and migration history. All 21 resulting pins are bound to the new signature.
- [x] Reopen and verify all committed content and historical evidence: **527/1,024 owners, 1,857,941 tiles, 14,775,943,168 bytes**.
- [x] Pass all 58 Python tooling tests, including five migration controls covering drift, settings, backup prerequisites, transaction rollback, replay rejection and content preservation.
- [x] Observe newly generated and committed owners after normal manager startup: **553/1,024 at 15:34 UTC**, 26 additional owners since recovery; all 21 pins still match. [Resume evidence](evidence/building-resume-after-wsl-20261023.json).
- [ ] Complete all owners and the existing final family QA/publication gates.

## Resume without changing the experiment

The original frozen profile remains SHA-256 `de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715`. Settings remain 12 threads, 4 GiB heap, 16 GiB maximum scratch, 64 GiB maximum output and 64 GiB free-space reserve. Do not edit pinned helpers, inputs or the frozen artifact while the manager runs. New basemap development may use separate artifacts and outputs.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-BuildingShards.ps1 `
  -Plan test-output/building-shards/global-buildings/plan.json `
  -Output test-output/candidates/global-buildings.mbtiles `
  -WorkDirectory test-output/building-shards/global-buildings/work `
  -RawManifest test-data/prepared/overture-inputs/global/manifest.json `
  -Threads 12 -Heap 4g -ReserveFreeGiB 64 -MaximumScratchGiB 16 -MaximumOutputGiB 64
```

Inspect the new `test-data/download-logs/building-shards-run.json`, verify its PID command line/creation time, and follow its recorded logs. Startup verifies the existing database and all completed owners before generating another owner; a quiet verification period is expected. Observe progress and recheck pins before reporting a successful resume.

Recovery artifacts are in `test-output/building-recovery/shared-java-20261023-v1/`: `migration.json`, full database backup, pending-shard validation and migration progress. The signature history binds a canonical transaction-payload hash, which is distinct from the finalized JSON receipt's file hash. The original 526-owner pause receipt remains historical evidence and must not be reused to migrate the already transitioned database.

The migration tool is `scripts/migrate-building-shared-java.py`, with transaction logic in `scripts/lib/building_java_migration.py`. It deliberately requires a fresh record directory and narrowly scoped helper differences. Do not use it as a general-purpose pin override. The cancelled land-cover run remains stopped and requires a fresh work/output directory for a future attempt.
