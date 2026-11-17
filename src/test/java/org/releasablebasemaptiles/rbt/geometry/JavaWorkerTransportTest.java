package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.*;

class JavaWorkerTransportTest {
  @Test void orderedIntegerRingsRoundTripWithoutNormalization() throws Exception {
    var geometry=new WKTReader().read("MULTIPOLYGON(((0 0,16 0,16 16,0 16,0 0),(2 2,2 4,4 4,4 2,2 2)),((20 0,24 0,24 4,20 4,20 0)))");
    var writer=new WKBWriter(2,ByteOrderValues.LITTLE_ENDIAN);
    byte[] raw=writer.write(geometry);
    assertArrayEquals(raw,WagyuKernel.encode(WagyuKernel.decode(raw,100)));
  }

  @Test void malformedCoordinatesAndTruncatedFramesAreRejected() throws Exception {
    var writer=new WKBWriter();var reader=new WKTReader();
    byte[] fractional=writer.write(reader.read("POLYGON((0 0,1.5 0,1 1,0 1,0 0))"));
    assertThrows(IOException.class,()->WagyuKernel.decode(fractional,100));
    byte[] valid=writer.write(reader.read("POLYGON((0 0,2 0,2 2,0 2,0 0))"));
    assertThrows(IOException.class,()->WagyuKernel.decode(Arrays.copyOf(valid,valid.length-1),100));
    assertThrows(IOException.class,()->WagyuKernel.decode(valid,4));
    assertThrows(IOException.class,()->WagyuKernel.encode(List.of(new long[]{1,0,0},new long[]{2,1,1})));
  }

  @Test void workerLaunchUsesInstalledJavaAndExplicitBindings() throws Exception {
    var command=JavaWorkerRuntime.command("--operation","mixed");
    assertTrue(command.getFirst().endsWith("java.exe"));
    assertTrue(command.contains(JavaGeometryWorker.class.getName()));
    assertFalse(command.stream().anyMatch(value->value.endsWith(".py")));
    assertEquals(JavaWorkerRuntime.codeSha(),JavaWorkerRuntime.codeSha());
  }
}
