package org.releasablebasemaptiles.rbt.layers;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * Versioned, upstream-authored cartographic overrides. These never authorize geometry
 * repair or depend on an input hash. Exact ID predicates intentionally match SQL 026:
 * city/town branch only; there is no upstream name/location guard to invent locally.
 * Missing IDs emit nothing. Retagging to another place kind bypasses these overrides.
 */
public final class CartographicPlacePolicy {
  public static final String RELEASE = "ABT-2.2.0";
  public static final String COMMIT = "9f1f2a3e90176be19f5b8acc398a1123bb140654";
  public static final String SOURCE = "rbt-schema/carto_sql/026_places.sql";
  public record Entry(long osmId, String upstreamName, Integer capital, boolean suppress) {}
  private static final List<Entry> ROWS = List.of(
    new Entry(60715062L,"Bujumbura",2,false),
    new Entry(266478791L,"La Paz",2,false),
    new Entry(26576175L,"Rangoon/Yangon",2,false),
    new Entry(50794342L,"Colombo",2,false),
    new Entry(1776467369L,"Cotonou",1,false),
    new Entry(313764484L,"Sucre",1,false),
    new Entry(315390382L,"Nay Pyi Taw",1,false),
    new Entry(301351574L,"Gitega",1,false),
    new Entry(4415037938L,"Lobamba",1,false),
    new Entry(1046100133L,"Abidjan",1,false),
    new Entry(2872238032L,"Putrajaya",1,false),
    new Entry(235857686L,"The Hague",1,false),
    new Entry(32675806L,"Cape Town",1,false),
    new Entry(26938845L,"Bloemfontein",1,false),
    new Entry(3275779630L,"Sri Jayewardenepura Kotte",1,false),
    new Entry(12350920517L,"Greater Tunb duplicate",null,true));
  private static final Map<Long,Entry> BY_ID;
  static {
    var index=new LinkedHashMap<Long,Entry>();
    for(var row:ROWS) if(index.put(row.osmId(),row)!=null) throw new ExceptionInInitializerError("Conflicting cartographic ID "+row.osmId());
    BY_ID=Map.copyOf(index);
  }
  private CartographicPlacePolicy() {}
  public static List<Entry> entries() { return ROWS; }
  public static Integer capital(long id, boolean cityOrTown) {
    var entry=cityOrTown?BY_ID.get(id):null;
    return entry==null?null:entry.capital();
  }
  public static boolean suppress(long id, boolean cityOrTown) {
    var entry=cityOrTown?BY_ID.get(id):null;
    return entry!=null && entry.suppress();
  }
}
