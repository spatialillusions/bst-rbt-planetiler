package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.Bounds;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.geom.Envelope;

/** Exact SDK tile ownership plus buffered source selections for independent buildings. */
public final class BuildingShardPlan {
  private BuildingShardPlan() {}
  static List<Double> coordinates(Envelope e){return List.of(e.getMinX(),e.getMinY(),e.getMaxX(),e.getMaxY());}
  public static Map<String,Object> create(Envelope requested,int ownershipZoom,int minzoom,int maxzoom,double haloPixels) {
    if(minzoom<11||maxzoom>13||minzoom>maxzoom||ownershipZoom<0||ownershipZoom>minzoom||haloPixels<8||haloPixels>64||!Double.isFinite(haloPixels))throw new IllegalArgumentException("Use building zooms 11-13, ownership zoom <= minzoom, and an 8-64 pixel source halo");
    Envelope source=requested==null?new Envelope(-180,180,-90,90):new Envelope(requested);
    if(source.isNull()||source.getWidth()<=0||source.getHeight()<=0||source.getMinX()< -180||source.getMaxX()>180||source.getMinY()< -90||source.getMaxY()>90||!Double.isFinite(source.getArea()))throw new IllegalArgumentException("Invalid source parent bounds");
    Envelope output=source.intersection(GeoUtils.WORLD_LAT_LON_BOUNDS);
    if(output.isNull()||output.getArea()<=0)throw new IllegalArgumentException("Parent bounds do not intersect Web Mercator");
    var tileExtents=new Bounds(output).tileExtents();
    var ranges=new LinkedHashMap<String,Object>();
    for(int z=minzoom;z<=maxzoom;z++) {
      var e=tileExtents.getForZoom(z);
      ranges.put(Integer.toString(z),Map.of("minX",e.minX(),"maxX",e.maxX(),"minY",e.minY(),"maxY",e.maxY()));
    }
    var atMinimum=tileExtents.getForZoom(minzoom);int divisor=1<<(minzoom-ownershipZoom),n=1<<ownershipZoom;
    long columns=(atMinimum.maxX()-1)/divisor-atMinimum.minX()/divisor+1L,rows=(atMinimum.maxY()-1)/divisor-atMinimum.minY()/divisor+1L;
    if(columns*rows>4096)throw new IllegalArgumentException("More than 4096 ownership jobs; choose a coarser ownership zoom or smaller parent bounds");
    double halo=haloPixels/256/Math.scalb(1,minzoom);
    var jobs=new ArrayList<Map<String,Object>>();
    for(int x=atMinimum.minX()/divisor;x<=(atMinimum.maxX()-1)/divisor;x++)for(int y=atMinimum.minY()/divisor;y<=(atMinimum.maxY()-1)/divisor;y++) {
      double left=(double)x/n-halo,right=(double)(x+1)/n+halo,top=(double)y/n-halo,bottom=(double)(y+1)/n+halo;
      var selections=new ArrayList<List<Double>>();
      // Shift the extended interval into each world copy, then intersect its
      // physical source longitudes. This preserves opposite-edge tile buffers.
      for(int copy=-1;copy<=1;copy++) {
        double a=Math.max(0,left-copy),b=Math.min(1,right-copy);
        if(a>=b)continue;
        var rectangle=GeoUtils.toLatLonBoundsBounds(new Envelope(a,b,top,bottom)).intersection(source);
        if(!rectangle.isNull()&&rectangle.getArea()>0)selections.add(coordinates(rectangle));
      }
      if(selections.isEmpty())throw new IllegalStateException("Owned tile has no source selection: "+x+"/"+y);
      var processing=new Envelope();
      for(var r:selections)processing.expandToInclude(new Envelope(r.get(0),r.get(2),r.get(1),r.get(3)));
      var job=new LinkedHashMap<String,Object>();job.put("id","z"+ownershipZoom+"_x"+x+"_y"+y);job.put("owner",List.of(ownershipZoom,x,y));
      job.put("selection",Map.of("formatVersion",1,"purpose","owned-building-shard","rectangles",selections));
      job.put("processingBounds",coordinates(processing));job.put("wrappedSelection",selections.size()>1);jobs.add(job);
    }
    var plan=new LinkedHashMap<String,Object>();plan.put("formatVersion",1);plan.put("kind","independent-building-ownership");
    plan.put("parentSourceBounds",coordinates(source));plan.put("outputBounds",coordinates(output));plan.put("minzoom",minzoom);plan.put("maxzoom",maxzoom);plan.put("ownershipZoom",ownershipZoom);
    plan.put("haloPixelsAtMinimumZoom",haloPixels);plan.put("tileRanges",ranges);plan.put("jobs",jobs);
    plan.put("limitations",List.of("Building layer only; this does not partition cross-feature OSM contexts.","Wrapped jobs read a latitude band across both physical longitude edges; future predicate pushdown can improve I/O.","Acceptance requires full semantic/order and seam controls against an unsplit build."));
    return plan;
  }
  public static void main(String[] argv) throws Exception {
    var args=Arguments.fromArgsOrConfigFile(argv);String input=args.getString("bounds","Source parent bounds or world","world");
    Envelope bounds=input.equalsIgnoreCase("world")||input.equalsIgnoreCase("planet")?null:args.bounds("bounds","Source parent bounds");
    var plan=create(bounds,args.getInteger("ownership_zoom","Ownership zoom",4),args.getInteger("minzoom","Minimum building zoom",11),args.getInteger("maxzoom","Maximum building zoom",13),args.getDouble("halo_pixels","Source halo at minimum zoom",8));
    Path output=Path.of(args.getString("output","Fresh generated plan JSON","test-output/building-shards/plan.json")).toAbsolutePath().normalize();
    Path generated=Path.of("test-output").toAbsolutePath().normalize();
    if(!output.startsWith(generated)||output.equals(generated))throw new IllegalArgumentException("Plan must be under test-output");
    Files.createDirectories(generated);Path ancestor=output.getParent();while(!Files.exists(ancestor))ancestor=ancestor.getParent();
    if(!ancestor.toRealPath().startsWith(generated.toRealPath()))throw new IllegalArgumentException("Plan parent escapes generated root");
    Files.createDirectories(output.getParent());
    if(!output.getParent().toRealPath().startsWith(generated.toRealPath())||Files.exists(output))throw new IllegalArgumentException("Choose a fresh plan under test-output");
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Files.newOutputStream(output,java.nio.file.StandardOpenOption.CREATE_NEW),plan);
    System.out.println("PLANNED "+((List<?>)plan.get("jobs")).size()+" owned building shards: "+output);
  }
}
