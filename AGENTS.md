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

See [artifact retention and cleanup](development-docs/artifact-retention-and-cleanup.md) for current dispositions and evidence.
