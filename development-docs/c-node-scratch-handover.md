# Separate C: node scratch: implementation and handover

26 October 2026 local date. The [actual SDK lookup replay](node-lookup-replay-handover.md) supports using C: for temporary node storage. This change implements and qualifies that path in a **new opt-in Windows launcher**. Permanent inputs, output archives, joins and native geometry work stay under D: geodata. No new Europe or planet build is accepted by these controls.

## Decision and measured basis

On this host C: is a SK hynix PC801 1-TB NVMe; D: is a Crucial P3 Plus 4-TB NVMe. The [DiskSpd report](c-vs-d-storage-performance.md) records repeated queued 4-KiB reads around 174k versus 88k IOPS. More relevantly, the original SDK getters replay 1,021,903 references from 100,000 actual Europe highway ways against the same node data:

| Sparse node store | Threads | First traversal | Immediate repeat |
| --- | ---: | ---: | ---: |
| D: | 1 | 50.838s | 0.110s |
| C: | 1 | 21.907s | 0.107s |
| D: | 8 | 16.968s | 0.073s |
| C: | 8 | 3.871s | 0.054s |
| D: | 20 | 97.780s | 0.070s |
| C: | 20 | 2.649s | 0.069s |

First-traversal cache state is uncontrolled. D: varies considerably, and twenty threads do not consistently beat eight. These are getter timings with every result checked, excluding geometry, joins and rendering. They justify the C: scratch option; they do not establish a whole-build speedup or a drive fault. See the replay report for physical I/O windows, raw counters and limitations.

## Implemented interface

Use `scripts/run-rbt-cache-launch-v2.py`. The old V1 launcher, resource policies, SDK and approved profile artifacts remain unchanged. V2 imports the same qualified policy, registry, clean-file preparation, asynchronous manager and observer. It constructs the exact approved RBT Java invocation itself; requests cannot supply arbitrary commands, classpaths, registries, evidence or `temp-nodes` overrides.

Copy a completed V3 request from the frozen evidence as a template, change every output/receipt/scratch path to a **fresh namespace**, and set:

```json
{
  "schema": "rbt-cache-launch-v2",
  "nodeScratch": {
    "root": "C:/Users/BlackMoon/AppData/Local/bst-rbt-planetiler/NEW-BUILD-NAME",
    "minimumFreeBytes": 68719476736,
    "maximumBytes": 68719476736
  }
}
```

This is a **fragment**, not a complete request. All V1 fields remain mandatory, with `schema` updated and mandatory `nodeScratch` added. Its value may be `null` to retain the D: work-root default. Obtain the local application-data directory from the host; do not hardcode this user's account path on another computer. The example 64-GiB node maximum is illustrative: size admission for the chosen source/store, including growth margin. It is not sufficient for the retained 113.65-GB Europe array store. The observed 47.27-GB stock sparse store is evidence for planning, not a guarantee for every source/profile/version.

The launcher adds `--temp-nodes=<root>/node.db` using the pinned SDK's existing option. Output, `tmpdir`, geometry-repair directory and the finish-render work retain their generated D: paths. Actual Java arguments and `output.mbtiles.build.json` arguments are both checked. Sorted tables admit their values file and bounded key-file names; array/sparse admit only their exact node file. The registry remains in the owned D: work root, while clean-file admission uses the independently owned node root.

Additional reviewed scalar options are `region`, `max-join-records`, `max-dam-dependency-records` and `max-airport-matches`. This is not full managed Europe integration: auxiliary inventories and profile-bound contexts still need explicit verification.

## Storage bounds and ownership

Both roots must be fresh and disjoint from one another, repository sources and consumed inputs. The node option cannot point at retained data: SDK startup/factories delete or truncate that path. Each newly created root gets an ownership marker and a retained directory handle. The handle requests directory-list/read-attribute access, shares read/write and denies delete sharing. Actual native controls verify that children can be written/deleted, root rename fails with WinError 32 and marker tampering rejects.

Volume identity uses the resolved directory, Windows volume GUID, serial and filesystem. Only local fixed NTFS volumes are admitted. Directory/file identity, volume and marker are rechecked during supervision. Windows APIs describe [mount-point resolution](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-getvolumepathnamew), [volume GUID lookup](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-getvolumenameforvolumemountpointw), and [access/sharing modes](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-createfilew). Native results, rather than API assumptions alone, qualify the handle choice.

Admission groups roots by actual volume GUID. For roots on one volume, sum declared maxima and use the larger free-space floor. Distinct volumes must each fit their own declared maximum plus floor; free space on D: cannot compensate for a full C:. Runtime free-space checks and independent background root scans continue, followed by fresh post-exit scans. Scans run in parallel for separate roots and have a 15-second operation deadline. Quotas are **sampled logical file sizes**, not atomic filesystem quotas or an inter-process disk reservation service. Sparse array length counts against its declared quota even when physical allocation is smaller.

The unchanged aggregate memory cap, host/concurrent reservations, heavy-job slot, host policy, process identity, deadline, pin audits and nested process cleanup remain active. Initial/final source hashes use four readers. Neither a drive change nor file size authorizes the cache exception.

