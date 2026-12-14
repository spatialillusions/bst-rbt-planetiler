package org.releasablebasemaptiles.rbt;

/** Separate admission for ingestion/water and the later GEOS landcover phase. */
final class LandcoverWorkerBudget {
  static final long MIB = 1024L * 1024;
  static final long WORKER_BYTES = 2048 * MIB;
  static final long OVERHEAD_BYTES = 2048 * MIB;
  static final long WATER_RESERVE_BYTES = 6144 * MIB;
  static final int DEFAULT_SOURCE_WORKERS = 2;
  static final int MAXIMUM_WORKERS = 8;

  private LandcoverWorkerBudget() {}

  static long sourcePhaseBytes(int sourceWorkers, boolean water) {
    return OVERHEAD_BYTES + sourceWorkers * WORKER_BYTES + (water ? WATER_RESERVE_BYTES : 0);
  }

  static long landcoverPhaseBytes(int workers) {
    return OVERHEAD_BYTES + workers * WORKER_BYTES;
  }

  static int select(long memory, long heap, int processors, int renderThreads, int joinThreads, Integer explicit) {
    long headroom = memory - heap - OVERHEAD_BYTES;
    int memoryWorkers = (int) Math.min(MAXIMUM_WORKERS, Math.max(0, headroom / WORKER_BYTES));
    if (explicit != null) {
      if (explicit < 1 || explicit > MAXIMUM_WORKERS)
        throw new IllegalArgumentException("Landcover native workers must be 1..8");
      if (explicit > joinThreads)
        throw new IllegalArgumentException("Landcover native workers exceed --join-threads");
      if (explicit > memoryWorkers)
        throw new IllegalArgumentException("Heap plus requested landcover native workers exceed geometry job planning budget");
      return explicit;
    }
    if (memoryWorkers == 0) throw new IllegalArgumentException("Render memory cannot accommodate heap and a landcover native worker");
    int cpuWorkers = Math.max(1, Math.min(processors, renderThreads) / 2);
    return Math.min(Math.min(cpuWorkers, joinThreads), memoryWorkers);
  }
}
