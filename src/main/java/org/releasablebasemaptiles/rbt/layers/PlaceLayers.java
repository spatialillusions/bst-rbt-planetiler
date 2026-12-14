package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import mil.nga.geopackage.geom.GeoPackageGeometryData;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.TabularReader;

/** 026_places city/town/village ranking and polygon island labels. */
public final class PlaceLayers implements AutoCloseable {
  public record Nga(String ufi, String designation, Integer display, String nameType, int ordinal, double lon, double lat, String conventionalName) {
    public Nga(String ufi, String designation, Integer display, String nameType, int ordinal, double lon, double lat) {
      this(ufi,designation,display,nameType,ordinal,lon,lat,null);
    }
  }
  public record NaturalEarth(String name, String ascii, int rank, long population, double lon, double lat) {}
  private final Map<String, List<Nga>> variants = new HashMap<>();
  private final Map<String, Nga> preferred = new HashMap<>();
  private final List<NaturalEarth> naturalEarth = new ArrayList<>();
  private final Map<String, List<NaturalEarth>> neNames = new HashMap<>();
  private NgaPlaceIndex index;
  static final Set<String> NGA_COLUMNS = Set.of("ufi", "full_nm_nd", "lat_dd", "long_dd", "display", "desig_cd", "name_rank", "nt", "term_dt_f");
  static Nga parseNga(Map<String,Object> row, int ordinal) {
    String display = string(row,"display"), last = display.substring(display.lastIndexOf(',')+1);
    return new Nga(string(row,"ufi"),string(row,"desig_cd"),last.isEmpty()?null:Integer.valueOf(last),string(row,"nt"),ordinal,Double.parseDouble(string(row,"long_dd")),Double.parseDouble(string(row,"lat_dd")), "C".equals(string(row,"nt")) ? nonempty(string(row,"full_nm_nd")) : null);
  }
  public static PlaceLayers load(Path nga, Path ne) throws Exception {
    return load(nga,ne,1_000_000);
  }
  public static PlaceLayers load(Path nga, Path ne, int maximumNgaRows) throws Exception {
    if (maximumNgaRows < 1) throw new IllegalArgumentException("NGA place lookup row budget must be positive");
    var result = new PlaceLayers();
    int[] ordinal = {0};
    TabularReader.read(nga, '\t', NGA_COLUMNS, row -> {
      if (ordinal[0] >= maximumNgaRows) throw new IllegalArgumentException("NGA place lookup row budget exceeded: " + maximumNgaRows + "; use a bounded regional input or implement a disk-backed global name index");
      var entry = parseNga(row,ordinal[0]++);
      if (nonempty(string(row, "term_dt_f")) == null) result.variants.computeIfAbsent(fold(string(row, "full_nm_nd")), key -> new ArrayList<>()).add(entry);
      if ("1".equals(string(row, "name_rank")) && Set.of("C", "N").contains(entry.nameType())) result.preferred.merge(entry.ufi(), entry, (a,b) -> preference(a) <= preference(b) ? a : b);
    },true);
    result.loadNaturalEarth(ne);
    return result;
  }
  public static PlaceLayers loadIndexed(Path index, String expectedSourceSha256, Path ne) throws Exception {
    var result = new PlaceLayers();
    result.index = NgaPlaceIndex.open(index,expectedSourceSha256);
    try { result.loadNaturalEarth(ne); return result; }
    catch (Exception e) { result.close(); throw e; }
  }
  public static PlaceLayers loadNaturalEarthOnly(Path ne) throws Exception {
    var result = new PlaceLayers();
    result.loadNaturalEarth(ne);
    return result;
  }
  private void loadNaturalEarth(Path ne) throws Exception {
    var properties = new java.util.Properties(); properties.setProperty("open_mode", "1");
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + ne, properties); var query = connection.createStatement(); var rows = query.executeQuery("SELECT name,nameascii,rank_max,pop_max,geom FROM ne_10m_populated_places")) {
      while (rows.next()) {
        var geometry = GeoPackageGeometryData.create(rows.getBytes(5)).getGeometry();
        if (!(geometry instanceof mil.nga.sf.Point point)) throw new IllegalArgumentException("NE place is not a point");
        addNe(new NaturalEarth(rows.getString(1), rows.getString(2), rows.getInt(3), rows.getLong(4), point.getX(), point.getY()));
      }
    }
  }
  public void addNe(NaturalEarth entry) {
    naturalEarth.add(entry);
    var keys = new java.util.HashSet<String>();
    for (String value : List.of(fold(entry.name()), fold(entry.ascii()))) {
      keys.add(value);
      for (int i = value.indexOf(','); i >= 0; i = value.indexOf(',', i + 1)) keys.add(value.substring(0, i));
    }
    keys.add(fold(entry.ascii()).replace("ft. ", "fort "));
    keys.add(fold(entry.ascii()).replace("st. ", "saint "));
    keys.add(fold(entry.ascii()).replace("-e-", " "));
    for (String key : keys) neNames.computeIfAbsent(key, unused -> new ArrayList<>()).add(entry);
  }
  static int preference(Nga n) {
    int designation = switch (n.designation()) { case "PPLC" -> 1; case "PPLCD" -> 2; case "PPL" -> 3; case "PPLA" -> 4; case "PPLA2" -> 5; case "PPLA3" -> 6; default -> 7; };
    return (n.nameType().equals("C") ? 0 : 10) + designation;
  }
  static String fold(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
  private static double distance(double x, double y, double a, double b) { return Math.hypot(x-a, y-b); }
  public Nga matchNga(String local, String english, double lon, double lat) {
    if (index != null) return index.match(local,english,lon,lat);
    Nga best = null; double bestDistance = Double.POSITIVE_INFINITY;
    for (String name : fold(local).equals(fold(english)) ? List.of(fold(local)) : List.of(fold(local), fold(english))) {
      for (Nga candidate : variants.getOrDefault(name, List.of())) {
        double d = distance(lon, lat, candidate.lon(), candidate.lat());
        if (d <= 0.5 && (d < bestDistance || d == bestDistance && best != null && candidate.ordinal() < best.ordinal())) { best = candidate; bestDistance = d; }
      }
    }
    return best == null ? null : preferred.get(best.ufi());
  }
  @Override public void close() throws Exception { if (index != null) index.close(); }
  public NaturalEarth matchNe(String local, String english, double lon, double lat) {
    boolean wildcard = java.util.stream.Stream.of(local, english).anyMatch(s -> s != null && (s.contains("%") || s.contains("_") || s.contains("\\")));
    var candidates = wildcard ? naturalEarth.stream() : java.util.stream.Stream.concat(neNames.getOrDefault(fold(local), List.of()).stream(), neNames.getOrDefault(fold(english), List.of()).stream()).distinct();
    return candidates.filter(n -> distance(lon, lat, n.lon(), n.lat()) <= 0.1 && neMatch(n, local, english))
      .min(Comparator.comparingInt((NaturalEarth n) -> exact(n, local, english) ? 0 : 1).thenComparing(Comparator.comparingInt(NaturalEarth::rank).reversed()).thenComparingDouble(n -> distance(lon, lat, n.lon(), n.lat()))).orElse(null);
  }
  private static boolean exact(NaturalEarth n, String local, String english) {
    return fold(local).equals(fold(n.name())) || fold(local).equals(fold(n.ascii())) || fold(english).equals(fold(n.name())) || fold(english).equals(fold(n.ascii()));
  }
  private static boolean neMatch(NaturalEarth n, String local, String english) {
    if (exact(n, local, english)) return true;
    for (String value : List.of(fold(local), fold(english))) {
      if (org.releasablebasemaptiles.rbt.SqlText.like(fold(n.name()), value + ",%") || org.releasablebasemaptiles.rbt.SqlText.like(fold(n.ascii()), value + ",%")) return true;
      for (String expanded : List.of(fold(n.ascii()).replace("ft. ", "fort "), fold(n.ascii()).replace("st. ", "saint "), fold(n.ascii()).replace("-e-", " "))) if (expanded.equals(value)) return true;
    }
    return false;
  }
  public static Integer capital(long id, String english, String raw, boolean major) {
    if ("Taipei".equals(english)) return null;
    Integer override = CartographicPlacePolicy.capital(id, major);
    if (override != null) return override;
    if ("yes".equals(raw)) return 2;
    if (raw != null && Set.of("2", "3", "5", "6").contains(raw)) return Integer.valueOf(raw);
    return "4".equals(raw) ? 3 : null;
  }
  public static int rank(String kind, String english, String rawCapital, Nga nga, NaturalEarth ne) {
    return rank(kind, english, rawCapital, nga, ne, null);
  }
  public static int rank(String kind, String english, String rawCapital, Nga nga, NaturalEarth ne, Integer capital) {
    int r = ne == null ? -1 : ne.rank(); long population = ne == null ? -1 : ne.population();
    if ("Taipei".equals(english) || r >= 14 || nga != null && nga.designation().equals("PPLC") && r >= 13) return 1;
    if (r == 13 || nga != null && nga.designation().equals("PPLC") || "yes".equals(rawCapital) || Integer.valueOf(2).equals(capital) || "Brussels".equalsIgnoreCase(english)) return 2;
    if ("3".equals(rawCapital) && r >= 11) return 3;
    if (r == 12 && !"Irvine".equalsIgnoreCase(english)) { if (population >= 3000000) return 2; if (population >= 1500000) return 3; }
    if (r == 12) return 4;
    if (r == 10 || r == 11) return kind.equals("city") || population >= 400000 ? 5 : 6;
    if (r == 8 || r == 9) return 6;
    if (r == 6 || r == 7) return 7;
    if (r == 5) return 8;
    if (nga != null && nga.display() != null && nga.display() >= 7) return kind.equals("city") ? 8 : 9;
    if (nga != null && nga.display() != null && nga.display() >= 5) return kind.equals("city") ? 8 : 10;
    return kind.equals("city") ? 8 : kind.equals("town") ? 10 : 12;
  }
  public static String conventionalName(String osmName, Nga nga) {
    String conventional = nga == null ? null : nga.conventionalName();
    return conventional != null && !fold(conventional).equals(fold(osmName)) ? conventional : osmName;
  }
  public void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, DirectLayers.Emitter emit) {
    var row = mappings.row("city_point", source);
    if (row != null) {
      String kind = string(row, "place"); boolean major = Set.of("city", "town").contains(kind);
      if (CartographicPlacePolicy.suppress(source.id(), major)) return;
      if (major || Set.of("village", "hamlet", "suburb", "neighbourhood").contains(kind)) {
        var attrs = new LinkedHashMap<String,Object>(); put(attrs, "name", name(row)); attrs.put("class", kind);
        attrs.put("class_rank", switch (kind) { case "city" -> 1; case "town" -> 2; case "village" -> 3; case "suburb" -> 4; case "neighbourhood" -> 5; default -> 6; });
        Integer capital = capital(source.id(), string(row, "name_en"), string(row, "capital"), major);
        put(attrs, "capital", capital);
        put(attrs, "capital_role", Integer.valueOf(2).equals(capital) ? "primary" : Integer.valueOf(1).equals(capital) ? "secondary" : null);
        try {
          var point = source.latLonGeometry().getCoordinate();
          Nga nga = major ? matchNga(string(row, "name"), string(row, "name_en"), point.x, point.y) : null;
          put(attrs, "name", conventionalName(name(row), nga));
          attrs.put("rank", major ? rank(kind, string(row, "name_en"), string(row, "capital"), nga, matchNe(string(row, "name"), string(row, "name_en"), point.x, point.y), capital) : 11);
        } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException(e); }
        emit.emit("place_labels", source, features, attrs);
      }
    }
  }
}
