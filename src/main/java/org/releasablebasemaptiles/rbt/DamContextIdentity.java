package org.releasablebasemaptiles.rbt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

/** Exact source and executable identities; a context cannot silently outlive its rules. */
public final class DamContextIdentity {
  private DamContextIdentity() {}
  public static Map<String,String> create(String sourceSha256,Path mappingFolder,String compatibility,String coordinates) throws Exception {
    return create(sourceSha256,mappingFolder,compatibility,coordinates,"legacy");
  }
  public static Map<String,String> create(String sourceSha256,Path mappingFolder,String compatibility,String coordinates,String graphKeys) throws Exception {
    JtsGraphKeys.validate(graphKeys);
    if(!sourceSha256.matches("[0-9a-f]{64}") || !java.util.Set.of("imposm","planetiler").contains(coordinates))throw new IllegalArgumentException("Invalid dam source/coordinate identity");
    var mapping=new TreeMap<String,String>();
    try(var files=Files.list(mappingFolder)){for(var file:files.filter(p->p.toString().endsWith(".yml")).sorted().toList())mapping.put(file.getFileName().toString(),DamDependencyIndex.sha256(file));}
    Path base=mappingFolder.resolveSibling("imposm_base.yml");if(Files.isRegularFile(base))mapping.put("../imposm_base.yml",DamDependencyIndex.sha256(base));
    String mappingJson=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(mapping);
    var hash=java.security.MessageDigest.getInstance("SHA-256");
    String mappingSha=java.util.HexFormat.of().formatHex(hash.digest(mappingJson.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    Path artifact=Path.of(RbtMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    Path sdk=Path.of(com.onthegomap.planetiler.Planetiler.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    if(!Files.isRegularFile(artifact) || !Files.isRegularFile(sdk))throw new IllegalArgumentException("Dam contexts require packaged profile/SDK artifacts");
    String reviews=Files.isRegularFile(SourceGeometryReviews.CONFIG)?DamDependencyIndex.sha256(SourceGeometryReviews.CONFIG):"missing";
    var identity=new TreeMap<>(Map.of("version","dam-target-envelopes-v1","sourceSha256",sourceSha256,"mappingSha256",mappingSha,"tagCompatibility",compatibility,"nodeCoordinates",coordinates,"profileSha256",DamDependencyIndex.sha256(artifact),"sdkSha256",DamDependencyIndex.sha256(sdk),"sourceReviewConfigSha256",reviews));
    if(com.onthegomap.planetiler.reader.osm.RbtSourcePolygonRecovery.enabled())identity.put("sourceGeometryPolicy","complete-source-imposm-recovery-v1");
    return JtsGraphKeys.contextIdentity(identity,graphKeys);
  }
}
