# Europe area/waterway member recovery

25 October 2026. The previous goal turn completed automatic concurrency, Windows/Linux hardware detection and offline build qualification (commit `0ef5688`). This turn makes source-recovery progress: a batched diagnostic now handles mapped area and waterway members together, and its native publication/cache/recovery path is tested. Complete Europe source publication and geometry generation remain unproven.

## Preserved input and the actual gaps

The original same-planet extraction is preserved at `test-output/extraction/europe-v1/country.staging.osm.pbf`: **42,914,522,479 bytes**, SHA256 **`0d08b5b8c9855e0b9a67d577d34c316cbc42f8f1becdd06dbffba53ee50bd06d`**. Native node-reference checks pass. The required-member checker found:

- Area relations **21396460** and **21396535** both reference missing outer way **1559121277**: two occurrences, one distinct way.
- Waterway relation **10755270** has twenty missing required ways.
- Combined recovery target: **three relations / 21 distinct ways**. Its selected relations contain **178 distinct required way IDs**, including present members that must be checked to reproduce the gap inventory.

The parent is the unchanged 94,983,340,321-byte September planet, SHA256 `bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`. The audited recipe remains [`config/europe-validation.json`](../config/europe-validation.json). Do not replace it with a newer planet or re-extract the already verified staging file.

## New implementation and its limits

[`diagnose-country-members-batched.py`](../scripts/diagnose-country-members-batched.py) leaves the legacy river-only diagnostic unchanged. Its portable inventory logic lives in [`member_gap_inventory.py`](../scripts/lib/member_gap_inventory.py). Large scans apply native entity/ID filters, so Python receives only selected records. It reads selected country relations together, checks all their required ways in one country scan, selects all original parent relations in one native invocation, and recovers all missing ways/nodes together.

The diagnostic independently verifies the same checker/rule/source identities and requires **exhaustive** audit examples. The existing checker's examples are capped at fifty occurrences per kind; a truncated report rejects rather than silently recovering an incomplete set. Other bounds are 100 selected relations, 10,000 total relation members/required way IDs, 10,000 missing ways, 64-MiB relation/supplement transports, 250,000 supplement objects/references and 2-GiB total diagnostic work. Larger inventories need an explicitly tested spill/batch tier.

Area membership follows the exact frozen mapped-area predicates and every required way role. Waterway membership follows the actual mapping and empty/`main_stream` roles, including mapped `type=route` relations. Duplicate occurrences remain counted; shared way recovery is deduplicated by typed identity. Selected relation version, ordered tags/members and other OSM metadata must match the original parent exactly. Native recovery retains source tags and referenced nodes, and complete typed overlap/content checks run before a successful supplement receipt.

I/O threads are selected from actual CPU affinity/quota, capped automatically at sixteen, with PBF parsing enabled. `OSMIUM_POOL_THREADS` is an explicit optional integer override (1–32). The request/receipt records the original requested setting, detected resources and actual child environment. The private job cap, host-free guard and disk/transport bounds remain separate enforcement. Ordinary tiny fixture tests use a 512-MiB private cap; the actual planet diagnostic uses 8 GiB. Windows has the qualified large-data runtime/supervisor; portable inventory/receipt tests also run on Linux, while full Linux native execution remains subject to the [platform plan](hardware-portability-and-offline-plan.md).