## Qualification results and preserved failures

Final native matrix V3 completes in **34.031s**, aggregate peak **1,380,769,792 bytes** under eight GiB:

- Eight complete archives pass full parallel QA and zero processing/SDK geometry failures. D-default, C-sparse, C-sorted and C-Maven parks all retain SHA `7734ba9000addc3421eb0b9f852924eefa95ed04af09c85ae8677a16db7ee613`. Precision retains `caa11f7a1cfa5842a129b0babc4f5cc505f84e5e7d4f1704f38780f1ee36f7b1`; mixed 57-layer control retains `b0f7a1521d4ba598de1c97ad4acfc79d1a9b80880bef2b88331df5020deec8e2`.
- A 100,000-way high-ID fixture produces identical D-sorted/C-array archives: **5 tiles / 500,000 instances**, SHA `ae107605863c0779fb282f34b09184f8ecd67b68a99bd9407ff06dd649f93489`. Its C: file reaches **9,663,676,416 bytes**, but the actual SDK maps only the final 32-MiB segment. The original producer, registry, claim, clean-file preparation and observer bind that actual C: file; one prepared file and one safely retired view are recorded. The last measured lower bound is **4,096 resident bytes**, not nine GiB. This control does not qualify the cache exception. Actual available RAM remains above 50 GiB.
- Four storage rejections cover node quota, work quota, impossible node-volume free floor and impossible declared node peak. A second contained control completes in **6.515s**, peak **671,137,792 bytes** under eight GiB: a generous-cap success plus five failures for wrong source hash, actual overall deadline, native allocation under a 512-MiB cap, injected policy rejection and injected cache-preparation deadline. Both injection helpers exist only in generated tests. Every launched child has a terminal exit, zero nested processes and no cleanup errors. Raw peak counters are preserved without claiming byte-exact cap precision.
- Actual C:/D: directory guards pass mutation/rename/tamper checks. **323 Windows tests** pass in **117.709s**; the eight-GiB wrapper completes in **118.656s**, peak **418,807,808 bytes**, actual exit zero. Thirteen new recipe/per-volume tests also pass on Linux/WSL. Linux helper tests do not qualify this Windows-only launcher or Linux native conversion.

Preserve the V1 matrix failure: two archives already pass, then the harness tries to hash node files deleted by the original SDK on normal completion. Fresh V2 corrects the expectation and passes. A separate original root test reveals that an attribute-only directory handle allows rename; access-mode probes reproduce this on C: and D:. Retain its moved disposable directory and failure. Before changing maintained code, freeze its source. The corrected handle includes `FILE_LIST_DIRECTORY`; fresh root V2 and complete matrix V3 qualify that correction. Old executed scripts/snapshots are never edited or rerun in place.

## Junior implementation and verification phases

- [x] **CS-01:** construct the SDK node path separately from output/joins/native work, with strict fresh-root/input exclusion and approved-command construction.
- [x] **CS-02:** bind both root identities and actual NTFS volumes; sum same-volume peaks, enforce independent floors/quotas and final scans.
- [x] **CS-03:** prove actual C: argument consumption, original SDK registry/preparation/retirement, complete archive equality and parallel full QA across both profile build paths.
- [x] **CS-04:** qualify rename/tamper, storage, deadline, source-pin, commitment and injected policy/preparation rejection; retain all failed attempts and original sources.
- [ ] **CS-05:** qualify adaptive hot-region/early-stop observation. The current observer's prefix budget can miss a hot tail in a large node file. Count actual unique verified pages only; pilot samples cannot be extrapolated into the eight-GiB cache lower bound. Preserve old observer/manager versions.
- [ ] **CS-06:** integrate a fully recorded Europe recipe: validate every actual auxiliary dependency, refresh profile/mode-bound dam/source contexts, qualify JVM memory return and demonstrate core source/output conservation. Keep C: node quota/free-floor sizing explicit and use a fresh namespace. Then run the complete Europe core and independent full QA.
- [ ] **CS-07:** finish Europe land cover, parallel building export, cemetery assembly, complete 59-layer/native/style/absence checks and largest groups; admit planet only after capacity/output evidence. Full Linux native/offline deployment remains separate.

For a fresh bounded reproduction, use the retained V3 `qualify.py` and rejection/root drivers as templates, update all namespaces, and run heavy controls through `scripts/run-windows-large-job.py` with their explicit limits/deadlines. Run `python -m unittest discover -s test/tooling -p test_*.py -v` under its eight-GiB wrapper; run the new 13 helper tests with WSL Python separately. Verify actual subprocess exits, terminal receipts, full archive SHA/QA, final registry retirement, all source pins and all 21 legacy building pins. Record elapsed time and peak commitment. Do not reuse partial feature stores or promote these fixture controls to ABT/Europe/planet parity.

[Frozen source, native controls, failures, regression and legacy-pin evidence](evidence/c-node-scratch-20261026.json) contains exact recipes, commands, logs and source snapshots. Existing published maps, retained large stores, SDK/profile artifacts, stable target and legacy helpers stay intact.
