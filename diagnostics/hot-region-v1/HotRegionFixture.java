import com.onthegomap.planetiler.util.ByteBufferUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Diagnostic only: original SDK read-only mappings with chosen warm pages. */
public final class HotRegionFixture {
  public static void main(String[] args) throws Exception {
    Path input=Path.of(args[0]),ready=Path.of(args[1]);String mode=args[2];
    long gib=1L<<30,page=4096,chunk=64L<<20,hotBytes=9*gib;
    if(!Set.of("tail","prefix","striped","alias","cold").contains(mode))throw new IllegalArgumentException("mode");
    try(var channel=FileChannel.open(input,StandardOpenOption.READ)) {
      long size=channel.size(),end=size/page*page,start=end-hotBytes;
      if(size<32*gib)throw new IllegalArgumentException("Need large node source");
      var primary=ByteBufferUtil.mapFile(channel,size,gib,false);
      var aliases=mode.equals("alias")?ByteBufferUtil.mapFile(channel,size,gib,false):new MappedByteBuffer[0];
      var work=new ArrayList<Callable<long[]>>();
      for(var buffers:List.of(primary,aliases))for(int index=0;index<buffers.length;index++) {
        var buffer=buffers[index];long base=(long)index*gib;
        work.add(()->{
          long count=0,sum=0;
          for(int pos=0;pos+8<=buffer.capacity();pos+=4096) {
            long offset=base+pos;
            boolean warm=switch(mode) {
              case "tail","alias" -> offset>=start&&offset<end;
              case "prefix" -> offset<hotBytes;
              case "striped" -> offset/chunk%4==3;
              default -> false;
            };
            if(warm){sum+=buffer.getLong(pos);count++;}
          }
          return new long[]{count,sum};
        });
      }
      long count=0,sum=0;
      try(var workers=Executors.newFixedThreadPool(4)) {
        for(var result:workers.invokeAll(work)){var x=result.get();count+=x[0];sum+=x[1];}
      }
      var report=new LinkedHashMap<String,Object>();
      report.put("mode",mode);report.put("fileBytes",size);report.put("warmPages",count);
      report.put("checksumUnsigned",Long.toUnsignedString(sum));report.put("sdkViews",primary.length+aliases.length);
      report.put("pid",ProcessHandle.current().pid());
      Path tmp=ready.resolveSibling(ready.getFileName()+".tmp");
      new ObjectMapper().writeValue(tmp.toFile(),report);Files.move(tmp,ready,StandardCopyOption.ATOMIC_MOVE);
      System.in.read();
      ByteBufferUtil.free(primary);ByteBufferUtil.free(aliases);
    }
  }
}
