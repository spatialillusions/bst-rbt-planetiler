package org.releasablebasemaptiles.diagnostics;

import java.nio.file.*;
import java.io.IOException;

public class TraceOutputPathsSmoke {
  public static void main(String[] args) throws Exception {
    Path work=Path.of(args[0]),real=work.toRealPath();
    Path alias=Path.of("test-output").toAbsolutePath().resolve(Path.of("test-output").toRealPath().relativize(real));
    if(!TraceOutputPaths.createFresh(alias.resolve("path-alias").toString()).equals(real.resolve("path-alias")))throw new AssertionError("Alias containment differs");
    if(!TraceOutputPaths.createFresh(real.resolve("path-physical").toString()).equals(real.resolve("path-physical")))throw new AssertionError("Physical containment differs");
    int rejected=0;
    for(String name:java.util.List.of("",Path.of("test-output").toAbsolutePath().toString(),
      real.resolve("path-alias").toString(),real.resolve("missing-parent/target").toString(),Path.of("test-data/forbidden-agent-output").toAbsolutePath().toString())) {
      try{TraceOutputPaths.createFresh(name);throw new AssertionError("Invalid output accepted: "+name);}
      catch(IOException expected){rejected++;}
    }
    if(rejected!=5)throw new AssertionError("Incomplete path controls");
    System.out.println("PATH_CONTROLS aliases=2 rejected=5");
  }
}
