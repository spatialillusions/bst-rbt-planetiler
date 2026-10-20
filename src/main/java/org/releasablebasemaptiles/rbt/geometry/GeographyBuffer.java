package org.releasablebasemaptiles.rbt.geometry;

import java.util.concurrent.ConcurrentHashMap;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.locationtech.jts.geom.Geometry;

/** Local projected metre buffer, following PostGIS geography's projection/buffer/inverse approach.
 * Compact non-polar features use UTM; polar features use WGS84 LAEA. Bbox-centre selection must
 * still be compared with PostGIS's geocentric-box selection at zone boundaries and the dateline.
 */
public final class GeographyBuffer {
  private GeographyBuffer() {}
  private static final ConcurrentHashMap<String,MathTransform> TRANSFORMS = new ConcurrentHashMap<>();
  public static Geometry buffer(Geometry latLon, double metres) {
    var box = latLon.getEnvelopeInternal(); var centre = box.centre();
    if (box.getWidth() >= 6 || box.getHeight() >= 45) throw new IllegalArgumentException("Wide geography buffer needs a verified PostGIS projection adapter: " + box);
    String key = centre.y > 70 ? "north" : centre.y < -70 ? "south" :
      Integer.toString((centre.y < 0 ? 32700 : 32600) + Math.max(1,Math.min(60,(int)Math.floor((centre.x + 180) / 6) + 1)));
    try {
      MathTransform forward = TRANSFORMS.computeIfAbsent(key, GeographyBuffer::transform);
      return JTS.transform(JTS.transform(latLon,forward).buffer(metres,8),forward.inverse());
    } catch (Exception e) { throw new IllegalArgumentException("Cannot buffer geography in " + key,e); }
  }
  private static MathTransform transform(String key) {
    try {
      var source = CRS.decode("EPSG:4326",true);
      var target = key.equals("north") || key.equals("south") ? CRS.parseWKT(
        "PROJCS[\"WGS84 polar LAEA\",GEOGCS[\"WGS 84\",DATUM[\"WGS_1984\",SPHEROID[\"WGS 84\",6378137,298.257223563]],PRIMEM[\"Greenwich\",0],UNIT[\"degree\",0.0174532925199433]],PROJECTION[\"Lambert_Azimuthal_Equal_Area\"],PARAMETER[\"latitude_of_center\"," + (key.equals("north")?90:-90) + "],PARAMETER[\"longitude_of_center\",0],PARAMETER[\"false_easting\",0],PARAMETER[\"false_northing\",0],UNIT[\"metre\",1]]") : CRS.decode("EPSG:" + key,true);
      return CRS.findMathTransform(source,target,true);
    } catch (Exception e) { throw new IllegalArgumentException("Cannot create geography buffer transform " + key,e); }
  }
}
