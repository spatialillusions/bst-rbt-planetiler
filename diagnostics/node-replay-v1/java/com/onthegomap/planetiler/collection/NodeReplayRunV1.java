package com.onthegomap.planetiler.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;

/** Qualified-fixture replay, every expected present/missing result checked. */
public final class NodeReplayRunV1 {
  public static void main(String[] args) throws Exception {
    ReadonlyNodeReplayV1.verifySdk(Path.of(args[0]));
    var fixtures=new ObjectMapper().readTree(Path.of(args[1]).toFile());
    Path scratch=Path.of(args[2]);Files.createDirectory(scratch);var results=new ArrayList<Object>();
    for(var test:fixtures.path("cases")) {
      String name=test.path("name").asText();Path dir=Path.of(test.path("directory").asText());
      for(String kind:name.equals("low")?List.of("sortedtable","sparsearray","array"):List.of("sortedtable","sparsearray")) {
        Path source=dir.resolve(kind.equals("sortedtable")?"source-sorted":kind.equals("sparsearray")?"source-sparse.bin":"source-array.bin");
        long count=0,missing=0;
        try(var map=ReadonlyNodeReplayV1.open(kind,source,dir.resolve("rebuilt-indexes"),scratch.resolve(name+"-"+kind),4)) {
          for(var probe:test.path("probes")) {
            long id=Long.parseLong(probe.path("key").asText()),expected=Long.parseLong(probe.path("value").asText());
            if(map.get(id)!=expected)throw new AssertionError(kind+" wrong value at "+id);
            count++;if(expected==LongLongMap.MISSING_VALUE)missing++;
          }
        }
        if(!Files.exists(source))throw new AssertionError("Read-only close deleted input");
        results.add(Map.of("fixture",name,"store",kind,"checked",count,"missing",missing));
      }
    }
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[3]).toFile(),Map.of("status","pass","cases",results));
  }
}
