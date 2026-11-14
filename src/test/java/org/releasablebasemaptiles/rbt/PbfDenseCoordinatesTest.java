package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.google.protobuf.ByteString;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.PbfDecoder;
import crosby.binary.Fileformat;
import crosby.binary.Osmformat;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PbfDenseCoordinatesTest {
  private List<OsmElement.Node> decode(int granularity,long latitudeOffset,long longitudeOffset,long latitude,long longitude) {
    var dense=Osmformat.DenseNodes.newBuilder().addId(1).addLat(latitude).addLon(longitude)
      .addId(1).addLat(1).addLon(-1);
    var group=Osmformat.PrimitiveGroup.newBuilder().setDense(dense)
      .addNodes(Osmformat.Node.newBuilder().setId(11).setLat(latitude).setLon(longitude))
      .addNodes(Osmformat.Node.newBuilder().setId(12).setLat(latitude+1).setLon(longitude-1));
    var block=Osmformat.PrimitiveBlock.newBuilder().setGranularity(granularity).setLatOffset(latitudeOffset).setLonOffset(longitudeOffset)
      .setStringtable(Osmformat.StringTable.newBuilder().addS(ByteString.EMPTY)).addPrimitivegroup(group.build().toByteString()).build();
    var blob=Fileformat.Blob.newBuilder().setRaw(block.toByteString()).build();
    var result=new ArrayList<OsmElement.Node>();for(var element:PbfDecoder.decode(blob.toByteArray()))result.add((OsmElement.Node)element);
    return result;
  }
  @Test void denseCoordinatesMatchOriginalAbtAtAnIntegerCacheBoundary() {
    var nodes=decode(100,0,0,741483550,-265814267);
    // Observed independently in original Imposm parsing and integer cache encoding.
    // Dividing by 1e7 loses one ULP here and selects the preceding cache coordinate.
    assertEquals(Double.doubleToRawLongBits(0x1.2897ea5f84caep6),Double.doubleToRawLongBits(nodes.get(0).lat()));
    assertEquals(3032107980L,RbtNodeCoordinates.encode(nodes.get(0).lon(),nodes.get(0).lat())&0xffffffffL);
    for(int i=0;i<2;i++) {
      assertEquals(Double.doubleToRawLongBits(nodes.get(i+2).lat()),Double.doubleToRawLongBits(nodes.get(i).lat()));
      assertEquals(Double.doubleToRawLongBits(nodes.get(i+2).lon()),Double.doubleToRawLongBits(nodes.get(i).lon()));
    }
  }
  @Test void denseCoordinatesHonorNondefaultGranularityOffsetsAndDeltas() {
    var nodes=decode(1000,1234567,-7654321,74148355,-26581426);
    assertEquals(1e-9*74149589567L,nodes.get(0).lat());assertEquals(1e-9*-26589080321L,nodes.get(0).lon());
    for(int i=0;i<2;i++) {
      assertEquals(Double.doubleToRawLongBits(nodes.get(i+2).lat()),Double.doubleToRawLongBits(nodes.get(i).lat()));
      assertEquals(Double.doubleToRawLongBits(nodes.get(i+2).lon()),Double.doubleToRawLongBits(nodes.get(i).lon()));
    }
  }
  @Test void nanodegreeGranularityDoesNotAssumeCentimetreCoordinates() {
    var nodes=decode(1,-1200,3400,-33765432100L,151123456700L);
    assertEquals(1e-9*-33765433300L,nodes.get(0).lat());assertEquals(1e-9*151123460100L,nodes.get(0).lon());
    assertEquals(nodes.get(2).lat(),nodes.get(0).lat());assertEquals(nodes.get(3).lon(),nodes.get(1).lon());
  }
}
