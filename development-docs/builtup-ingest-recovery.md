# Built-up ingest checkpoint and join recovery

Normal `prepare-abt220-auxiliary.py` writes `urban-ingest.json` after the full urban-opening ingest is committed and before component discovery begins. The checkpoint binds the complete source extract and its extraction receipt, scientific producer code, upstream commit and component vertex policy. Its ordered logical digest covers every feature ID/WKB and Rtree bound. Mutable `seen`, queue and pending indexes are excluded so later component progress preserves the checkpoint's validity.

An explicit recovery copies the verified store with SQLite backup to a fresh owned store. It resets every `seen` value and removes the old queue and pending indexes, then regenerates all component outputs through the normal indexed discovery and geometry workers. Previous component output is regenerated in full. The input store remains read-only. Existing output directories and destination stores are rejected.

```powershell
python scripts/prepare-abt220-auxiliary.py --context <source-context> --extract <source-context>/test-data/prepared/overture-landcover.fgb --output <fresh-owned-output> --ingest-receipt <urban-ingest.json> --workers 1 --max-in-flight-bytes 2147483648
```

For `--request`, add `ingest_receipt` as a complete `{path, bytes, sha256}` pin. All source inputs retain their normal pins and complete verification. The new `prepared.json` records the recovery receipt pin and the resulting ingest checkpoint. The new checkpoint retains the scientific producer identity and points to the recovery receipt as evidence. Normal source input checks, geometry policies and downstream output checks apply during recovery.

## Legacy committed ingest

The original implementation committed its complete transformed feature store before creating the component queue. A closed consistent store from that implementation can receive an explicit ingest attestation. Preserve the original database and optional rollback journal. Create and open a separate owned copy to apply any SQLite recovery before attesting it. The controller must verify that the producing workflow has authoritatively closed and that the source lineage and terminal evidence correspond to this store.

```powershell
python scripts/prepare-abt220-auxiliary.py --attest-ingest-request <attestation-request.json>
```

The request has the following shape. Every pin contains the resolved path, byte count and SHA-256.

```json
{
  "schema": "bst.abt220.ingest-attestation-request/v1",
  "store": {"path": "<consistent-owned-copy.sqlite>", "bytes": 0, "sha256": "<sha256>"},
  "source": {
    "extract": {"path": "<extract.fgb>", "bytes": 0, "sha256": "<sha256>"},
    "extract_receipt": {"path": "<extract.fgb.source.json>", "bytes": 0, "sha256": "<sha256>"}
  },
  "producer_code": {"path": "<preserved-original-abt220_geometry.py>", "bytes": 9254, "sha256": "cbb1c206388db2c2c5c18e88d6d37f0b14579a6cdefa3173e61ac8b9132e7c7a"},
  "max_component_vertices": 2000000,
  "closed_evidence": [
    {"path": "<terminal-result.json>", "bytes": 0, "sha256": "<sha256>"},
    {"path": "<sealed-source-prefix.json>", "bytes": 0, "sha256": "<sha256>"}
  ],
  "output": "<fresh-urban-ingest-receipt.json>"
}
```

The attestation validates pinned evidence bytes, the recognized original scientific implementation, complete compatible extraction lineage, supported SQLite schema, contiguous complete feature/bounds IDs and the post-ingest queue marker. It computes the immutable content digest. The controller owns interpretation of its terminal and source-prefix evidence. The producer's attestation request explicitly records that closure claim and retains the evidence pins for review.

Future sources use their own verified extract/receipt pins. Legacy attestation recognizes the documented implementation above. Fresh producer checkpoints carry their pinned scientific implementation without requiring a legacy attestation.

Worker scheduling reserves admitted geometry bytes. Running process workers finish during normal `executor.shutdown(wait=True)` while queued work is cancelled on generator close or failure. Explicit cancellation of a long-running native operation uses the enclosing owned process job. Normal healthy shutdown keeps the repository's production liveness allowance.
