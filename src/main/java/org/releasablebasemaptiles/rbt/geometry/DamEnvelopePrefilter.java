package org.releasablebasemaptiles.rbt.geometry;

import java.util.BitSet;
import org.locationtech.jts.geom.Envelope;

/** Fixed 256 KiB conservative occupancy over stored RTree bounds, never geometry. */
final class DamEnvelopePrefilter {
  private static final int COLUMNS=1440,ROWS=720;
  private final BitSet road=new BitSet(COLUMNS*ROWS),water=new BitSet(COLUMNS*ROWS);
  private BitSet cells(String family) {
    return switch(family){case "road" -> road;case "water" -> water;default -> throw new IllegalArgumentException("Unknown dam dependency family: "+family);};
  }
  private static int x(double coordinate){return coordinate<=-180?0:coordinate>=180?COLUMNS-1:Math.min(COLUMNS-1,(int)Math.floor((coordinate+180)*4));}
  private static int y(double coordinate){return coordinate<=-90?0:coordinate>=90?ROWS-1:Math.min(ROWS-1,(int)Math.floor((coordinate+90)*4));}
  void add(String family,Envelope box) {
    var cells=cells(family);int left=x(box.getMinX()),right=x(box.getMaxX()),top=y(box.getMaxY());
    for(int row=y(box.getMinY());row<=top;row++)cells.set(row*COLUMNS+left,row*COLUMNS+right+1);
  }
  boolean mightAffect(String family,Envelope box) {
    var cells=cells(family);int left=x(box.getMinX()),right=x(box.getMaxX()),top=y(box.getMaxY());
    for(int row=y(box.getMinY());row<=top;row++){
      int next=cells.nextSetBit(row*COLUMNS+left);
      if(next>=0&&next<=row*COLUMNS+right)return true;
    }
    return false;
  }
}
