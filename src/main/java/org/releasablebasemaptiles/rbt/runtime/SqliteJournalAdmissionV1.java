package org.releasablebasemaptiles.rbt.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.HexFormat;

/** Default-off actual rollback-header gate BEFORE a consumer writes payload.
 * A tiny metadata transaction is rolled back completely before release. The
 * exact header, page/sector observations and conservative extent algebra are
 * fsynced as an owned sidecar. No source/feature/geometry value is modified.
 * Outer physical-volume/JNI/class bindings remain mandatory.
 */
public final class SqliteJournalAdmissionV1 {
  public static final String ENABLE_PROPERTY="rbt.sqlite_journal_admission_v1";
  public enum Kind { STATE, ARCHIVE }
  public record Evidence(String database,Kind kind,String phase,int pageBytes,int sectorBytes,int maximumSectorBytes,
      long initialPages,long actualMainPageCap,long maximumRollbackJournalBytes,String actualHeaderHex,String actualHeaderSha256,
      boolean admissionTransactionRolledBack,boolean consumerPayloadReleasedBeforeEvidence,boolean qualifiedOuterBindingsRequired) {}
  private SqliteJournalAdmissionV1() {}
  private static String scalar(Connection db,String sql) throws Exception {
    try(var query=db.createStatement();var row=query.executeQuery(sql)){if(!row.next())throw new IOException("Required actual journal scalar absent");String value=row.getString(1);if(row.next())throw new IOException("Unique journal scalar required");return value;}
  }
  public static Evidence verifyBeforePayload(Connection db,Path path,Kind kind) throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Actual journal-sector admission is default-off");
    if(db.getAutoCommit())throw new IOException("Separate rollback-only admission transaction required");
    final int maximumSector=4096;long page=Long.parseLong(scalar(db,"PRAGMA page_size")),pages=Long.parseLong(scalar(db,"PRAGMA page_count")),cap=Long.parseLong(scalar(db,"PRAGMA max_page_count"));
    if(page!=4096||pages<1||pages>cap||!scalar(db,"PRAGMA journal_mode").equalsIgnoreCase("delete")||!scalar(db,"PRAGMA synchronous").equals("2"))
      throw new IOException("Actual whole-work page/journal/synchronous settings differ");
    String phase=kind==Kind.STATE?scalar(db,"SELECT v FROM state WHERE k='phase'"):"archive";
    if(kind==Kind.STATE&&!java.util.Set.of("empty","seeded","prepared","grouped").contains(phase))throw new IOException("Exact current state phase required");
    String marker="rbt:journal-admission-v1";
    if(kind==Kind.ARCHIVE&&!scalar(db,"SELECT count(*) FROM metadata WHERE name='"+marker+"'").equals("0"))throw new IOException("Fresh archive metadata admission required");
    byte[] header=new byte[28];int sector;Exception primary=null;
    try {
      try(var query=db.createStatement()) {
        int changed=query.executeUpdate(kind==Kind.STATE?"UPDATE state SET v=v||'-rollback-journal-admission-v1' WHERE k='phase'":
            "INSERT INTO metadata(name,value) VALUES('"+marker+"','rollback-only')");
        if(changed!=1)throw new IOException("Exactly one private metadata admission row required");
      }
      Path journal=Path.of(path.toAbsolutePath()+"-journal");
      if(!Files.isRegularFile(journal,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(journal))throw new IOException("Actual private rollback journal header absent");
      try(var input=FileChannel.open(journal,StandardOpenOption.READ)) {
        var buffer=ByteBuffer.wrap(header);while(buffer.hasRemaining())if(input.read(buffer)<0)throw new IOException("Truncated actual admission header");
      }
      var bytes=ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);sector=bytes.getInt(20);
      boolean zero=true,magic=true;byte[] signature={(byte)0xd9,(byte)0xd5,5,(byte)0xf9,0x20,(byte)0xa1,0x63,(byte)0xd7};
      for(int i=0;i<8;i++){zero&=header[i]==0;magic&=header[i]==signature[i];}
      if((!zero&&!magic)||bytes.getInt(24)!=4096||Integer.toUnsignedLong(bytes.getInt(16))!=pages||sector<512||sector>maximumSector||(sector&(sector-1))!=0)
        throw new IOException("Actual VFS journal sector exceeds admitted bound or header differs BEFORE payload");
    } catch(Exception error){primary=error;throw error;}
    finally {try{db.rollback();}catch(Exception cleanup){if(primary==null)throw cleanup;primary.addSuppressed(cleanup);}}
    if(kind==Kind.STATE?!phase.equals(scalar(db,"SELECT v FROM state WHERE k='phase'")):
        !scalar(db,"SELECT count(*) FROM metadata WHERE name='"+marker+"'").equals("0"))throw new IOException("Admission rollback did not restore private metadata");
    if(Long.parseLong(scalar(db,"PRAGMA page_count"))!=pages)throw new IOException("Admission rollback changed original page extent");
    // Charge BOTH a full sector header and worst alignment padding per page.
    long bound=Math.addExact(Math.multiplyExact(cap,4096L+8+2L*maximumSector),maximumSector);
    var evidence=new Evidence(path.toAbsolutePath().toString(),kind,phase,4096,sector,maximumSector,pages,cap,bound,
        HexFormat.of().formatHex(header),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(header)),true,false,true);
    Path receipt=Path.of(path.toAbsolutePath()+"."+kind.name().toLowerCase(java.util.Locale.ROOT)+"-"+phase+"-journal-before-payload.json");
    Files.writeString(receipt,new ObjectMapper().writeValueAsString(evidence)+"\n",java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    try(var out=FileChannel.open(receipt,StandardOpenOption.WRITE)){out.force(true);}return evidence;
  }
}
