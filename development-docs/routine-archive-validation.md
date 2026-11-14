# Routine archive validation

New `regional-rbt-v2.py plan` requests default to `verification_mode` equal to
`routine`. Supply `deep` in the configuration for every-tile decode, stored
merge-payload conservation, SQLite integrity scanning and repeated full archive
hashes. Missing mode on previously generated source/admission receipts retains
the historical deep interpretation. Frozen recipe commands and pinned artifacts
continue using their recorded implementation.

The routine validator opens MBTiles schema/metadata and validates declared layer
ownership, zooms, bounds and source-scope metadata. It samples the first and last
coordinate at each declared zoom, with at most 28 tile reads. Each compressed
sample is limited to 8 MiB, decoded samples to 16 MiB, metadata to 256 rows with
bounded text values, and the SQLite queries to a finite VM/time budget. Reports
carry sample counts independently of complete merge tile counters. Geographic
layer absence is permitted. A successful source completion receipt is required
even for an empty family archive.

Producer processing/SDK losses, missing completion, incomplete worker/join
counters, wrong layer ownership and incomplete source-geometry policy evidence
remain fatal. The enclosing source audit retains its existing strict journal
and input/profile reconciliation. Routine merge checks every source as it is
consumed for necessary production, validates addresses and ownership, and
records exhaustion of all four family streams. It avoids a second scan of the
stored merged tiles. The empty-tile-aware v2 codec shares the common merge
implementation. Deep mode retains complete stored-payload conservation.

Routine source/family receipts bind closed file identities. Publication computes
SHA256 inline while copying the closed source to its publication destination.
Subsequent qualification reuses that digest only with the exact published/source
file identities and bound producer receipts. Routine recipe output declarations
contain the small publication receipt. Deep declarations additionally contain
the archive so the existing executor's exhaustive output hashing is retained.

The integrated source builds this validator through the normal producer build.
The fresh source build passed 329 Java tests and the actual routine/deep fixture.
All tile-generating class bytes match the accepted ABT comparison artifact.
Immutable producer distributions remain available under `dist/abt-2.2.0` and
`dist/abt-2.2.0-routine`. New configurations bind the newly published clean-build
artifact and its exact digest. Historical frozen plans retain their recorded
artifact and validation mode.

Focused regressions cover normal plan CLI routine/deep selection, invalid modes,
legacy deep defaults, inline publication identity verification, fatal producer
and incomplete join counters, archive merge ownership/addresses/overflow,
empty tiles and a 40-tile fixture whose unsampled corrupt tile is detected by
deep mode. That deliberate fixture also verifies the routine report's limited
coverage.
