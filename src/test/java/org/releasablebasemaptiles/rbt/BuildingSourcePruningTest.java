package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildingSourcePruningTest {
  @TempDir Path directory;
  final ObjectMapper json=new ObjectMapper();
  BuildingSelection selection(List<List<Double>> rectangles) throws Exception {
    Path path=directory.resolve(java.util.UUID.randomUUID()+".json");
    json.writeValue(path.toFile(),Map.of("formatVersion",1,"purpose","owned-building-shard","rectangles",rectangles));return BuildingSelection.load(path);
  }
  @Test void fileBboxExcludesPolarInputButWrappedRectanglesRetainItOnlyOnce() throws Exception {
    Path source=Path.of("src/test/resources/fixtures/building-dateline-synthetic.parquet");
    var verified=new RawBuildingInputs.Selection(List.of(source),Map.of("files",List.of(Map.of("path",source.toString(),"id","synthetic"))));
    var polar=RawBuildingInputs.pruneToSourceSelection(verified,selection(List.of(List.of(-180d,80d,-179d,85d))));
    assertTrue(polar.paths().isEmpty());assertEquals(verified.provenance().get("files"),polar.provenance().get("files"));
    var wrapped=RawBuildingInputs.pruneToSourceSelection(verified,selection(List.of(List.of(-180d,19d,-179d,23d),List.of(179d,19d,180d,23d))));
    assertEquals(List.of(source),wrapped.paths());assertEquals(verified.provenance().get("files"),wrapped.provenance().get("files"));
    @SuppressWarnings("unchecked") var pruning=(Map<String,Object>)wrapped.provenance().get("selectionPruning");
    assertEquals(1,pruning.get("retainedFiles"));assertEquals(1,pruning.get("candidateFiles"));
  }
}
