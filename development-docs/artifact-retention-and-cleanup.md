# Artifact retention and cleanup

Raw inputs belong under their dedicated canonical geodata folders. Producer binaries and native configuration belong under this producer's `dist/`. Published RBT output belongs under `D:/geodata/RBT-BattleStaffTools`.

Disposable processing data belongs under one owned `D:/geodata/Temp/<producer>/<run-id>` directory. Local build/test output uses the producer-owned `local` workspace, recreated by `Use-Toolchain.ps1`. `test-output` points into that workspace. Source data, active processes and published artifacts remain protected during cleanup.

After terminal publication, retain compact source/runtime/command receipts, useful performance logs and minimal unresolved fixtures outside Temp. Retire obsolete data and intermediate copies. Do not follow junctions while measuring or removing a workspace.

Historical controllers, experimental raw-water implementations and chronological records were archived under `D:/geodata/Planetiler/history/abt220-source-integration-20261114`. These snapshots preserve unique source before repository curation. Reproduction of retired workflows requires their archived source and regenerated inputs.
