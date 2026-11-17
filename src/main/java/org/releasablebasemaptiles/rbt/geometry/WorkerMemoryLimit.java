package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.Map;

/** A worker-owned Windows job. The handle stays open until this process exits. */
final class WorkerMemoryLimit {
  private final MemorySegment job;
  private final MethodHandle query;

  WorkerMemoryLimit(long bytes, boolean aggregate) throws Exception {
    if (!System.getProperty("os.name").startsWith("Windows") || ADDRESS.byteSize() != 8) {
      throw new IOException("Qualified native workers require Windows x64");
    }
    var kernel = SymbolLookup.libraryLookup("kernel32", Arena.global());
    var create = bind(kernel, "CreateJobObjectW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    var current = bind(kernel, "GetCurrentProcess", FunctionDescriptor.of(ADDRESS));
    var set = bind(kernel, "SetInformationJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    var assign = bind(kernel, "AssignProcessToJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    query = bind(kernel, "QueryInformationJobObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    try (var arena = Arena.ofConfined()) {
      job = (MemorySegment) create.invokeExact(MemorySegment.NULL, MemorySegment.NULL);
      if (job.address() == 0) throw new IOException("Cannot create native worker job");
      MemorySegment limits = arena.allocate(144, 8);
      int flags = aggregate ? 0x2200 : 0x100;
      limits.set(JAVA_INT, 16, flags);
      limits.set(JAVA_LONG, aggregate ? 120 : 112, bytes);
      if ((int) set.invokeExact(job, 9, limits, 144) == 0 ||
          (int) assign.invokeExact(job, (MemorySegment) current.invokeExact()) == 0) {
        throw new IOException("Cannot apply native worker kernel memory limit");
      }
      var state = snapshot();
      if (!state.get("limitFlags").equals((long) flags) ||
          !state.get(aggregate ? "aggregateCommitLimitBytes" : "processCommitLimitBytes").equals(bytes)) {
        throw new IOException("Native worker kernel limit differs from request");
      }
    } catch (Throwable error) { throw asException(error); }
  }

  Map<String,Long> snapshot() throws Exception {
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(144, 8);
      if ((int) query.invokeExact(job, 9, state, 144, MemorySegment.NULL) == 0) throw new IOException("Cannot query worker memory limit");
      return Map.of("limitFlags", Integer.toUnsignedLong(state.get(JAVA_INT, 16)),
        "processCommitLimitBytes", state.get(JAVA_LONG, 112), "aggregateCommitLimitBytes", state.get(JAVA_LONG, 120),
        "peakProcessMemoryUsedBytes", state.get(JAVA_LONG, 128), "peakJobMemoryUsedBytes", state.get(JAVA_LONG, 136));
    } catch (Throwable error) { throw asException(error); }
  }

  static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor descriptor) {
    return Linker.nativeLinker().downcallHandle(symbols.find(name).orElseThrow(), descriptor);
  }

  static Exception asException(Throwable error) {
    if (error instanceof Error fatal) throw fatal;
    return error instanceof Exception exception ? exception : new IOException(error);
  }
}
