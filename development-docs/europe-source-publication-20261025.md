# Europe source publication: 25 October 2026

The source-only admission is complete. The original supervisor exited successfully, independently consumed the published country receipt, and reran the identical completion command successfully from cache. Final observation: **11:05:43 UTC**. This supersedes the running observations in the immutable [EC handover](europe-completion-and-us-basemap-operations.md), without rewriting that frozen evidence.

- [x] **EC-07:** Complete node, mapped-area and waterway closure checks; full ordering/count/snapshot verification; source publication; independent consumer verification; identical-command cache reuse; terminal supervisor proof.
- [ ] **EC-08:** Attribute the named Washington park/route residuals, six unpopulated layers and broader US cases.
- [ ] **EC-09:** Admit Europe geometry families separately using complete building coverage, auxiliary/global context, largest-group memory and scratch measurements.
- [ ] **EC-10:** Profile and qualify a faster successor to serial source-verification work, preserving its entire verification scope.

Published input: `test-data/extracts/europe-processing-v1.osm.pbf`, **42,914,506,040 bytes**, SHA256 **`bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6`**. Its adjacent `.source.json` is complete. Counts: **4,064,170,411 nodes; 495,174,259 ways; 8,726,461 relations**. Objects are ordered, with no multiple versions. All node references and required mapped-area/waterway member references pass. Recovery adds exactly **1,120 nodes and 21 ways**, conserving all base objects and shared metadata.

The completed supervisor used automatically selected **16 native I/O threads**, with 8-GiB aggregate native-stage caps and explicit disk/deadline guards. Total observed completion, independent verification and cache elapsed time: **4,147.312 seconds**. The minimum observed host free memory was **48,290,365,440 bytes**. This is source preparation performance; it does not measure Europe geometry generation. Python callbacks still serialize parts of verification.

The processing envelope is **[-34, 28.5, 50, 83]**, comparison envelope **[-33, 29, 48, 82.5]**. The physical object bounding box extends worldwide because complete dependency/context objects are retained. Neither that bounding box nor successful required-member closure proves global dissolve, ranking or containment closure. Europe geometry generation and final native/style acceptance remain open.

Terminal evidence is indexed in [the publication receipt](evidence/europe-source-publication-20261025.json). Original executed driver: `test-output/europe-completion-admission-v1/launch.py`; terminal state, verification, cache logs and telemetry are alongside it. Tool session **52716** returned exit code zero and `PASS Europe completed source/cache`. Preserve completed source and receipts; do not repeat extraction or rewrite executed drivers. New geometry/performance trials require fresh work/output namespaces.
