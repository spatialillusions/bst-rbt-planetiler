# Recovery after the 24 October unexpected restart

**Later capacity observation:** The fresh core v3 subsequently stopped at the host physical-memory guard during building-cache pressure. [Serial retry operations](country-cache-headroom-retry.md) supersede its earlier running status and queue core v4/land cover v3 after complete building QA. The restart evidence and recovery copies below remain historical evidence.

Windows booted again at **13:36:53 UTC**. Kernel-Power event 41 and EventLog event 6008 report an unclean shutdown. The event has bugcheck code zero; it does not establish the cause. Do not attribute this to RAM capacity or the converter without further evidence. The current host exposes **66,661,012 KiB usable physical memory** (about 63.6 GiB).

## Preserved state and recovery rules

- [x] Verify that the old core controller 16976, building manager 21472 and building validator 11968 are absent. A stale running record is not a live process or a successful stage.
- [x] Copy the interrupted records before recovery into `test-output/restart-recovery-20261024-v1/`. Keep the original Sweden v2 paths unchanged. Its `native-run.json`, generation memory receipt, generation stdout and performance metrics contain zero bytes throughout. The copies retain byte counts and hashes in `initial.json`.
- [x] Retain the system events as `system-events.json`. Unrelated providers reuse event IDs; inspect provider names before interpreting an event as a storage fault.
- [x] Verify all **21 frozen building pins** against the prior audited signature. A short read of `_rbt_shards` still reports **1,024 owners / 4,542,765 tiles**, archive size **43,950,268,416 bytes**. That read does not prove payload integrity or final QA.
- [x] Restart the supported building coordinator with the same plan, source, frozen profile, heap and worker settings. New manager **7588**, launched **13:47:50 UTC**, performs its mandatory SQLite quick-check, every committed tile digest, all owner evidence and full final archive QA before publication. Logs and command are in the recovery directory. Preserve the partial archive; do not hash it while the manager is active.
- [x] Start a fresh country core in `test-output/country-core-runs/sweden-v3`, output `test-output/candidates/sweden-core-v3.mbtiles`, using the same country source, CC5 profile, current source reviews and matching v3 dam index. Controller **2404**, launched **13:47:50 UTC**, uses **24g heap / 32-GiB aggregate generation cap / four workers**. Its generation child is Java **21848**. Verify actual processes rather than assuming these snapshot PIDs remain live.
- [ ] Finish building integrity checks, full archive QA and supported publication. No global building success is inferred from the committed-owner count.
- [ ] Finish core v3 generation, resource proof, full archive QA and supported `.core.json` publication. The v2 build manifest reports zero processing failures and a completion time of 13:36:13 UTC, but its destroyed metrics/resource receipts prevent acceptance. Do not manufacture replacements or promote that archive from a later diagnostic scan.

The source-review evidence committed as `4ca1f36` predates the reboot and remains historical evidence. Its “core v2 running” status is superseded by this recovery record. The land-cover encoding failure occurred earlier and is a separate software defect. Final country assembly, original controls, five-style review, Europe and planet gates remain open.
