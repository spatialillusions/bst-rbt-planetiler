package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Streaming UTF-8 CSV/TSV with quoted fields; identifiers are always strings. */
public final class TabularReader {
  private TabularReader() {}
  public static long read(Path path, char delimiter, Set<String> required, Consumer<Map<String, Object>> consumer) throws Exception {
    return read(path,delimiter,required,consumer,false);
  }
  public static long read(Path path, char delimiter, Set<String> required, Consumer<Map<String, Object>> consumer, boolean allowEmpty) throws Exception {
    var schema = CsvSchema.emptySchema().withHeader().withColumnSeparator(delimiter);
    long count = 0;
    try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
      reader.mark(1); if (reader.read() != '\ufeff') reader.reset();
      try (var rows = new CsvMapper().readerFor(Map.class).with(schema).readValues(reader)) {
        while (rows.hasNext()) {
          @SuppressWarnings("unchecked") var raw = (Map<String, Object>) rows.next();
          var row = new LinkedHashMap<String, Object>();
          raw.forEach((key, value) -> row.put(key.toLowerCase(Locale.ROOT), value == null ? "" : value));
          if (count == 0 && !row.keySet().containsAll(required)) throw new IllegalArgumentException("Missing required columns in " + path + ": " + required);
          consumer.accept(row); count++;
        }
        if (count == 0 && allowEmpty) {
          var headers = ((CsvSchema)rows.getParser().getSchema()).getColumnNames().stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
          if (!headers.containsAll(required)) throw new IllegalArgumentException("Missing required columns in empty source " + path);
        }
      }
    }
    if (count == 0 && !allowEmpty) throw new IllegalArgumentException("Empty tabular source: " + path);
    return count;
  }
}