The [osmium getid manual](https://docs.osmcode.org/osmium/latest/osmium-getid.html) specifies that exit 1 can indicate either missing IDs or a processing error. The diagnostic never accepts it as success. A separate original-gap finding requires a completed native scan, explicit missing-way IDs matching the independently read output, retained native logs and the pinned parent identity. It writes `parent-missing-ways.json` and **does not write a successful supplement receipt**. An arbitrary I/O/read failure is not evidence that the original planet lacks an object. No original gaps are waived or silently removed.

`complete-country-members.py` now accepts only the exact legacy command or the exact new batched command with its matching receipt kind and recorded I/O policy. It retains every previous native extraction, same-parent, overlap, object-count, reference, publication and cache gate. Supervisor proof must still bind the configured interpreter and all three input/work arguments. Unknown scripts, changed paths/kinds or inconsistent I/O settings reject.

## Completed tests

- **167 complete Windows Python tests pass**, with zero skips, including the old diagnostic/completion controls.
- Four new portable inventory/receipt tests pass under actual WSL Python. Its three native-supervisor tests are explicitly skipped there; this is not Linux-native qualification.
- Actual mixed area/waterway fixture recovers exactly two missing ways and their four nodes, preserving versions, tags, node order, duplicates/shared-member counts and an identical overlapping node.
- A real original-parent dangling way and a same-ID/different-version relation both reject before publication. Incomplete/capped audit examples, mismatched source/rules, unknown supervisor commands and inconsistent thread settings reject.
- Both legacy and batched recovery run through a real smart-extraction parent gap, complete native merge/object conservation, unchanged cache, changed budgets, final-sidecar recovery and verified-merge checkpoint resume.
- No Java, SDK or Node production code changed. Their preceding qualified artifacts remain unchanged; these source tests do not establish new tile/visual parity.

Full-suite command/report/log: `test-output/europe-member-batch-tooling-v1/`. Do not edit its executed driver or replace its completed evidence.

[Frozen qualification and timestamped live-admission evidence](evidence/europe-member-batch-20261025.json) distinguishes completed tests/original relation matches from the still-running dependency recovery. Mutable worker logs, partial supplements and live state files are not completed-product artifacts.

## Actual admitted Europe job

The immutable executed supervisor is `test-output/europe-member-batch-v1/launch.py`; request/pins are in `launch.json`. Live observations are `launch-state.json`, `resource.json` and `diagnostic/native-run.json`, with native output under `diagnostic/`. Supervisor process telemetry samples real command/creation identity, thread counts, CPU and host memory/pagefile usage. The first country scan observes 24 process threads including support threads, with the selected native pool of sixteen.

Admission: **8-GiB aggregate committed memory**, **three-hour diagnostic deadline**, **8-GiB host-free stop guard**, **144-GiB reserved free disk**, **2-GiB diagnostic work**, and the bounded inventory/transports above. The full 32-GiB kernel-test slot finished before launch. No Europe geometry build is admitted by this job.

```powershell
Get-Content test-output/europe-member-batch-v1/launch-state.json
Get-Content test-output/europe-member-batch-v1/stdout.log -Tail 12
Get-Content test-output/europe-member-batch-v1/diagnostic/native-run.json
```

Revalidate the current tool handle and actual process command/creation times before acting. Old PIDs/state snapshots are observations, never authority to restart/stop an unrelated process. Never start a duplicate because a polling call timed out. **Do not edit pinned diagnostic/inventory/completion/context/helper/runtime bytes while this job is live.** Fresh trials use fresh work/output/receipt namespaces.

## Junior phases and exit checks

- [x] **EM-01:** Implement bounded, exact mapped-area/waterway inventory reproduction; shared ways, duplicate occurrences and route-role semantics have independent controls.
- [x] **EM-02:** Batch native selections/recovery with hardware-selected I/O and runtime/code provenance. Check original relation identity and exact supplement content, limits and overlap. Keep the old river-only producer unchanged.
- [x] **EM-03:** Qualify both producer-command kinds through actual native publication, cache and interruption recovery. Pass the complete Python suite before the real diagnostic.
- [ ] **EM-04:** Finish actual Europe diagnostic. Verify terminal supervisor/kernel resource receipts, all frozen pins, exact original relation matches and all 21 recovered ways/nodes. A live stage or a partial PBF is not a successful supplement.
- [ ] **EM-05:** If an object is absent from the original parent, preserve exact native source-quality evidence and compare the relevant original ABT behavior on a bounded fixture. Do not fabricate an object, drop a relation or claim zero missing members. A source-quality policy, if needed, requires explicit typed provenance and independently verified original eligibility; it cannot be a generic bypass.
- [ ] **EM-06:** After a complete authenticated supplement, admit fresh completion with source/output/work bounds large enough for the real 40-GiB input. Verify original extraction receipt, overlap, exact object-count union, sorted single-snapshot output, full node and mapped area/waterway checks, immutable evidence, final publication and cache. Keep the original extraction and failed reports intact.
- [ ] **EM-07:** Freeze the completed source's actual counts/identity/footprint and largest-group/resource measurements; only then admit Europe dam/core/land-cover/cemetery/building/merge stages using [EP-06–08](europe-admission-and-thread-budgets.md). Full Europe geometry/native/context/style and planet acceptance remain open.

The intended next completion recipe, **after EM-04 succeeds and fresh admission**, is:

```powershell
.tools/geo/python.exe scripts/complete-country-members.py `
  --config config/europe-validation.json `
  --base-work test-output/extraction/europe-v1 `
  --diagnostic-work test-output/europe-member-batch-v1/diagnostic `
  --diagnostic-resource test-output/europe-member-batch-v1/resource.json `
  --output test-data/extracts/europe-processing-v1.osm.pbf `
  --work-directory test-output/extraction/europe-completed-v1 `
  --memory-mib 8192 --maximum-seconds 21600 `
  --maximum-output-gib 64 --maximum-work-gib 128 --maximum-context-gib 16 `
  --reserve-free-gib 64 --additional-reserved-gib 80
```

This command is a handover recipe, not evidence that completion ran. Recheck current source/supplement identity, free capacity and live writers first. Record any explicit native I/O environment in the new admission request. The next controller-wide I/O-policy adoption must preserve signed execution settings and old completed producer bytes.
