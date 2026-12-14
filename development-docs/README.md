# Producer documentation

- [Build tiles with your own sources](build-with-your-own-sources.md)
- [Render a planet or country](render-workflow.md)
- [Managed render scratch volumes](managed-scratch-volumes.md)
- [December 9 archive policy comparison](december-9-policy-comparison.md)
- [Prepare sources for all 63 layers](prepare-full-render.md)
- [Verify, download, or extract an OpenStreetMap snapshot](osm-inputs.md)
- [Reuse and share sources offline](reuse-and-share-sources.md)
- [Standalone Java producer](java-standalone-runtime.md)
- [Linux smoke test under WSL](linux-wsl-smoke-test.md)
- [macOS regional fixture qualification](macos-regional-qualification.md)
- [Publication readiness](publication-readiness.md)
- [Windows runtime redistribution inventory](windows-runtime-redistribution.md)
- [Linux DuckDB Spatial source companion](linux-spatial-source-companion.md)
- [GEBCO bathymetry](gebco-bathymetry.md)
- [Build and runtime dependencies](dependencies.md)
- [Contributor build and qualification](developer-build-and-qualification.md)
- [ABT layer register](layer-porting-register.md)
- [Current checkpoint](current-checkpoint.md)
- [Artifact retention and cleanup](artifact-retention-and-cleanup.md)
- [Remaining mapbundle work](planet-mapbundle-next-steps.md)

The historical guides below document earlier qualification and comparison runs. Reproducing retired runs may require archived source and regenerated inputs.

Keep the exact DISDI CLI capture `evidence/installed-runtime-disdi-cli-20261114.json` and the legacy `config/source-geometry-exceptions.json` ledger with the private qualification archive. The DISDI summary preserves its capture's SHA-256, and the legacy Python v1 runner binds the original ledger bytes in its run receipts. The public source archive for new Java renders can carry the portable summaries and regression fixtures. Use [the Java render workflow](render-workflow.md) to bind inputs on the destination machine.

Git archives made from the reviewed source revision omit those two historical files through `.gitattributes`. For example, on Windows use `git archive --format=zip --prefix=bst-rbt-planetiler/ --output=D:/releases/bst-rbt-planetiler-source.zip REVISION` after creating the destination folder. On Linux or macOS, supply a local absolute output path. Review repository history separately before publishing it. [Publication readiness](publication-readiness.md)

- [ABT release review, implementation mapping and WSL verification](abt-upgrade-procedure.md)

- [Node24 matched cartographic renderer](renderer-comparison.md)

- [Matched inputs and WSL ABT execution](wsl-abt-comparison.md)

- [Source curation and JVM migration review](source-curation-and-jvm-review.md)
- [Spatial preparation optimizations and staged Java migration](spatial-performance-and-java-plan.md)
