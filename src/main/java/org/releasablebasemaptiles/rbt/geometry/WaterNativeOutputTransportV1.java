package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.WaterSourceTransportV1.Bytes;

/** Bounded, default-off reader of complete native operations. This preserves
 * supplied operation/part order and attests to transport, never historical SQL order.
 * A caller must consume every part and finish each frame before requesting another.
 */
public final class WaterNativeOutputTransportV1 {
  public static final String ENABLE_PROPERTY = "rbt.water_native_output_transport_v1";
  private static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final HexFormat HEX = HexFormat.of();
  private WaterNativeOutputTransportV1() {}

  public record Signature(String sourcePayloadSha256, String boundsSha256, String helperBindingSha256,
      long memberOperations, long wholeOperations, long outputParts, long outputVertices,
      long outputWkbBytes, long outputBytes, String outputSha256, String allMetadataSha256) {
    public Signature {
      for (String value : List.of(sourcePayloadSha256, boundsSha256, helperBindingSha256, outputSha256, allMetadataSha256)) sha(value);
      if (memberOperations < 1 || wholeOperations < 0 || outputParts < 0 || outputVertices < 0 ||
          outputWkbBytes < 0 || outputBytes < 116) throw new IllegalArgumentException("Complete finite output signature required");
      Math.addExact(memberOperations, wholeOperations);
    }
    public long operations() { return Math.addExact(memberOperations, wholeOperations); }
  }

  public record Limits(long maximumOperations, long maximumOutputBytes, int maximumFrameBytes,
      int maximumMetadataBytes, int maximumPartBytes, int maximumPartsPerOperation,
      long maximumVerticesPerOperation, int maximumWholeOperands) {
    public Limits {
      if (maximumOperations < 1 || maximumOutputBytes < 116 || maximumFrameBytes < 8 || maximumFrameBytes > 96*1024*1024 ||
          maximumMetadataBytes < 1 || maximumMetadataBytes > 16*1024*1024 || maximumPartBytes < 9 || maximumPartBytes > 64*1024*1024 ||
          maximumPartsPerOperation < 1 || maximumPartsPerOperation > 100000 || maximumVerticesPerOperation < 1 ||
          maximumVerticesPerOperation > 3000000 || maximumWholeOperands < 2 || maximumWholeOperands > 100000)
        throw new IllegalArgumentException("Finite original native frame/part/whole budgets required");
    }
  }

  public record SourceRef(long ordinal, long fid, Long sourceId, String sourceFrameSha256, String boundsFrameSha256) {
    public SourceRef { if (ordinal < 1 || fid < 1) throw new IllegalArgumentException("Exact source occurrence required"); sha(sourceFrameSha256); sha(boundsFrameSha256); }
  }
  public record Member(SourceRef source, Long root, List<Long> boundBits) {
    public Member {
      Objects.requireNonNull(source); boundBits = List.copyOf(boundBits);
      if (boundBits.size() != 8 || root != null && (root < 1 || root > source.ordinal))
        throw new IllegalArgumentException("All eight actual source/RTree bit carriers required");
    }
  }
  public record Whole(long component, List<SourceRef> operands) {
    public Whole {
      operands = List.copyOf(operands);
      if (component < 1 || operands.size() < 2) throw new IllegalArgumentException("Complete whole component required");
      long previous = 0;
      for (var ref : operands) {
        if (ref.fid <= previous) throw new IllegalArgumentException("Actual ordered whole occurrences required");
        previous = ref.fid;
      }
    }
  }
  public record Operation(long sequence, Member member, Whole whole, String subclass, int zoom, boolean capped,
      long inputVertices, long inputBytes, int partCount, long outputVertices, List<String> orderedPartSha256,
      Bytes rawMetadataUtf8) {
    public Operation {
      Objects.requireNonNull(subclass); Objects.requireNonNull(rawMetadataUtf8);
      orderedPartSha256 = List.copyOf(orderedPartSha256);
      for (String value : orderedPartSha256) sha(value);
      if (sequence < 1 || (member == null) == (whole == null) || subclass.isEmpty() || zoom < 0 || zoom > 13 ||
          inputVertices < 0 || inputBytes < 0 || partCount < 0 || partCount != orderedPartSha256.size() || outputVertices < 0)
        throw new IllegalArgumentException("Complete immutable native operation metadata required");
    }
  }
  public record Part(long operationSequence, int ordinal, long vertices, String sha256, Bytes wkb) {
    public Part { sha(sha256); Objects.requireNonNull(wkb); if (operationSequence < 1 || ordinal < 1 || vertices < 0) throw new IllegalArgumentException("Exact raw part ordinal required"); }
  }
  public record Totals(long operations, long parts, long vertices, long wkbBytes, String allMetadataSha256) {}

