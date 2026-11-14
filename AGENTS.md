# Working rules for this repository

## Artifact lifecycle

The user explicitly requires ongoing cleanup so generated artifacts do not fill C: or D: (26 October 2026). Treat cleanup as part of completing or abandoning each run, rather than a separate task requiring another request.

- Give generated data an owned work root and a retention purpose before creating it. Check peak disk requirements and free-space reserves before large operations.
- After a producer is authoritatively terminal, preserve its useful logs, commands, versions/hashes, receipts and minimal reproducer, then remove disposable SDK node/feature/sort stores, benchmark copies and other non-resumable scratch.
- Do not keep every failed run's bulk data indefinitely. Retain a large diagnostic file only for a named unresolved check, with its owner/reason and deletion condition recorded. Prefer one canonical store per necessary data/encoding variant over repeated full copies.
- Protect running processes' files, shared/raw/prepared inputs, published maps, meaningful comparison baselines, recovery data still needed, and artifacts required by retained archive/provenance consumers. Revalidate process identity; stale lock/status files are insufficient.
- Resolve exact cleanup targets within explicitly owned scratch roots; reject junction/symlink traversal and paths outside those roots. Verify identities and retain a deletion journal. Do not broadly delete `D:\geodata`, repository roots or unknown files.
- Record reclaimed space and remaining large-artifact purposes in the checkpoint. Do not present intentionally pruned historical scratch as still available to old reproduction commands; those commands may require fresh regenerated inputs.
- New long-running tools should arrange terminal cleanup from the outset, including failure paths. Keeping bulk scratch for debugging should be an explicit, documented exception.

## Repository hygiene

- Put fixed-run controllers, captures and one-off analysis scripts in that run's ignored owned artifact root. Keep reusable entrypoints and libraries in the repository; extract shared helpers rather than importing them through historical run controllers.
- Curate commits around maintained implementation, meaningful regression tests/minimal fixtures and concise current documentation. Archive obsolete experiment versions and full chronological logs with recoverable source/provenance before retirement; do not blanket-stage every diagnostic file.
- Do not move or remove sources named by a running workflow's bindings. Finish authoritative closure first, check actual runtime/recipe consumers, and verify the changed clean build after consolidation.
- Before creating a generated work root inside a checkout, verify that `git check-ignore` excludes it. Prefer owned roots outside the repository. Do not force-add generated stores or use broad staging without reviewing the paths; interrupted staging can leave enormous unreferenced Git objects even without a commit.
- Keep the versioned `.githooks/pre-commit` guard enabled with repository-local `git config core.hooksPath .githooks`. It rejects generated datasets/work directories and staged blobs above 10 MiB, with a 1 MiB exception for deliberate minimal fixtures under `test/fixtures` or `src/test/resources`. Ignore rules prevent ingestion; the hook is an additional commit gate, not a replacement for them.

See [artifact retention and cleanup](development-docs/artifact-retention-and-cleanup.md) and [current priorities and deferred work](development-docs/planet-mapbundle-next-steps.md) for current dispositions and evidence.

## Producer distributions

- Keep this repository independently buildable, with its dependency and installation instructions here. Publish its compiled executable or JAR under its own `dist/` directory, with checksum and source metadata. Downstream mapbundle orchestration references that artifact.
- Use the installed Java toolchain and explicitly configured Python environment. Preserve active runtime bindings when updating build outputs.
