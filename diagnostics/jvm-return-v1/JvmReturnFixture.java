import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Diagnostic only: observe idle G1 return without System.gc or live flag edits. */
public final class JvmReturnFixture {
  private static void allocate() throws Exception {
    try(var pool=Executors.newFixedThreadPool(4)) {
      var tasks=new ArrayList<Callable<byte[]>>();
      for(int n=0;n<4;n++)tasks.add(()->{
        var bytes=new byte[160<<20];
        for(int i=0;i<bytes.length;i+=4096)bytes[i]=1;
        return bytes;
      });
      var retained=new ArrayList<byte[]>();
      for(var task:pool.invokeAll(tasks))retained.add(task.get());
      if(retained.size()!=4)throw new AssertionError();
    }
  }
  private static void snapshot(Path path) throws Exception {
    var heap=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
    var vm=ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
    var flags=new StringBuilder();
    for(String name:List.of("UseG1GC","MinHeapFreeRatio","MaxHeapFreeRatio","G1PeriodicGCInterval",
        "G1PeriodicGCInvokesConcurrent","G1PeriodicGCSystemLoadThreshold")) {
      if(!flags.isEmpty())flags.append(',');
      flags.append('"').append(name).append("\":\"").append(vm.getVMOption(name).getValue()).append('"');
    }
    String text="{\"pid\":"+ProcessHandle.current().pid()+",\"used\":"+heap.getUsed()+
      ",\"committed\":"+heap.getCommitted()+",\"maximum\":"+heap.getMax()+",\"flags\":{"+flags+"}}";
    Files.writeString(path,text);
  }
  public static void main(String[] args) throws Exception {
    Path directory=Path.of(args[0]);allocate();snapshot(directory.resolve("warm.json"));
    Thread.sleep(65000);snapshot(directory.resolve("idle.json"));
  }
}
