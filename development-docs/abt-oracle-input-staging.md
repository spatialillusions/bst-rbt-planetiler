# Frozen inputs for the first actual upstream oracle

**Later 23 October checkpoint:** [WSL/original Imposm operations](wsl-imposm-oracle-operations.md) supersedes the pre-restart readiness statements below. Ubuntu now runs; the identical bundle verifies in Linux; normal original ABT-generated Imposm import resolves the two ambiguous relations as valid polygons. A separate full 54-case source fixture yields two retained / 52 rejected targets. Component, import and Java pilot evidence stay distinct from still-pending complete ABT SQL/export/tile execution.

23 October 2026. Implements an initial part of **ORACLE-02** in the [ABT/WSL plan](abt-oracle-and-upstream-regression-plan.md). Actual upstream execution, PostgreSQL/PostGIS, complete tile-family fixtures, shared auxiliary datasets and upstream change detection remain open. The full goal remains all 59 non-contour layers and a verified global basemap.

## What exists

- [Fixture manifest](../config/abt-oracle-fixtures.json): immutable ABT/Imposm commits, raw input path/bytes/SHA, case scope, relation IDs and checks still required from the actual executors.
- [Staging and verification command](../scripts/stage-abt-oracle.py): standard-library Python, checksum-bound copies into a fresh directory under `test-output`, with a read-only verification mode after relocation.
- [Six offline controls](../test/tooling/test_abt_oracle_staging.py): identical raw input, relocation, changed bytes/receipts/revisions, invalid/traversing paths, duplicate IDs, budget failure, original drift, existing output protection and failed receipt rejection.

The initial case, `landcover-duplicate-edges`, contains the exact complete raw PBF for relations **21369761 and 21409253**: 1,354 bytes, 114 nodes / 14 ways / two relations, SHA `6dafe8433f3030382b57117a5a3e98d23eaa744ccb7efdb9b9991368ade97544`. The [source audit](landcover-simplification-and-source-audit.md) established its reference completeness. It preserves duplicate member occurrences. Native libosmium and our SDK reject these objects; **the original Imposm result remains unresolved**. The fixture has no accepted geometry or source waiver.

This case targets relation assembly before mappings/SQL/export. Auxiliary inputs and tile zooms are inapplicable to this component test. That does not establish auxiliary or global context completeness for later tile-family cases. The initial validator deliberately accepts only this explicit assembly scope; extend its schema and tests when adding raw mapping, SQL/export or complete ABT cases. Do not label a component result a full pipeline test.

Pinned upstream identities are ABT `7117cab284c90e975eacc3908c583587b3024748` and Imposm `3d25f252a2d7627e1a2600b281c46cc8ec183698`. Their binaries, native dependencies and actual import settings still need execution receipts. A source commit string alone is not proof that those tools ran.

## Phase I1 — Stage and verify the shared bytes

- [x] Define the raw case without deriving expected output from converter geometry.
- [x] Stage exact bytes and copy the original manifest verbatim; retain the manifest SHA and input hashes.
- [x] Verify the staged bundle against the original manifest, including after relocation on Windows.
- [ ] Verify that same bundle inside the installed Linux distro and record its Python/kernel/distribution identity.

From the Windows repository root:

```powershell
.tools\geo\python.exe scripts/stage-abt-oracle.py `
  --case landcover-duplicate-edges `
  --output-directory test-output/abt-oracle/staging/FRESH_CASE
.tools\geo\python.exe scripts/stage-abt-oracle.py `
  --case landcover-duplicate-edges `
  --verify-staged test-output/abt-oracle/staging/FRESH_CASE
```

The actual retained bundle is `test-output/abt-oracle/staging/landcover-duplicate-edges-v1`. Its manifest SHA is `1d2445b7e42454cff467ff03cab49f82eeb080440d7517ccf5cda417f8797681`. A successful receipt says **`staged-inputs-only`**, with `executionPerformed=false` and `parityAccepted=false`. This cannot be consumed as successful pipeline or family output.

[Retained evidence](evidence/abt-oracle-staging-20261023.json) records the actual staged input/receipt/manifest identities, six focused controls and the complete passing **53 Python / 31 Node** checks. The unchanged Java artifact retains its prior 165-test pass. Actual Linux verification and original execution remain false in this evidence.

