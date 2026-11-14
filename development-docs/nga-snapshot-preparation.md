# Frozen NGA snapshot preparation

`scripts/prepare-nga-snapshot.py --request-json JSON` assembles a fresh TSV from
an existing `bst.nga-fresh-snapshot/v1` request. Supply `source_directory`,
`configuration`, `output` and `maximum_output_bytes`. The source contains its
completed download metadata, fixed object-ID snapshot, service metadata and
checksummed compressed pages. The output must be fresh and disjoint.

The producer preserves declared fields, page selection, object-ID order, UTF-8
TSV encoding, coordinate checks, country counts, byte/hash reconciliation,
allocation limits and `bst.nga-fresh-snapshot-result/v1` receipts. It holds the
existing raw snapshot's `download.lock` while assembling. Failed work retains
its diagnostic receipt and partial output for enclosing terminal cleanup.

This command uses Python's standard library. The pipeline invokes it through
its existing source-script BODY wrapper for process ownership and resource
supervision. Frozen legacy plans retain their recorded pipeline NGA adapter.
The snapshot operation itself has no network operation or mapbundle import.

`lib/prepared_source_receipts.py` owns shared file identities, receipt publication
and the input lock. The ocean-index/reader inventory script uses the same receipt
utilities. New source contexts copy both scripts and their helper source closure.
