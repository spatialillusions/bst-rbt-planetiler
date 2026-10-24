import java.nio.file.Path;
import java.util.Set;
import java.io.PrintWriter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

/** Standalone runner: no Maven target/profile mutation during qualification. */
public class ParallelStageSuite {
  public static void main(String[] args) throws Exception {
    var request=LauncherDiscoveryRequestBuilder.request()
      .selectors(DiscoverySelectors.selectClasspathRoots(Set.of(Path.of(args[0])))).build();
    var launcher=LauncherFactory.create();var listener=new SummaryGeneratingListener();
    launcher.registerTestExecutionListeners(listener);launcher.execute(request);
    var summary=listener.getSummary();summary.printTo(new PrintWriter(System.out,true));
    summary.printFailuresTo(new PrintWriter(System.out,true));
    System.out.printf("RESULT tests=%d passed=%d failed=%d skipped=%d%n",summary.getTestsFoundCount(),
      summary.getTestsSucceededCount(),summary.getTestsFailedCount(),summary.getTestsSkippedCount());
    if(summary.getTestsFoundCount()<Integer.parseInt(args[1]) || summary.getTestsFailedCount()!=0 || summary.getTestsSkippedCount()!=0)System.exit(1);
  }
}
