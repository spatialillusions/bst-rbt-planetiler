# Managed render scratch volumes

The optional public `bst.rbt.render/v1` request member `scratchVolumes` uses
`bst.rbt.scratch-volumes/v1`. It may contain `node`, `join`, or both:

```json
{
  "scratchVolumes": {
    "schema": "bst.rbt.scratch-volumes/v1",
    "node": {
      "root": "C:\\Users\\USER\\AppData\\Local\\Temp\\bst-rbt-planetiler\\RUN\\node",
      "capacityBytes": 214748364800,
      "minimumFreeBytes": 107374182400
    },
    "join": {
      "root": "D:\\geodata\\Temp\\bst-rbt-planetiler\\RUN\\join",
      "capacityBytes": 107374182400,
      "minimumFreeBytes": 107374182400
    }
  }
}
```

Sizes are illustrative; qualify the actual machine/source budget. Existing
requests retain their existing placement when this member is absent. Roots
must be absolute physical paths, mutually disjoint and separate from render
work, checkpoint storage and every source/prepared context. Fresh roots must
be absent or empty. Missing parent trees are created on execution, never by
preview. An owner receipt binds each root to one render work directory; a held
lock excludes concurrent leases. Each actual producer attempt gets a unique
child directory and an identity-bound lease marker. Only those child directories
are retired after worker terminal closure. Checkpoints remain under producer
work and are never included in the separate-volume cleanup.

Admission groups declared node/join capacities plus existing work scratch and
archive budgets by the actual Java `FileStore`, summing capacities and taking
the largest physical reserve on each store. Independent path names on C: are
one demand. C: and D: are separate demands. A same-plan resume checks actual
reserves without requiring the original complete fresh allocation again.
During execution the supervisor checks each admitted store's physical reserve;
exceeding a planning capacity is not itself a runtime failure condition.

Managed public renders reject an inherited nonblank `PLANETILER_TEMP_NODES`.
Declare its admitted node allocation in `scratchVolumes.node` instead. The
supervisor passes an explicit SDK `--temp-nodes` file path and optional
`--rbt-join-scratch-dir`. The latter changes only the RBT join database root and
keeps it outside the SDK temp directory, which the SDK clears at startup.
Per-attempt paths are excluded from checkpoint source fingerprints.

Each attempt retains `scratch-volumes.json` (per-role placement and aggregate
store admission) and `scratch-volumes-cleanup.json` (retiring/retired, exact
leased paths and reclaimed bytes). The existing SDK `scratch-cleanup.json`
remains separate. Unexpected links, changed ownership identity or traversal
outside a lease fail closed and retain the affected scratch for diagnosis.
Root owner/lock metadata remains small and allows identical same-run retries.

Windows producer supervision also retains `kernelFinal`, queried from the
original still-open `WorkerMemoryLimit` job after worker shutdown. It includes
exact final limit flags, process/aggregate commit limits and process/job peaks;
`kernel` remains the initial admission snapshot. This does not substitute a
working-set sample or a new job's counters for the original kernel evidence.

Focused fixtures: `ManagedScratchVolumesTest`, `PublicRenderTest`, and
`ProducerRunTest`. Planet-scale admission and memory budgets still require
machine qualification; these changes do not authorize a full planet run.
