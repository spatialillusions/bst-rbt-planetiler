# Java regional and planet candidate control

`RegionalRbtControl` owns the metadata actions previously implemented by `scripts/regional-rbt-v2.py`. The maintained caller emits the recipe and supplies `--recipe /absolute/producer-recipe.json`, or sets `recipe_file` in the bound configuration. It runs each command with the isolated producer context as its working directory.

```text
java --enable-native-access=ALL-UNNAMED -cp /absolute/runtime-classpath org.releasablebasemaptiles.rbt.RegionalRbtControl context --configuration /absolute/configuration.json --recipe /absolute/producer-recipe.json --context /absolute/run/context --publication-root /absolute/run/rbt
```

Substitute the classpath using the host platform's classpath separator. The packaged dispatcher may route the same arguments through its `control` command. The other actions retain the original flags. Every action also accepts `--request /absolute/request.json` with snake_case keys corresponding to the flags. `--bounds=west,south,east,north` accepts negative western values safely.

| Action | Required arguments beyond `--recipe` where applicable | Published receipts |
| --- | --- | --- |
| context | configuration, context, publication-root | generated root `namespace-binding.json`, publication `ownership.json` |
| bind | root, configuration, regional-pbf and regional-sha256 or planet-pbf and planet-sha256, parent-sha256, bounds, overture-manifest, node-root, verification-mode | root `source-bindings.json`, `prepared-input-inventory.json` |
| audit | root, family, profile, profile-sha256 | family `result.json` |
| merge-plan | root | root `merge-plan.json` |
| finish | root | root `result.json` |
| publish | root, publication-root | publication `output.mbtiles`, `result.json` |

Context creates the physical owned generated namespace and Windows junction directly through the Windows API. The standalone initializer's empty physical `test-output` directory can be converted into that junction. An existing populated namespace or occupied physical/publication root is rejected. Bind creates fresh family and node directories. These admission actions retain their original fresh-root behavior. A failed partial admission requires diagnosed terminal cleanup before a new admission.

Routine verification inherits digests through unchanged Windows identity under a held read-only handle. Legacy three-field pins receive a streaming digest verification and a durable identity binding once. Prepared manifests, explicit reader members and required/optional Shapefile sidecars retain their original inventory contract. Complete source-repair journals, summary provenance, typed relation outcomes and SDK counters are reconciled during family audit. Explicitly referenced Java native worker/session receipts must be complete, conserve call counts and report `java-ffm/v1`. Enclosing kernel/process lifecycle acceptance remains the controller's responsibility.

Publication streams into bound staging with inline SHA256, fsyncs, and exclusively renames on the publication volume. A completed-copy receipt permits recovery across promotion. A bound interrupted copy restarts from its beginning while holding the source guard. Routine publication avoids a whole-archive readback. Deep publication checks the source's bound digest and performs readback. Original generated archives remain available until the enclosing controller proves closure and permits retirement.

## Frozen canonical raw cohorts

The existing `bst.planet-fresh-source-preparation/v1` envelope may contain `source_cohorts`, an array of ordinary path/size/SHA256 pins for completed `bst.java-static-cohort/v1` receipts. Their raw member receipts must contain SHA256, bytes and the acquisition-time `fileIdentity`.

An external prepared inventory row is admitted only when its role is reader-or-source-member or upstream-lineage and its exact path, digest, size and current guarded identity match a frozen cohort member. Its bound role becomes canonical-raw. This permits direct canonical raw reads. Fresh derived readers and provenance manifests remain inside the same-run preparation context with exact declared generation outputs. Cohort receipts become source-binding dependencies. Existing envelopes retain the original same-context rules.

## Boundaries

Recipe construction and enclosing managed process control remain caller responsibilities. Planet admission still requires the original fully parsed parent receipt and actual completed `bst.managed-stage/v1` preparation proofs. Java control does not interpret historical timeout-only `runtime-profile-transition.json` files. Those frozen historical runs retain their original controller. Fresh Java recipes use empty `native_support.sources` and the packaged Java native workers. The control implementation is bound in source state and checked again by later actions.

Focused fixtures cover the complete routine regional receipt flow, inline publication recovery, immutable namespace/source drift, source-loss rejection, native terminal rejection, and canonical raw cohort conservation. Full archive and reference qualification remain explicit options.
