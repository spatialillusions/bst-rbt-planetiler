package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.MIB;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.readBytes;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Explicit approved static-source binding for ordinary regional/world builds. */
final class GebcoBathymetryInputs implements AutoCloseable {
  static final String DEFAULT_SELECTOR = "test-data/prepared/auxiliary/gebco_bathymetry/selected.source.json";
  private final List<SourceAcquisitionSupport.SourceGuard> guards=new ArrayList<>();
  private final Set<Path> dependencies = new LinkedHashSet<>();
  private final Map<String,Path> tiers=new LinkedHashMap<>();
  final Map<String,Object> provenance;
  final GebcoBathymetryMain.BathymetryProfile profile;

  private void guard(Path path) throws Exception {
    if (dependencies.add(path)) guards.add(new SourceAcquisitionSupport.SourceGuard(path));
  }
  private static void require(boolean valid,String message) { if(!valid)throw new IllegalArgumentException(message); }

  private void verifyEvidence(Path directory, JsonNode evidence, String name) throws Exception {
    Path relative=Path.of(evidence.path("path").asText());
    require(!relative.isAbsolute(),"Qualification evidence must be portable");
    Path path=directory.resolve(relative).toRealPath();
    require(path.startsWith(directory)&&Files.isRegularFile(path)&&Files.size(path)<=16L*1024*1024,
      "Qualification evidence escapes root or is unbounded");
    guard(path);
    require(Files.size(path)==evidence.path("bytes").asLong(-1)&&sha(path).equals(evidence.path("sha256").asText()),
      "Qualification evidence hash differs: "+name);
  }

  GebcoBathymetryInputs(Path manifest,Path qualification) throws Exception {
    this(manifest, qualification, true);
  }

