# Country retry after Windows file-cache pressure

24 October 2026. The 64-GB host supports the qualified **24g heap / 32-GiB aggregate committed-job tier**. Concurrent scanning of the complete 44-GB building archive exposed a separate constraint: system file-cache residency consumes physical RAM outside that private committed-job limit. Preserve the existing host guard and schedule these scans separately from primary generation.

## Observed failure and its limits

Fresh core v3 stopped at **14:03:12 UTC**, after **912.813 seconds**, because the expanded worker reported **`Expanded worker reached host physical-memory headroom`**. Its sampled minimum available physical memory was **8,119,771,136 bytes**, below the configured **8 GiB** floor. Peak committed job memory was **13,619,572,736 bytes**; this was not the 32-GiB job cap or a Java heap exception. The partial output is only 20,480 bytes and has no successful build/core publication. Preserve it and the failed resource/native/log records.

The earlier land-cover v2 handoff observed the exact core handle ending and correctly **did not start land cover** when successful core publication was absent. Its failed `handoff-state.json` is retained. Do not describe that staged country run as live.

An OS performance-counter observation after the stop showed **38,930,063,360 bytes** of `SystemCacheResidentBytes`, with only **14,968,000,512 committed bytes** system-wide. The building manager had read approximately 38.9 GB at that point. Later, residency fell to about 8.8 GB and available physical memory recovered to about 48.1 GB while its read counter continued increasing. This makes file-cache pressure a strong observed contributor; it is not a complete causal trace of every physical page or proof about the earlier unexpected restart.

[Microsoft's cache troubleshooting guidance](https://learn.microsoft.com/en-us/windows-server/administration/performance-tuning/subsystem/cache-memory-management/troubleshoot) describes how large/random file reads can retain cache pages and recommends addressing access patterns in the application. [Process memory-priority guidance](https://learn.microsoft.com/en-us/windows/win32/api/processthreadsapi/nf-processthreadsapi-setprocessinformation) offers a possible future application-level experiment. Neither global cache configuration nor process/thread priority was changed here.

## Safe scheduling and recovery

- [x] Keep the failed core v3 and unstarted land-cover v2 handoff evidence unchanged. Preserve the 203-test renderer repair and all 2,181 unchanged regional tile payloads.
- [x] Let the existing supported building recovery continue. It has reached **`CACHED owner 1024/1024`**, proving that its initial SQLite quick-check, full owner payload-digest scan and all committed evidence checks passed before that log point. The coordinator still performs another complete contents check, final metadata, full archive QA, archive hashing and supported publication. All 1,024 cached owners alone do not prove final acceptance.
- [x] Prepare fresh core v4 work/output, with unchanged country source, CC5 profile, review configuration and v3 dam context. Keep **24g / 32 GiB / four workers**, all source/geometry/disk limits and the runtime 8-GiB free-memory floor.
- [x] Prepare fresh land-cover v3 work/output with the isolated renderer artifact **`03d4893f8b3de474aba3887de789772f19401c8bb84d994c5d034a2e5fb35e51`**, unchanged country source/upstream options and the same 24g/32-GiB tier.
- [x] Start the one-shot serial coordinator **PID 4660**, under `test-output/sequential-country-retry-v1/`. It holds the observed building manager **7588** process handle and validates its exact creation time. Its **135 frozen pins** cover required helpers, sources, profiles, commands and controls. Inspect actual processes and `state.json`; PIDs here are snapshots.
- [x] Observe the actual restarted full building validator **Java PID 4500**, launched **14:07:48 UTC**. In the supported coordinator's execution order, reaching this stage proves that both full committed-payload scans, every owner evidence check and final metadata completed. At 14:12:58 UTC the host had **55,134,769,152 bytes available physical RAM** and only **350,584,832 resident system-cache bytes**, after the Python assembly connection closed. These are snapshots; the new complete archive scan is still running and not accepted.
- [ ] Wait for the building manager to terminate successfully and verify supported publication, the expected signature, all 1,024 owners, **4,542,765 tiles** and the hashed full-QA receipt. This is a scheduling gate: the supported builder already hashes the archive during publication, so the coordinator deliberately avoids an additional 44-GB read at this point.
- [ ] Require **40 GiB available physical memory** before starting core v4. Wait at most one hour for headroom; otherwise stop with evidence and start no primary. The existing exclusive job slot and runtime guards still apply.
- [ ] Require successful core v4 generation, complete resource proof, full QA, `.core.json` publication, exact archive hash and unchanged evidence. Failure stops the sequence.
- [ ] Recheck frozen pins and 40-GiB admission headroom before starting land-cover v3. Require successful aggregate resource proof, full QA and `.family.json` publication. The scoped empty-command repair still needs its actual country result.
- [ ] Continue full country assembly, all 59 layer-ledger rows, original small/US/context controls, five-style review, Europe and planet acceptance. No scheduling or structural-QA milestone waives fidelity gates.

## Paths and reproducible commands

| Stage | Command/records | Output |
| --- | --- | --- |
| Building recovery | `test-output/restart-recovery-20261024-v1/building.command.json`, stdout/stderr; existing building work/native/progress | `test-output/candidates/global-buildings.mbtiles`, plus `.build.json` and full-QA receipt |
| Serial coordinator | `test-output/sequential-country-retry-v1/{chain.py,request.json,run.json,state.json,stdout.log,stderr.log}` | Coordinates only; does not generate or promote archives itself |
| Core v4 | `test-output/country-core-runs/sweden-v4/{command.json,run.json,stdout.log,stderr.log,work/}` | `test-output/candidates/sweden-core-v4.mbtiles` and `.core.json` |
| Land cover v3 | `test-output/country-family-runs/sweden-landcover-upstream-v3/{command.json,run.json,stdout.log,stderr.log,resource.json}`; work under `test-output/independent-families/sweden-landcover-upstream-v3/` | `test-output/candidates/sweden-landcover-upstream-v3.mbtiles` and `.family.json` |

The exact argument lists are saved before launch. For a manual core retry use the [core operations command](country-core-operations.md), selecting fresh paths after failure. The land-cover command is the earlier [repair recipe](landcover-empty-command-repair.md) with the v3 paths above. Never run either alongside the serial coordinator without first verifying that it and its owned workers are terminal. A restart requires fresh process/record/source inspection; a timeout alone never authorizes a duplicate writer.

[Headroom failure and scheduling evidence](evidence/country-cache-headroom-20261024.json) pins the failed resource/logs, preserved observations and staged commands. The [empty-command repair evidence](evidence/landcover-empty-command-20261024.json) remains valid, but its initial queued-v2 status is historical and superseded by this document.
