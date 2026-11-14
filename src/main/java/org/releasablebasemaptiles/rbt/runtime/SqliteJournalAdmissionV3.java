package org.releasablebasemaptiles.rbt.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.HexFormat;

/** Default-off actual rollback header gate with separate logical and physical
 * extents. Extra physical pages remain byte-preserved, never truncated or
 * treated as geometry. Every extent stays inside the admitted main-file cap.
 * The actual header must match the pretransaction physical page extent. */
public final class SqliteJournalAdmissionV3 {
  public static final String ENABLE_PROPERTY="rbt.sqlite_journal_admission_v3";
  public enum Kind { STATE, ARCHIVE }
  public record Evidence(String database,Kind kind,String phase,int pageBytes,int sectorBytes,int maximumSectorBytes,
      long logicalInitialPages,long physicalInitialPages,long headerOriginalPages,long actualMainPageCap,
      long declaredMainPageCap,long maximumRollbackJournalBytes,String actualHeaderHex,String actualHeaderSha256,
      boolean admissionTransactionRolledBack,boolean consumerPayloadReleasedBeforeEvidence,boolean qualifiedOuterBindingsRequired){}
  private SqliteJournalAdmissionV3(){}
  private static String scalar(Connection db,String sql)throws Exception{
    try(var query=db.createStatement();var row=query.executeQuery(sql)){if(!row.next())throw new IOException("Required actual journal scalar absent");String value=row.getString(1);if(row.next())throw new IOException("Unique journal scalar required");return value;}
  }
  public static Evidence verifyBeforePayload(Connection db,Path path,Kind kind,long declaredMaximumBytes)throws Exception{
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Actual journal-sector/extent admission is default-off");
    String phase=kind==Kind.STATE?scalar(db,"SELECT v FROM state WHERE k='phase'"):"archive";
    Path receipt=Path.of(path.toAbsolutePath()+"."+kind.name().toLowerCase(java.util.Locale.ROOT)+"-"+phase+"-journal-v3-before-payload.json");
    return verifyBeforePayload(db,path,kind,declaredMaximumBytes,receipt);
  }
  public static Evidence verifyBeforePayload(Connection db,Path path,Kind kind,long declaredMaximumBytes,Path receipt)throws Exception{
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Actual journal-sector/extent admission is default-off");
    if(db.getAutoCommit())throw new IOException("Separate rollback-only admission transaction required");
    if(declaredMaximumBytes<4096||declaredMaximumBytes%4096!=0)throw new IOException("Explicit complete-page admitted main byte cap required BEFORE metadata");
    long admitted=declaredMaximumBytes/4096;
    long page=Long.parseLong(scalar(db,"PRAGMA page_size")),logical=Long.parseLong(scalar(db,"PRAGMA page_count")),cap=Long.parseLong(scalar(db,"PRAGMA max_page_count"));
    if(page!=4096||logical<1||logical>cap||!scalar(db,"PRAGMA journal_mode").equalsIgnoreCase("delete")||!scalar(db,"PRAGMA synchronous").equals("2"))throw new IOException("Actual whole-work page/journal/synchronous settings differ");
    var before=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    if(!before.isRegularFile()||Files.isSymbolicLink(path)||before.size()%page!=0)throw new IOException("Actual physical extent must contain complete ordinary pages BEFORE payload");
    long physical=before.size()/page;
    if(physical<logical||physical>cap||physical>admitted||cap>admitted)throw new IOException("Actual physical extent must fit EXPLICIT admitted main cap BEFORE payload: logical="+logical+",physical="+physical+",observedCap="+cap+",declaredCap="+admitted);
    String phase=kind==Kind.STATE?scalar(db,"SELECT v FROM state WHERE k='phase'"):"archive";
    if(kind==Kind.STATE&&!java.util.Set.of("empty","seeded","prepared","grouped").contains(phase))throw new IOException("Exact current state phase required");
    String marker="rbt:journal-admission-v3";
    if(kind==Kind.ARCHIVE&&!scalar(db,"SELECT count(*) FROM metadata WHERE name='"+marker+"'").equals("0"))throw new IOException("Fresh archive metadata admission required");
    byte[] header=new byte[28];int sector;long original;Exception primary=null;
    try{
      try(var query=db.createStatement()){
        int changed=query.executeUpdate(kind==Kind.STATE?"UPDATE state SET v=v||'-rollback-journal-admission-v3' WHERE k='phase'":"INSERT INTO metadata(name,value) VALUES('"+marker+"','rollback-only')");
        if(changed!=1)throw new IOException("Exactly one private metadata admission row required");
      }
      Path journal=Path.of(path.toAbsolutePath()+"-journal");
      if(!Files.isRegularFile(journal,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(journal))throw new IOException("Actual private rollback journal header absent");
      try(var input=FileChannel.open(journal,StandardOpenOption.READ)){var bytes=ByteBuffer.wrap(header);while(bytes.hasRemaining())if(input.read(bytes)<0)throw new IOException("Truncated actual admission header");}
      var bytes=ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);sector=bytes.getInt(20);original=Integer.toUnsignedLong(bytes.getInt(16));
      boolean zero=true,magic=true;byte[] signature={(byte)0xd9,(byte)0xd5,5,(byte)0xf9,0x20,(byte)0xa1,0x63,(byte)0xd7};for(int i=0;i<8;i++){zero&=header[i]==0;magic&=header[i]==signature[i];}
      if((!zero&&!magic)||bytes.getInt(24)!=4096||original!=physical||sector<512||sector>4096||(sector&(sector-1))!=0)throw new IOException("Actual journal magic/page/physical-original-size/sector differs BEFORE payload: header="+HexFormat.of().formatHex(header)+",logical="+logical+",physical="+physical+",cap="+cap);
    }catch(Exception error){primary=error;throw error;}
    finally{try{db.rollback();}catch(Exception error){if(primary==null)throw error;primary.addSuppressed(error);}}
    if(kind==Kind.STATE?!phase.equals(scalar(db,"SELECT v FROM state WHERE k='phase'")):!scalar(db,"SELECT count(*) FROM metadata WHERE name='"+marker+"'").equals("0"))throw new IOException("Admission rollback did not restore private metadata");
    var after=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    if(Long.parseLong(scalar(db,"PRAGMA page_count"))!=logical||after.size()!=before.size()||!java.util.Objects.equals(after.fileKey(),before.fileKey())||Files.exists(Path.of(path.toAbsolutePath()+"-journal")))throw new IOException("Admission rollback changed logical/physical original extent or left a journal");
    long bound=Math.addExact(Math.multiplyExact(admitted,4096L+8+2L*4096),4096);
    var evidence=new Evidence(path.toAbsolutePath().toString(),kind,phase,4096,sector,4096,logical,physical,original,cap,admitted,bound,HexFormat.of().formatHex(header),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(header)),true,false,true);
    Files.writeString(receipt,new ObjectMapper().writeValueAsString(evidence)+"\n",java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);try(var out=FileChannel.open(receipt,StandardOpenOption.WRITE)){out.force(true);}return evidence;
  }
}