  private GebcoBathymetryInputs(Path manifest, Path qualification, boolean persistIdentityBindings) throws Exception {
    manifest=manifest.toRealPath();qualification=qualification.toRealPath();
    try {
      guard(manifest);guard(qualification);
      guards.add(new SourceAcquisitionSupport.SourceGuard(GebcoBathymetryMain.runtimeJar()));
      var json=new ObjectMapper();
      byte[] manifestBytes=readBytes(manifest,16*MIB), qualificationBytes=readBytes(qualification,16*MIB);
      var state=json.readTree(manifestBytes);var accepted=json.readTree(qualificationBytes);
      String manifestSha=sha(manifestBytes), qualificationSha=sha(qualificationBytes);
      require(state.path("schema").asText().equals("bst.gebco-bathymetry/v1")&&state.path("status").asText().equals("candidate")&&
        state.path("coverage").asText().equals("global"),"Complete global GEBCO artifact required");
      require(accepted.path("schema").asText().equals("bst.gebco-bathymetry-qualification/v1")&&accepted.path("status").asText().equals("qualified")&&
        accepted.path("manifestSha256").asText().equals(manifestSha)&&accepted.path("recipeFingerprint").asText().equals(state.path("fingerprint").asText())&&
        accepted.path("encoderImplementationSha256").asText().equals(GebcoBathymetryMain.implementationIdentity()),"GEBCO qualification does not bind this artifact/encoder");
      var documents=new java.util.HashSet<String>();
      for(var row:state.path("documentation")) {
        String name=row.path("path").asText();
        require(Set.of("GEBCO_Grid_documentation.pdf","GEBCO_Grid_terms_of_use.pdf").contains(name)&&documents.add(name),"Unexpected/duplicate GEBCO source document");
        Path path=manifest.getParent().resolve(name).toRealPath();require(path.getParent().equals(manifest.getParent()),"GEBCO source document escapes artifact");
        guard(path);require(Files.size(path)==row.path("bytes").asLong(-1)&&sha(path).equals(row.path("sha256").asText()),"GEBCO source document differs");
      }
      require(documents.size()==2,"Retained GEBCO documentation/terms required");
      for(String check:List.of("globalInventory","integerCoverage","seams","tileSizes","browserReview")) {
        var result=accepted.path("checks").path(check);
        require(result.path("status").asText().equals("passed"),"GEBCO qualified check missing: "+check);
        verifyEvidence(qualification.getParent(),result.path("evidence"),check);
      }
      for (String supplemental : List.of("rendererRingBudget", "encoderEquivalence")) {
        if (accepted.has(supplemental)) verifyEvidence(qualification.getParent(), accepted.path(supplemental), supplemental);
      }
      var zooms=new LinkedHashMap<String,Integer>();var unique=new java.util.HashSet<Integer>();
      for(var row:state.path("outputs")) {
        int zoom=row.path("zoom").asInt(-1);require(zoom>=0&&zoom<=8&&unique.add(zoom),"Invalid/duplicate GEBCO tier zoom");
        Path relative=Path.of(row.path("path").asText());require(!relative.isAbsolute()&&relative.getNameCount()==1,"Portable GEBCO tier basename required");
        Path path=manifest.getParent().resolve(relative).toRealPath();require(path.getParent().equals(manifest.getParent()),"GEBCO tier escapes artifact root");
        for(var previous:tiers.values())require(!Files.isSameFile(path,previous),"Aliased GEBCO tiers");
        guard(path);require(Files.size(path)==row.path("bytes").asLong() &&
          SourceAcquisitionSupport.verifiedDigest(path,row,persistIdentityBindings).equals(row.path("sha256").asText()),"Qualified GEBCO tier digest differs");
        String source="gebco_bathymetry_z"+zoom;tiers.put(source,path);zooms.put(source,zoom);
      }
      require(unique.equals(Set.of(0,1,2,3,4,5,6,7,8)),"All nine qualified GEBCO tiers required");
      profile=new GebcoBathymetryMain.BathymetryProfile(zooms);
      provenance=new LinkedHashMap<>(Map.of("id","gebco_bathymetry","path",manifest.toString(),"bytes",Files.size(manifest),
        "sha256",manifestSha,"provenanceFile",manifest.toString(),"provenanceSha256",manifestSha,
        "qualificationFile",qualification.toString(),"qualificationSha256",qualificationSha,
        "recipeFingerprint",state.path("fingerprint").asText(),"attribution",state.path("attribution").asText()));
      provenance.put("doi",state.path("doi").asText());provenance.put("outputs",json.convertValue(state.path("outputs"),List.class));
      var sourceRecipe=state.path("recipe");
      while(sourceRecipe.has("sourceRecipe"))sourceRecipe=sourceRecipe.path("sourceRecipe");
      provenance.put("epoch",2026);provenance.put("epochMeaning","GEBCO compilation edition year; source measurements have varying ages");
      provenance.put("sourceArchive",json.convertValue(sourceRecipe.path("source"),Object.class));
      provenance.put("oceanMaskPins",json.convertValue(sourceRecipe.path("masks"),Object.class));
      provenance.put("documentation",json.convertValue(state.path("documentation"),List.class));
      provenance.put("citation","GEBCO Compilation Group (2026) GEBCO 2026 Grid");
      provenance.put("sourceUrl","https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid");
      provenance.put("licensing",Map.of("GEBCO","Public domain subject to retained source terms and required acknowledgement",
        "overviewOceanMask","Natural Earth public domain","detailedOceanMask","© OpenStreetMap contributors; ODbL 1.0"));
      provenance.put("limitations","Generalized basemap derivative, not for navigation or safety at sea; GEBCO ice-surface elevation, varying local vertical datums; unknown depths remain unknown");
    } catch(Exception failure) { try{close();}catch(Exception close){failure.addSuppressed(close);}throw failure; }
  }
  static boolean requested(Arguments args) {
    return !args.getString("bathymetry_source","auto, gebco, or natural-earth","auto").equals("natural-earth")&&
      !args.getString("gebco_manifest","Explicit qualified GEBCO manifest","").isBlank();
  }

  record PublicSelection(boolean gebco, List<String> arguments, List<Path> inputs) {}

  static PublicSelection planSelection(Path context, Path explicitSelector) throws Exception {
    Path selector = explicitSelector == null ? context.resolve(DEFAULT_SELECTOR) : explicitSelector;
    if (explicitSelector == null && Files.notExists(selector, LinkOption.NOFOLLOW_LINKS)) {
      return new PublicSelection(false, List.of("--bathymetry-source=natural-earth"), List.of());
    }
    Path physicalSelector = selector.toRealPath();
    try (var guard = new SourceAcquisitionSupport.SourceGuard(physicalSelector)) {
      var resolved = readSelector(physicalSelector);
      // The worker verifies these frozen pins even if the default selector changes.
      var arguments = resolved.entrySet().stream().map(entry ->
        "--" + entry.getKey().replace('_', '-') + "=" + entry.getValue()).toList();
      try (var binding = open(Arguments.of(resolved), false, resolved.get("gebco_selection_sha256"))) {
        return new PublicSelection(true, arguments, List.copyOf(binding.dependencies));
      }
    }
  }