  private static void sha(String value) { if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact lowercase SHA256 required"); }
  private static MessageDigest hash() throws Exception { return MessageDigest.getInstance("SHA-256"); }
  private static String text(JsonNode node, String key) {
    JsonNode value = node.get(key);
    if (value == null || !value.isTextual()) throw new IllegalArgumentException("Exact text metadata field required: " + key);
    return value.textValue();
  }
  private static long integer(JsonNode node, String key) {
    JsonNode value = node.get(key);
    if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException("Exact signed integer metadata required: " + key);
    return value.longValue();
  }
  private static Long nullable(JsonNode node, String key) {
    JsonNode value = node.get(key);
    if (value == null) throw new IllegalArgumentException("Explicit nullable carrier required: " + key);
    return value.isNull() ? null : integer(node, key);
  }
  private static JsonNode array(JsonNode node, String key, int count) {
    JsonNode value = node.get(key);
    if (value == null || !value.isArray() || value.size() != count) throw new IllegalArgumentException("Complete ordered array required: " + key);
    return value;
  }
  private static long arrayLong(JsonNode node, int index) {
    JsonNode value = node.get(index);
    if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException("Exact ordered source integer required");
    return value.longValue();
  }
  private static String arraySha(JsonNode node, int index) {
    JsonNode value = node.get(index);
    if (!value.isTextual()) throw new IllegalArgumentException("Exact ordered source digest required");
    sha(value.textValue()); return value.textValue();
  }

  private static Operation metadata(byte[] bytes, Signature signature, Limits limits, long sequence) throws Exception {
    String utf8 = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    if (!Arrays.equals(bytes, utf8.getBytes(java.nio.charset.StandardCharsets.UTF_8))) throw new IllegalArgumentException("Exact raw UTF8 metadata required");
    JsonNode node = JSON.readTree(bytes);
    if (!node.isObject() || integer(node, "sequence") != sequence || !text(node, "helperBindingSha256").equals(signature.helperBindingSha256) ||
        !text(node, "helperVerification").equals("full-named-source-SHA-before-and-after-each-operation"))
      throw new IllegalArgumentException("Actual operation/helper binding differs");
    int count = Math.toIntExact(integer(node, "parts"));
    if (count < 0 || count > limits.maximumPartsPerOperation) throw new IllegalArgumentException("Original operation part budget exceeded");
    var hashes = new ArrayList<String>();
    JsonNode partHashes = array(node, "orderedPartSha256", count);
    for (int i=0; i<count; i++) hashes.add(arraySha(partHashes, i));
    long vertices = integer(node, "outputVertices"), inputVertices = integer(node, "inputVertices");
    if (vertices < 0 || vertices > limits.maximumVerticesPerOperation || inputVertices < 0 || inputVertices > 3000000)
      throw new IllegalArgumentException("Original operation coordinate budget exceeded");
    JsonNode cap = node.get("capped");
    if (cap == null || !cap.isBoolean()) throw new IllegalArgumentException("Actual boolean capped carrier required");
    Member member = null; Whole whole = null;
    if (sequence <= signature.memberOperations) {
      if (!text(node, "operation").equals("member") || !text(node, "kernel").equals("original-member-subdivide1024-structure-v1") ||
          inputVertices > 2000000) throw new IllegalArgumentException("Original member operation boundary differs");
      String sourceFrame = text(node, "sourceFrameSha256"), boundsFrame = text(node, "sourceBoundsFrameSha256");
      sha(text(node, "inputSha256"));
      var ref = new SourceRef(integer(node, "ordinal"), integer(node, "fid"), nullable(node, "sourceId"), sourceFrame, boundsFrame);
      var bits = new ArrayList<Long>();
      JsonNode values = array(node, "sourceBoundsBits", 8);
      for (JsonNode value : values) {
        if (!value.isTextual() || !value.textValue().matches("[0-9a-f]{16}")) throw new IllegalArgumentException("Exact binary64 bound bits required");
        bits.add(Long.parseUnsignedLong(value.textValue(), 16));
      }
      member = new Member(ref, nullable(node, "root"), bits);
      if (member.source.ordinal != sequence || cap.booleanValue() != (member.root != null)) throw new IllegalArgumentException("Original occurrence/member cap differs");
    } else {
      if (!text(node, "operation").equals("whole") || !text(node, "kernel").equals("original-whole-grid1e-6-unconditional-structure-v1") || cap.booleanValue())
        throw new IllegalArgumentException("Original whole operation boundary differs");
      int n = Math.toIntExact(integer(node, "sourceCount"));
      if (n < 2 || n > limits.maximumWholeOperands) throw new IllegalArgumentException("Whole operand budget exceeded; never split");
      JsonNode ids = array(node, "sourceIds", n), fids = array(node, "sourceFids", n), ordinals = array(node, "sourceOrdinals", n),
          frames = array(node, "sourceFrameSha256", n), bounds = array(node, "sourceBoundsFrameSha256", n);
      var operands = new ArrayList<SourceRef>();
      for (int i=0; i<n; i++) operands.add(new SourceRef(arrayLong(ordinals,i), arrayLong(fids,i), ids.get(i).isNull()?null:arrayLong(ids,i), arraySha(frames,i), arraySha(bounds,i)));
      whole = new Whole(integer(node,"component"), operands);
      if (!node.has("accounting") || !node.get("accounting").isObject()) throw new IllegalArgumentException("Full whole accounting must be retained");
    }
    return new Operation(sequence, member, whole, text(node,"subclass"), Math.toIntExact(integer(node,"z_level")), cap.booleanValue(),
        inputVertices, integer(node,"inputBytes"), count, vertices, hashes, new Bytes(bytes));
  }

  /** Inspects raw coordinates only. No JTS, repair, ring normalization or numeric conversion. */
  private static long vertices(byte[] raw) {
    if (raw.length < 9) throw new IllegalArgumentException("Complete WKB polygon required");
    var in = ByteBuffer.wrap(raw); int endian = Byte.toUnsignedInt(in.get());
    if (endian > 1) throw new IllegalArgumentException("Actual WKB byte order differs");
    in.order(endian==1?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
    if (in.getInt()!=3) throw new IllegalArgumentException("Native output must be exact2D Polygon WKB");
    int rings=in.getInt(); if (rings<0 || rings>in.remaining()/4) throw new IllegalArgumentException("Bounded full WKB ring count required");
    long count=0;
    for (int r=0;r<rings;r++) {
      if(in.remaining()<4)throw new IllegalArgumentException("Truncated raw WKB ring");
      int n=in.getInt(); if(n<0 || n>(long)in.remaining()/16)throw new IllegalArgumentException("Bounded full WKB coordinate sequence required");
      count=Math.addExact(count,n);
      for(int i=0;i<n;i++)if(!Double.isFinite(in.getDouble()) || !Double.isFinite(in.getDouble()))throw new IllegalArgumentException("Finite raw WKB coordinates required");
    }
    if(in.hasRemaining())throw new IllegalArgumentException("Trailing raw WKB bytes"); return count;
  }

  public static final class Reader implements AutoCloseable {
    private final DataInputStream input;
    private final Signature signature;
    private final Limits limits;
    private final MessageDigest metadataHash;
    private MessageDigest frameHash;
    private Operation current;
    private long frameRemaining, sequence, totalParts, totalVertices, totalWkb, currentVertices, currentWkb;
    private int readParts;
    private boolean finished;
    public Reader(Path path, Signature signature, Limits limits) throws Exception {
      if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Native output transport is default-off");
      this.signature=Objects.requireNonNull(signature);this.limits=Objects.requireNonNull(limits);
      if(signature.operations()>limits.maximumOperations || signature.outputBytes>limits.maximumOutputBytes)
        throw new IllegalArgumentException("Whole native input exceeds admitted totals before payload access");
      if(Files.size(path)!=signature.outputBytes || !WaterSourceTransportV1.digest(path).equals(signature.outputSha256))
        throw new IllegalArgumentException("Canonical complete native output identity/content differs");
      metadataHash=hash();var opened=new DataInputStream(new BufferedInputStream(Files.newInputStream(path),1024*1024));
      try {
        if(!Arrays.equals(opened.readNBytes(8),"RBTWNAT1".getBytes(java.nio.charset.StandardCharsets.US_ASCII)) || opened.readInt()!=1 || opened.readLong()!=signature.operations())throw new IllegalArgumentException("Actual native output header/count differs");
        for(String value:List.of(signature.sourcePayloadSha256,signature.boundsSha256,signature.helperBindingSha256))if(!Arrays.equals(opened.readNBytes(32),HEX.parseHex(value)))throw new IllegalArgumentException("Complete source/bounds/helper signature differs");
        input=opened;
      } catch(Exception error) { opened.close();throw error; }
    }
    private byte[] take(int n)throws Exception {
      if(n<0 || n>frameRemaining)throw new IllegalArgumentException("Native field escapes full frame");
      byte[] raw=input.readNBytes(n);if(raw.length!=n)throw new EOFException("Truncated native output frame");
      frameHash.update(raw);frameRemaining-=n;return raw;
    }
    private int number()throws Exception{return ByteBuffer.wrap(take(4)).getInt();}
    public Operation next()throws Exception {
      if(current!=null)throw new IllegalStateException("Consume every actual part and finish frame before advancing");
      if(finished)return null;
      if(sequence==signature.operations()) {
        if(input.read()!=-1 || totalParts!=signature.outputParts || totalVertices!=signature.outputVertices || totalWkb!=signature.outputWkbBytes ||
            !HEX.formatHex(metadataHash.digest()).equals(signature.allMetadataSha256))throw new IllegalArgumentException("Complete native output totals/metadata/trailing bytes differ");
        finished=true;return null;
      }
      int size=input.readInt();if(size<8 || size>limits.maximumFrameBytes)throw new IllegalArgumentException("Finite whole native frame required");
      frameHash=hash();frameRemaining=size;int n=number();
      if(n<1 || n>limits.maximumMetadataBytes)throw new IllegalArgumentException("Finite complete native metadata required");
      byte[] raw=take(n);current=metadata(raw,signature,limits,++sequence);metadataHash.update(raw);
      if(number()!=current.partCount)throw new IllegalArgumentException("Actual part-array count differs");
      readParts=0;currentVertices=currentWkb=0;return current;
    }
    public Part nextPart()throws Exception {
      if(current==null)throw new IllegalStateException("Active complete operation required");
      if(readParts==current.partCount)return null;
      int n=number();if(n<9 || n>limits.maximumPartBytes || currentWkb+n+4L*current.partCount+8>64L*1024*1024)throw new IllegalArgumentException("Original whole output byte budget exceeded");
      byte[] raw=take(n);String digest=HEX.formatHex(hash().digest(raw));long vertices=vertices(raw);
      if(!digest.equals(current.orderedPartSha256.get(readParts)))throw new IllegalArgumentException("Actual ordered native part SHA differs");
      currentVertices=Math.addExact(currentVertices,vertices);currentWkb=Math.addExact(currentWkb,n);
      if(currentVertices>limits.maximumVerticesPerOperation)throw new IllegalArgumentException("Original operation output coordinates exceeded");
      return new Part(sequence,++readParts,vertices,digest,new Bytes(raw));
    }
    public void finishOperation()throws Exception {
      if(current==null || readParts!=current.partCount || frameRemaining!=0 || currentVertices!=current.outputVertices)
        throw new IllegalStateException("Complete actual part/coordinate/frame conservation required");
      byte[] digest=input.readNBytes(32);if(digest.length!=32 || !Arrays.equals(digest,frameHash.digest()))throw new IllegalArgumentException("Full native operation frame SHA differs");
      totalParts=Math.addExact(totalParts,readParts);totalVertices=Math.addExact(totalVertices,currentVertices);totalWkb=Math.addExact(totalWkb,currentWkb);current=null;
    }
    public Totals totals() { if(!finished)throw new IllegalStateException("Complete native stream must reach verified EOF");return new Totals(sequence,totalParts,totalVertices,totalWkb,signature.allMetadataSha256); }
    @Override public void close()throws Exception { input.close(); }
  }
}