Inputs must match the declared source bytes before staging and during the bounded copy. Partial copies/failures retain a failed receipt and cannot verify. The command rejects existing output directories, unknown/mutable upstream identities, unrecognized case scope, path escapes and staged-file or manifest drift. Output stays below `test-output`; verification is read-only and can inspect a copied case directory elsewhere. Defaults are a 128 MiB input budget and 64 GiB free-space reserve; larger cases require an explicit, bounded budget. Nothing is downloaded and no service/installer runs.

Both future execution adapters must verify the **same original manifest and staged PBF**, consume that PBF unchanged, and bind its SHA plus manifest SHA to their own receipts. A staged input hash does not certify complete graph parsing, import success, correct tool version or valid output; those are the declared execution checks.

## Phase I2 — Verify inside WSL after the restart/setup

- [ ] Confirm a working distro with `wsl --list --verbose`, a successful launch, `/etc/os-release` and kernel identity. No distro is installed at this checkpoint.
- [ ] Choose a fresh Linux work directory on the distro's Linux filesystem, with its backing storage on D:. Copy only the tiny case bundle for this first test.
- [ ] Run read-only verification with Python 3.11 or newer inside Linux against the same repository manifest, not a freshly downloaded source.

For example, after the distro is ready, the following is a **planned Linux check**, not an executed result:

```bash
oracle_case_dir="$HOME/abt-oracle-cases/landcover-duplicate-edges-v1"
test ! -e "$oracle_case_dir" || exit 1
mkdir -p "$(dirname "$oracle_case_dir")"
cp -a /mnt/d/GitHub/bst-rbt-planetiler/test-output/abt-oracle/staging/landcover-duplicate-edges-v1 "$oracle_case_dir"
python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/stage-abt-oracle.py \
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-oracle-fixtures.json \
  --case landcover-duplicate-edges --verify-staged "$oracle_case_dir"
```

Keep PostgreSQL/Imposm caches and Linux scratch off the Windows-mounted filesystem. The tiny interchange PBF can be copied and hash checked; there is no need to duplicate the whole planet to begin this case.

## Phase I3 — Execute and compare the original behavior

- [ ] Run the pinned original Imposm assembler/import path with unchanged raw coordinates/member order and actual configured gap threshold; record native GEOS/PROJ identities and exact commands.
- [ ] Run Planetiler from the identical PBF, with its artifact SHA and compatibility/node-encoding mode recorded. Keep its current failure visible; it is not the expected upstream truth.
- [ ] Retain per-source input members, assembled ring starts/order, raw geometry WKB/CRS, errors and any repaired output. Inspect actual emitted rows, not exit status alone.
- [ ] Classify the two results. If Imposm retains usable polygons where the SDK fails, add independently expected fixtures and implement that port. If it also rejects, document exact source-specific proof before considering a narrowly scoped review.
- [ ] Add shared auxiliary inputs and larger complete-context cases for actual SQL/export/Tippecanoe comparisons, then demonstrate old/new upstream discovery with the frozen inputs. ORACLE-02–07 remain open until their full gates pass.

## Restart readiness snapshot

The user's restart question prompted a **read-only live snapshot**, `test-output/restart-readiness-20261023-v1.json`. It records 523 transactionally committed building owners / 1,702,950 tiles and verifies all **19** active building pins. It explicitly says `rebootSafe=false`, `jobsStopped=false` and `hostRestartScheduled=false`. Process creation/commands and counters are observations, never permission to kill a later process reusing a PID.

After reviewing the proposed action, the user explicitly selected **Keep current jobs running**. Both managers remain active; restart/WSL installation is deferred. The steps below apply only if a later explicit restart request changes that decision.

Before an explicitly requested restart, stop the building manager using the existing [controlled pause/recovery procedure](building-ownership-operations.md), allow its current owned generation to finish where practical, then audit all committed content/evidence and record actual pause state. Land cover has no mid-run resume: preserve its logs/source/audit/work and stop its verified owned tree; a later attempt needs fresh work/output paths. Stop recorded comparison servers only after matching their PID/config. Verify every relevant writer is absent before rebooting. This snapshot does not replace that quiescent audit or perform any stop/restart.