  static Arguments resolveSelection(Arguments args,boolean bathymetryEnabled) throws Exception {
    String mode=args.getString("bathymetry_source","auto, gebco, or natural-earth","auto");
    require(Set.of("auto","gebco","natural-earth").contains(mode),"Unknown bathymetry source selection");
    if(!bathymetryEnabled||mode.equals("natural-earth"))return Arguments.of("bathymetry_source","natural-earth").orElse(args);
    String manifest=args.getString("gebco_manifest","Explicit qualified GEBCO manifest","");
    String qualification=args.getString("gebco_qualification","Explicit qualification receipt","");
    require(manifest.isBlank()==qualification.isBlank(),"GEBCO manifest and qualification must be supplied together");
    if(!manifest.isBlank())return args;
    Path selector=Path.of(args.getString("gebco_selector","Portable prepared-context approved selector",
      DEFAULT_SELECTOR));
    if(Files.notExists(selector, LinkOption.NOFOLLOW_LINKS)) {
      require(mode.equals("auto"),"No approved GEBCO selection: install a qualified artifact or supply manifest and qualification");
      return Arguments.of("bathymetry_source","natural-earth").orElse(args);
    }
    return Arguments.of(resolveSelector(selector)).orElse(args);
  }

  private static Map<String,String> resolveSelector(Path selector) throws Exception {
    selector=selector.toRealPath();
    try(var guard=new SourceAcquisitionSupport.SourceGuard(selector)) {
      return readSelector(selector);
    }
  }

  private static Map<String,String> readSelector(Path selector) throws Exception {
    byte[] selectorBytes=readBytes(selector,16*MIB);
    var state=new ObjectMapper().readTree(selectorBytes);
    require(state.path("schema").asText().equals("bst.gebco-bathymetry-selection/v1")&&state.path("status").asText().equals("approved"),"Approved GEBCO selector required");
    var values=new LinkedHashMap<String,String>();
    for(String role:List.of("manifest","qualification")) {
      var pin=state.path(role);Path relative=Path.of(pin.path("path").asText());
      require(!relative.isAbsolute(),"Selector asset paths must be relative");
      Path path=selector.getParent().resolve(relative).toRealPath();
      require(path.startsWith(selector.getParent())&&Files.isRegularFile(path),"Selected GEBCO asset escapes prepared context");
      require(Files.size(path)==pin.path("bytes").asLong(-1)&&pin.path("sha256").asText().matches("[a-f0-9]{64}"),
        "Selected GEBCO asset pin is invalid");
      values.put("gebco_"+role,path.toString());
      values.put("gebco_selected_"+role+"_sha256",pin.path("sha256").asText());
    }
    values.put("gebco_selection_file",selector.toString());
    values.put("gebco_selection_sha256",sha(selectorBytes));
    values.put("bathymetry_source","gebco");
    return values;
  }
  static GebcoBathymetryInputs open(Arguments args) throws Exception {
    return open(args, true, null);
  }

  private static GebcoBathymetryInputs open(Arguments args, boolean persistIdentityBindings, String heldSelectorSha)
      throws Exception {
    var inputs=new GebcoBathymetryInputs(Path.of(args.getString("gebco_manifest","Explicit qualified GEBCO manifest",null)),
      Path.of(args.getString("gebco_qualification","Approval with bound global/renderer evidence",null)), persistIdentityBindings);
    try {
      String selected=args.getString("gebco_selection_file","Resolved portable selector","");
      if(!selected.isBlank()) {
        require(inputs.provenance.get("sha256").equals(args.getString("gebco_selected_manifest_sha256","Selector's frozen manifest pin",null)),"Selected GEBCO manifest changed after resolution");
        require(inputs.provenance.get("qualificationSha256").equals(args.getString("gebco_selected_qualification_sha256","Selector's frozen approval pin",null)),"Selected GEBCO qualification changed after resolution");
        Path path=Path.of(selected).toRealPath();
        String hash;
        if (heldSelectorSha == null) {
          inputs.guard(path);
          hash=sha(path);
        } else {
          // Public planning already read and hashed this selector under its live guard.
          inputs.dependencies.add(path);
          hash=heldSelectorSha;
        }
        require(hash.equals(args.getString("gebco_selection_sha256","Frozen selector digest",null)),"GEBCO selector changed during binding");
        inputs.provenance.put("selectionFile",path.toString());inputs.provenance.put("selectionSha256",hash);
      }
      return inputs;
    } catch(Exception failure) {try{inputs.close();}catch(Exception close){failure.addSuppressed(close);}throw failure;}
  }
  void register(Planetiler builder,int minimumZoom,int maximumZoom) {
    tiers.forEach((source,path)->{int zoom=Integer.parseInt(source.substring("gebco_bathymetry_z".length()));
      if(zoom>=minimumZoom&&zoom<=maximumZoom)builder.addGeoPackageSource(source,path,null);});
  }
  void recheck() throws Exception { for(var guard:guards)guard.recheck(); }
  @Override public void close() throws Exception {
    Exception failed=null;
    for(int i=guards.size()-1;i>=0;i--)try{guards.get(i).close();}catch(Exception failure){if(failed==null)failed=failure;else failed.addSuppressed(failure);}
    guards.clear();if(failed!=null)throw failed;
  }
}
