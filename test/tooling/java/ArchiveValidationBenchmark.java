import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.releasablebasemaptiles.rbt.LayerContract;
import org.releasablebasemaptiles.rbt.ValidateArchive;

public class ArchiveValidationBenchmark {
  public static void main(String[] args) throws Exception {
    var os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
    long cpu=os.getProcessCpuTime(),started=System.nanoTime();
    var report=new LinkedHashMap<String,Object>(ValidateArchive.scan(Path.of(args[0]),new LayerContract(Path.of("config/layer-contract.json")),false,Integer.parseInt(args[2])));
    double seconds=(System.nanoTime()-started)/1e9,cpuSeconds=(os.getProcessCpuTime()-cpu)/1e9;
    report.put("benchmark",java.util.Map.of("elapsedSeconds",seconds,"processCpuSeconds",cpuSeconds,"averageCpuCores",cpuSeconds/seconds));
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(),report);
    if(!report.get("status").equals("pass"))throw new IllegalStateException("Full archive validation failed");
  }
}
