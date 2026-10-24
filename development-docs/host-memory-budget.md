# Memory budget for the upgraded 64 GB host

24 October 2026. The user confirmed that installed RAM increased from 32 GB to 64 GB and authorized using more of it. Windows reports **68,260,876,288 physical bytes**, approximately **63.6 GiB usable**. Use this host for future admissions; historical 32-GB budgets are not a hardware restriction. See the [planet resource goal](planet-hardware-goal.md).

## Budgets for fresh heavy runs

| Scheduling mode | Java heap | Planning allowance for the whole primary job | Other build allowance | Windows/apps/cache headroom |
| --- | --- | --- | --- | --- |
| Sweden or larger experiment while the building coordinator runs | **24 GiB** | **32 GiB**, including heap, native workers, direct buffers and mapped resident pages | **10 GiB reserved** for the building tree | **16 GiB reserved** |
| One heavy Europe/planet stage, other heavy jobs stopped or finished | **36 GiB**, only after preflight | **44 GiB**, including heap and other memory | No other heavy build or large WSL run | **16 GiB reserved** |

The planning totals are 58/60 GiB, below the measured usable RAM. Heap is **included** in the job allowance, not added again. These figures are initial budgets, not measured peak requirements or a performance result. Reserve more for apps/other workloads if the launch-time sample warrants it. Do not overlap the primary allowance with a separate large WSL/original-ABT run. Higher worker counts require their own native-memory assessment.

Apply the heap explicitly on a **fresh signed run**, using the existing independent-family `-Heap 24g` / `--heap 24g` options, or `RBT_HEAP=24g` scoped to an appropriate direct managed launch. Do not globally change the environment or rewrite helper defaults: small regression fixtures do not need large heaps. The future complete-country runner must record its chosen budget in its own provenance.

Whole-job allowances in this table are **planning reservations**, not newly enforced kernel limits. The currently tested private Windows wrapper accepts at most **16 GiB aggregate committed memory**; it cannot enforce the proposed 32/44-GiB tier yet. Implement and test a versioned larger resource tier or wait until the active country pins can safely change before admitting a run that requires that enforcement. Commit limits, resident working sets and physical-memory headroom are different measurements; retain all relevant evidence.

Before a fresh heavy launch:

1. Inspect actual host available physical memory, commit/pagefile use, WSL and concurrent owned/unowned workloads. Admit only one primary heavy job, with the selected reservations and disk limits.
2. Record heap, aggregate/native allowances, threads, mapped stores and the effective resource-enforcement mechanism in the run signature/receipt. Reject ignored options. Retain the physical-memory stop guard and measure the whole process tree.
3. Compare the new run with unchanged small exact-output controls. Extra RAM is a capacity/runtime adjustment; it does not authorize dropping source data, changing geometry eligibility or silently relaxing fidelity gates.
4. Measure memory, paging, elapsed time and scratch/output peaks. Increase beyond the initial 24-GiB heap only when observed allocation/GC/native requirements justify it and the concurrency reservation still fits. The exclusive 36-GiB tier is not automatically admitted by this document.

## Existing jobs at this checkpoint

The Sweden native extraction retains its signed **12-GiB aggregate commit cap**, **8-GiB minimum host-free guard** and frozen recipe/helpers. It has entered the third/final Osmium pass. The separate building coordinator retains its signed **4-GiB Java heap** and frozen profile; latest observed progress is **831/1,024 owners**. Live records supersede those observations.

A host sample observed approximately **44.5 GiB available physical memory**, 30% load, and a 4-GiB pagefile with 74 MiB in use. This is one sample, not a peak or an isolated benchmark. No evidence from that sample justifies discarding/restarting the ongoing extraction or changing the building signature. Neither job was restarted or given a different live limit by this policy update. Their receipt integrity and recovery boundaries remain intact.

The new budgets apply at the next appropriate fresh heavy-run boundary. No new Sweden tile, Europe or planet build was launched by this update.
