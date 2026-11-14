package org.releasablebasemaptiles.rbt.geometry;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Attribute;
import org.releasablebasemaptiles.rbt.geometry.RawWaterTileStageV1.OutputTile;

/** Deterministic MVT wire encoding of immutable original water tile commands.
 * Each call returns fresh bytes; encoding never repairs or reorders geometry.
 */
public final class RawWaterMvtEncoderV1 {
  private RawWaterMvtEncoderV1() {}
  private static void uint(ByteArrayOutputStream out,long n){while((n&~127L)!=0){out.write((int)(n&127)|128);n>>>=7;}out.write((int)n);}
  private static void number(ByteArrayOutputStream out,int field,long n){uint(out,(long)field<<3);uint(out,n);}
  private static void blob(ByteArrayOutputStream out,int field,byte[] data){uint(out,((long)field<<3)|2);uint(out,data.length);out.writeBytes(data);}
  private static byte[] value(Attribute a){var out=new ByteArrayOutputStream();if(a.carrier()==org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Carrier.STRING)blob(out,1,((String)a.value()).getBytes(StandardCharsets.UTF_8));else if(a.carrier()==org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Carrier.INT32)number(out,4,((Integer)a.value()).longValue());else number(out,7,(Boolean)a.value()?1:0);return out.toByteArray();}
  private static byte[] geometry(List<Command> commands){var out=new ByteArrayOutputStream();long x=0,y=0;for(int i=0;i<commands.size();){int op=commands.get(i).operation(),j=i+1;while(j<commands.size()&&commands.get(j).operation()==op)j++;int count=j-i;if(op==7){if(count!=1)throw new IllegalArgumentException("Exact single polygon ClosePath required");uint(out,15);}else if(op==1||op==2){if(op==1&&count!=1)throw new IllegalArgumentException("Exact single polygon MoveTo required");uint(out,((long)count<<3)|op);for(int k=i;k<j;k++){var c=commands.get(k);for(long d:new long[]{c.x()-x,c.y()-y}){long zig=(d<<1)^(d>>63);if(zig<0||zig>0xffffffffL)throw new IllegalArgumentException("MVT integer delta budget exceeded");uint(out,zig);}x=c.x();y=c.y();}}else throw new IllegalArgumentException("Unsupported raw water opcode");i=j;}return out.toByteArray();}
  public static byte[] encode(OutputTile tile){var keys=new ArrayList<String>();var values=new ArrayList<byte[]>();var valueIds=new LinkedHashMap<String,Integer>();var features=new ArrayList<byte[]>();for(var feature:tile.features()){var tags=new ByteArrayOutputStream();for(var a:feature.attributes()){if(!keys.contains(a.name()))keys.add(a.name());byte[] bytes=value(a);String key=HexFormat.of().formatHex(bytes);Integer id=valueIds.get(key);if(id==null){id=values.size();valueIds.put(key,id);values.add(bytes);}uint(tags,keys.indexOf(a.name()));uint(tags,id);}var out=new ByteArrayOutputStream();blob(out,2,tags.toByteArray());number(out,3,3);blob(out,4,geometry(feature.commands()));features.add(out.toByteArray());}var layer=new ByteArrayOutputStream();blob(layer,1,"water_polygon".getBytes(StandardCharsets.UTF_8));for(var f:features)blob(layer,2,f);for(var k:keys)blob(layer,3,k.getBytes(StandardCharsets.UTF_8));for(var v:values)blob(layer,4,v);number(layer,5,1L<<tile.detail());number(layer,15,2);var out=new ByteArrayOutputStream();blob(out,3,layer.toByteArray());return out.toByteArray();}
}
