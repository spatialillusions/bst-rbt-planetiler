/*
 * Licensed under the Apache License, Version 2.0.
 * Segment joining ported from Omniscale Imposm3 geom/ring.go at
 * 3d25f252a2d7627e1a2600b281c46cc8ec183698. The pristine source and
 * license are retained in vendor/imposm and META-INF/licenses.
 */
package com.onthegomap.planetiler.reader.osm;

import com.carrotsearch.hppc.LongArrayList;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.geo.GeometryException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.locationtech.jts.geom.Geometry;

/** Original endpoint tie choices and identity deduplication; default-off pilot. */
public final class RbtImposmSegments {
  private RbtImposmSegments() {}
  public static boolean recovery() { return "imposm-recovery".equals(System.getProperty("rbt.multipolygon_segments", "planetiler")); }
  public static boolean enabled() { return "imposm".equals(System.getProperty("rbt.multipolygon_segments", "planetiler")); }
  public static boolean preserveDuplicates() {
    return enabled() || "imposm-duplicates".equals(System.getProperty("rbt.multipolygon_segments", "planetiler"));
  }
  public static boolean useForRelation(boolean duplicateMembers) { return enabled() || duplicateMembers && preserveDuplicates(); }
  private static final int MAX_REFERENCES = 2_000_000;

  /** Imposm normalizes each polygon in the import CRS before its optional buffer(0). */
  public static Geometry makeValid(Geometry world) throws GeometryException {
    Geometry geographic = GeoUtils.worldToLatLonCoords(world);
    if(com.onthegomap.planetiler.RbtNodeCoordinates.enabled()) {
      // Original Imposm repairs its decoded geographic node coordinates. Undo
      // only round-trip ULP drift before topology operations; near-collinear
      // vertices otherwise produce different buffer(0) intersections.
      geographic.apply(new org.locationtech.jts.geom.CoordinateSequenceFilter() {
        public void filter(org.locationtech.jts.geom.CoordinateSequence coordinates,int i) {
          coordinates.setOrdinate(i,0,com.onthegomap.planetiler.RbtNodeCoordinates.recoverDecodedCoordinate(coordinates.getX(i)));
          coordinates.setOrdinate(i,1,com.onthegomap.planetiler.RbtNodeCoordinates.recoverDecodedCoordinate(coordinates.getY(i)));
        }
        public boolean isDone(){return false;}
        public boolean isGeometryChanged(){return true;}
      });
    }
    // geom/geos/geos.go Polygon() calls GEOSNormalize before MakeValid().
    // Preserve multipart order: Imposm's MultiPolygon() does not normalize the collection.
    // Ring start matters to later VW simplification even when source shapes are topologically equal.
    geographic = org.releasablebasemaptiles.rbt.geometry.ImposmPolygonNormalization.normalize(geographic);
    Geometry repaired = geographic.isValid() ? geographic : geographic.buffer(0);
    if (!repaired.isValid()) throw new GeometryException("osm_imposm_make_valid", "Imposm segment pilot buffer(0) did not retain valid polygonal geometry");
    return GeoUtils.latLonToWorldCoords(repaired);
  }

  private static final class Segment {
    private final LongArrayList refs;
    private Segment(LongArrayList refs) { this.refs = new LongArrayList(refs); }
    private long first() { return refs.get(0); }
    private long last() { return refs.get(refs.size() - 1); }
  }

  public static List<LongArrayList> connect(List<LongArrayList> input) {
    long references = 0;
    for (var ids : input) {
      references += ids.size();
      if (references > MAX_REFERENCES) throw new IllegalArgumentException("Imposm segment pilot exceeds two million node references");
    }
    List<LongArrayList> complete = new ArrayList<>();
    List<Segment> incomplete = new ArrayList<>();
    for (var ids : input) {
      var segment = new Segment(ids);
      // Imposm builds already-closed rings before mergeRings.
      if (ids.size() >= 4 && segment.first() == segment.last()) complete.add(segment.refs);
      else incomplete.add(segment);
    }
    var endpoints = new HashMap<Long, Segment>();
    for (var segment : incomplete) {
      if (segment.refs.size() < 2) continue;
      long left = segment.first(), right = segment.last();
      Segment original = endpoints.get(left);
      if (original != null) {
        endpoints.remove(left);
        // If a previously merged ring is closed, both tests could match.
        // Original Imposm prefers its right end; the SDK prefers the left.
        if (left != original.last()) reverse(original.refs);
        appendSkippingFirst(original.refs, segment.refs);
        Segment rightRing = endpoints.get(right);
        if (rightRing != null && rightRing != original) {
          endpoints.remove(right);
          if (right != rightRing.first()) reverse(rightRing.refs);
          appendSkippingFirst(original.refs, rightRing.refs);
          endpoints.put(original.last(), original);
        } else endpoints.put(right, original);
      } else if ((original = endpoints.get(right)) != null) {
        endpoints.remove(right);
        if (right == original.first()) prependSkippingLast(original.refs, segment.refs);
        else {
          reverse(segment.refs);
          appendSkippingFirst(original.refs, segment.refs);
        }
        endpoints.put(left, original);
      } else {
        endpoints.put(left, segment);
        endpoints.put(right, segment);
      }
    }
    // Original Go deduplicates by ring identity. Stable original-input order
    // makes Java deterministic without treating endpoint keys as ring identity.
    Set<Segment> active = Collections.newSetFromMap(new IdentityHashMap<>());
    active.addAll(endpoints.values());
    for (var segment : incomplete) if (active.remove(segment)) complete.add(segment.refs);
    return complete;
  }

  private static void reverse(LongArrayList refs) {
    for (int i = 0, j = refs.size() - 1; i < j; i++, j--) {
      long value = refs.get(i); refs.set(i, refs.get(j)); refs.set(j, value);
    }
  }
  private static void appendSkippingFirst(LongArrayList target, LongArrayList source) {
    int size = target.size() + source.size() - 1;
    if (size > MAX_REFERENCES) throw new IllegalArgumentException("Imposm segment pilot output budget exceeded");
    target.ensureCapacity(size);
    System.arraycopy(source.buffer, 1, target.buffer, target.size(), source.size() - 1);
    target.elementsCount = size;
  }
  private static void prependSkippingLast(LongArrayList target, LongArrayList source) {
    int size = target.size() + source.size() - 1;
    if (size > MAX_REFERENCES) throw new IllegalArgumentException("Imposm segment pilot output budget exceeded");
    target.ensureCapacity(size);
    System.arraycopy(target.buffer, 0, target.buffer, source.size() - 1, target.size());
    System.arraycopy(source.buffer, 0, target.buffer, 0, source.size() - 1);
    target.elementsCount = size;
  }
}
