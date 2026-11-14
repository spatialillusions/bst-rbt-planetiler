# Explicit ice-sheet reader indexing

`scripts/prepared-source-readers.py ice-sheet-index CONTEXT --output RECEIPT`
creates a fresh QIX for the completed `osm_icesheet` shapefile. Supply
`--validation-mode deep` for full member hash readback. The default is routine.
The shared index implementation also maintains the ocean-index entrypoint.

Both inputs require their `.shp`, `.shx`, `.dbf`, `.prj` and `.cpg` members and
completed preparation metadata. Receipts bind the source manifest, original
members, actual validation mode, QIX hash and unchanged feature count. Index
creation rejects an existing QIX. A read-only spatial-filter check verifies the
index before reader inventory is frozen.

New v3 source plans run `ice-sheet-index` after raw preparation and before reader
baseline. Their baseline command includes `--require-ice-sheet-index`, which
rejects a missing QIX and includes its identity in the complete reader inventory.
The index receipt stays beside the reader baseline in the source evidence
directory and is bound by the final `ice_sheet_spatial_index` result field.
This prepares the index before RBT accesses the ice-sheet source. Legacy v1/v2
stage graphs and baseline defaults retain their recorded behavior.

The v3 ABT2.2 graph has 32 stages. Source adoption derives the inherited count
from the actual complete graph. Fresh source workspaces regenerate the index
from their newly prepared shapefile and require no previous Temp tree.
