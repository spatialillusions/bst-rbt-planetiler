import com.onthegomap.planetiler.util.ByteBufferUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Diagnostic SDK mappings under read/allocate load, controlled through stdin. */
public final class ActiveResidencyFixture2 {
  static volatile long sink;
  static volatile Object allocationSink;
  public static void main(String[] args) throws Exception {
    Path input=Path.of(args[0]),directory=Path.of(args[1]);
    long gib=1L<<30,page=4096,hotBytes=24*gib;
    var live=new byte[65536][];
    for(int i=0;i<live.length;i++){live[i]=new byte[65536];live[i][0]=(byte)i;}
    allocationSink=live;
    var reads=new LongAdder();var allocated=new LongAdder();
    var active=new AtomicBoolean(false);var done=new AtomicBoolean(false);
    try(var channel=FileChannel.open(input,StandardOpenOption.READ)) {
      long size=channel.size(),end=size/page*page,start=end-hotBytes;
      if(size<32*gib)throw new IllegalArgumentException("Need full node file");
      var maps=ByteBufferUtil.mapFile(channel,size,gib,false);
      var tasks=new ArrayList<Callable<Long>>();
      for(int index=0;index<maps.length;index++) {
        final var buffer=maps[index];final long base=(long)index*gib;
        tasks.add(()->{long sum=0;for(int pos=0;pos+8<=buffer.capacity();pos+=4096)
          if(base+pos>=start&&base+pos<end)sum+=buffer.getLong(pos);return sum;});
      }
      try(var workers=Executors.newFixedThreadPool(4)) {
        for(var result:workers.invokeAll(tasks))sink+=result.get();
      }
      var pool=Executors.newFixedThreadPool(12);
      for(int id=0;id<8;id++) {
        final int worker=id;
        pool.submit(()->{long state=worker+1,sum=0,count=0;
          while(!done.get()) {
            if(!active.get()){Thread.sleep(2);continue;}
            for(int i=0;i<4096;i++) {
              state^=state<<13;state^=state>>>7;state^=state<<17;
              long offset=start+Long.remainderUnsigned(state,hotBytes/page)*page;
              sum+=maps[(int)(offset/gib)].getLong((int)(offset%gib));
            }
            count+=4096;reads.add(4096);sink=sum;
          }return count;
        });
      }
      for(int id=0;id<4;id++)pool.submit(()->{
        var ring=new byte[64][];int index=0;
        while(!done.get()) {
          if(!active.get()){Thread.sleep(2);continue;}
          var bytes=new byte[32768];bytes[0]=(byte)index;ring[index++%64]=bytes;
          allocationSink=ring;allocated.add(bytes.length);
        }return null;
      });
      var report=new LinkedHashMap<String,Object>();
      report.put("pid",ProcessHandle.current().pid());report.put("sdkViews",maps.length);
      report.put("fileBytes",size);report.put("warmPages",hotBytes/page);
      new ObjectMapper().writeValue(directory.resolve("ready.tmp").toFile(),report);
      Files.move(directory.resolve("ready.tmp"),directory.resolve("ready.json"),StandardCopyOption.ATOMIC_MOVE);
      int c;
      while((c=System.in.read())!=-1&&c!='q') {
        if(c=='a')active.set(true);else if(c=='p')active.set(false);else continue;
        var snapshot=Map.of("active",active.get(),"readOperations",reads.sum(),"allocatedBytes",allocated.sum());
        System.out.println(new ObjectMapper().writeValueAsString(snapshot));System.out.flush();
      }
      active.set(false);done.set(true);pool.shutdown();
      if(!pool.awaitTermination(20,TimeUnit.SECONDS))throw new IllegalStateException("workers did not stop");
      System.out.println(new ObjectMapper().writeValueAsString(Map.of("readOperations",reads.sum(),"allocatedBytes",allocated.sum())));
      sink+=live[17][0];
      ByteBufferUtil.free(maps);
    }
  }
}
