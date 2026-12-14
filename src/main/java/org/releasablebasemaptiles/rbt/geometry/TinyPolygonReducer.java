/*
 * Adapted from felt/tippecanoe clip.cpp at 4f2621186acfec33b63ddf636f665623c0fef2dd.
 * Copyright (c) 2022, Protomaps LLC
 * Copyright (c) 2014, Mapbox Inc. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without modification,
 * are permitted provided that the following conditions are met:
 * - Redistributions of source code must retain the above copyright notice,
 *   this list of conditions and the following disclaimer.
 * - Redistributions in binary form must reproduce the above copyright notice,
 *   this list of conditions and the following disclaimer in the documentation
 *   and/or other materials provided with the distribution.
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import java.util.List;

/** Raw signed-world-coordinate kernel; the cemetery renderer experiment is opt-in.
 * One instance owns one ordered tile stream's accumulator; outer/hole state resets per feature.
 * Run after clipping and before simplification, output-grid quantization and coalescing.
 */
public final class TinyPolygonReducer {
  public static final int MOVE_TO = 1, LINE_TO = 2;
  static final int MAXIMUM_COMMANDS = 1_000_000;
  private static final double MAX_EXACT_DOUBLE = (1L << 53) - 1;
  private static final long LIMIT = 1L << 39;
  public record Command(int operation, long x, long y) {
    public Command {
      if ((operation!=MOVE_TO && operation!=LINE_TO) || x < -LIMIT || x >= LIMIT || y < -LIMIT || y >= LIMIT) throw new IllegalArgumentException("Expected a signed 40-bit move/line coordinate");
    }
  }
  public record Result(List<Command> commands, boolean stillNeedsSimplification, boolean reducedAway, double accumulatedArea) {}
  private final double pixel;
  private double accumulatedArea;

  public TinyPolygonReducer(int zoom, int detail, double tinySize, double initialArea) {
    if (zoom<0 || zoom>24 || detail<0 || zoom+detail>32 || !Double.isFinite(tinySize) || tinySize<=0 || tinySize>32 || !Double.isFinite(initialArea)) throw new IllegalArgumentException("Invalid tiny-polygon kernel configuration");
    pixel = (1L << (32-detail-zoom)) * tinySize; accumulatedArea = initialArea;
  }

  public Result reduce(List<Command> input) {
    if (input.size()>MAXIMUM_COMMANDS) throw new IllegalArgumentException("Tiny-polygon input exceeds the coordinate budget");
    var output = new ArrayList<Command>(); boolean includedLastOuter = false, simplify = false, reduced = false;
    double threshold = pixel*pixel;
    for (int start=0;start<input.size();) {
      if (input.get(start).operation()!=MOVE_TO) throw new IllegalArgumentException("A polygon ring must start with move-to");
      int end = start+1; while (end<input.size() && input.get(end).operation()==LINE_TO) end++;
      double area = signedArea(input,start,end);
      if (area!=0) {
        if ((area>0 && area<=threshold) || (area<0 && !includedLastOuter)) {
          accumulatedArea += area; reduced = true;
          if (area>0 && accumulatedArea>threshold) {
            var first = input.get(start);
            // Preserve C++ expression order and truncation towards zero. The
            // draw bitfield narrows the generated integer coordinates to 40 bits.
            output.add(square(MOVE_TO,first.x()-pixel/2,first.y()-pixel/2));
            output.add(square(LINE_TO,first.x()-pixel/2+pixel,first.y()-pixel/2));
            output.add(square(LINE_TO,first.x()-pixel/2+pixel,first.y()-pixel/2+pixel));
            output.add(square(LINE_TO,first.x()-pixel/2,first.y()-pixel/2+pixel));
            output.add(square(LINE_TO,first.x()-pixel/2,first.y()-pixel/2));
            accumulatedArea -= threshold;
          }
          if (area>0) includedLastOuter = false;
        } else {
          output.addAll(input.subList(start,end)); simplify = true;
          if (area>0) includedLastOuter = true;
        }
      }
      // A zero-area ring neither emits nor changes the previous-outer state.
      start = end;
    }
    return new Result(List.copyOf(output),simplify,reduced,accumulatedArea);
  }

  private static Command square(int operation, double x, double y) {
    return new Command(operation,((long)x<<24)>>24,((long)y<<24)>>24);
  }

  public static double signedArea(List<Command> geometry, int start, int end) {
    if (start<0 || start>=end || end>geometry.size()) throw new IllegalArgumentException("Invalid ring range");
    long bx = geometry.get(start).x(), by = geometry.get(start).y(); double area = 0; boolean overflow = false;
    for (int i=start;i<end;i++) {
      var point = geometry.get(i); var next = geometry.get(start+(i-start+1)%(end-start));
      area += (double)(point.x()-bx)*(double)(next.y()-by); if (Math.abs(area)>=MAX_EXACT_DOUBLE) overflow = true;
      area -= (double)(point.y()-by)*(double)(next.x()-bx); if (Math.abs(area)>=MAX_EXACT_DOUBLE) overflow = true;
    }
    area /= 2;
    if (overflow) {
      double scaled = scaledArea(geometry,start,end);
      if ((area<0 && scaled>0) || (area>0 && scaled<0)) area = -area;
    }
    return area;
  }

  private static double scaledArea(List<Command> geometry, int start, int end) {
    long bx = geometry.get(start).x(), by = geometry.get(start).y();
    for (long scale=2;scale<(1L<<30);scale*=2) {
      double area = 0; boolean again = false;
      for (int i=start;i<end;i++) {
        var point = geometry.get(i); var next = geometry.get(start+(i-start+1)%(end-start));
        area += (double)((point.x()-bx)/scale)*(double)((next.y()-by)/scale);
        if (Math.abs(area)>=MAX_EXACT_DOUBLE) { again = true; break; }
        area -= (double)((point.y()-by)/scale)*(double)((next.x()-bx)/scale);
        if (Math.abs(area)>=MAX_EXACT_DOUBLE) { again = true; break; }
      }
      if (!again) { area /= 2; return area*scale*scale; }
    }
    throw new IllegalStateException("Tiny-polygon signed-area scaling exhausted its original range");
  }
}
