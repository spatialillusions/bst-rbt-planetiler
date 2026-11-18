package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/** Age controls metadata checks. Frozen run/release selections remain authoritative. */
public final class AcquisitionPolicy {
  public final boolean offline;
  public final boolean allowDownloads;
  public final long reserveBytes;
  public final long maximumObjectBytes;
  public final long maximumMetadataBytes;
  private final long maximumDownloadBytes;
  private final long maximumAgeSeconds;
  private final JsonNode overrides;
  private long downloadedBytes;

  public AcquisitionPolicy(JsonNode request) throws Exception {
    offline = request.path("offline").asBoolean(false);
    allowDownloads = request.path("allowDownloads").asBoolean(false);
    reserveBytes = number(request, "reserveBytes", 5_000_000_000L);
    maximumObjectBytes = number(request, "maximumObjectBytes", 1024L * 1024 * MIB);
    maximumMetadataBytes = number(request, "maximumMetadataBytes", 64 * MIB);
    maximumDownloadBytes = number(request, "maximumDownloadBytes", 0);
    maximumAgeSeconds = number(request, "maxAgeSeconds", 86400);
    overrides = request.path("sourceMaxAgeSeconds");
    require(reserveBytes >= 0 && maximumObjectBytes > 0 && maximumMetadataBytes > 0
      && maximumMetadataBytes <= 256 * MIB && maximumDownloadBytes >= 0 && maximumAgeSeconds >= 0,
      "Finite nonnegative acquisition budgets required");
    require(overrides.isMissingNode() || overrides.isObject(), "Per-source ages must be an object");
    var fields = overrides.fields();
    while (fields.hasNext()) {
      var field = fields.next();
      require(field.getValue().isIntegralNumber() && field.getValue().canConvertToLong()
        && field.getValue().longValue() >= 0, "Invalid source metadata age " + field.getKey());
    }
  }

  public boolean checkDue(String id, JsonNode metadata, Instant now) throws Exception {
    long age = number(overrides, id, maximumAgeSeconds);
    if (!metadata.hasNonNull("checkedUtc")) return true;
    Instant checked = Instant.parse(metadata.path("checkedUtc").asText());
    return checked.isAfter(now) || java.time.Duration.between(checked, now).getSeconds() >= age;
  }

  public synchronized void admit(long bytes) throws Exception {
    require(bytes >= 0, "Negative transfer admission");
    require(!offline && allowDownloads && bytes <= maximumDownloadBytes - downloadedBytes,
      "Downloads require opt-in, online mode and sufficient transfer budget");
  }

  public synchronized void charge(long bytes) throws Exception {
    admit(bytes);
    downloadedBytes = Math.addExact(downloadedBytes, bytes);
  }

  public synchronized long downloadedBytes() { return downloadedBytes; }
}
