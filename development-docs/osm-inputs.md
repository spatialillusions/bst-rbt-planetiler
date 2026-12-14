# OpenStreetMap inputs for planet and country builds

Start with a current `.osm.pbf` snapshot. The JAR accepts a planet or a local extract you already have. If you have no PBF, the same JAR can resolve an OpenStreetMap planet download or a Geofabrik region, show its size, and download it into a reusable store. Use a separate run directory for receipts, scratch and output.

Install Java 25. Keep the standalone JAR with its accompanying folders. The snapshot verification and extraction commands also require an installed [Osmium executable](https://osmcode.org/osmium-tool/). Examples use PowerShell and absolute paths. Set the paths for your installation, create the request directory, and initialize your source context. [Runtime and packaging](java-standalone-runtime.md)

```powershell
$jar = 'D:/rbt/standalone/planetiler-rbt.jar'
$ctx = 'D:/rbt/context'
New-Item -ItemType Directory -Force D:/rbt/inputs | Out-Null
java -jar $jar init --directory $ctx
```

## Use a local PBF

Save `osm-import.json` with the following fields. Set `scope` to `planet` for the whole OpenStreetMap snapshot and to `regional` for a country or other extract. For `planet`, supply the publisher's HTTPS PBF URL and either the publisher MD5 or an expected SHA-256 from your trusted copy. The example shows a regional input with a separate verification receipt.

```json
{
  "schema": "bst.rbt.osm-import/v1",
  "scope": "regional",
  "input": "D:/rbt/sources/monaco.osm.pbf",
  "receipt": "D:/rbt/inputs/monaco.verified.json",
  "workDirectory": "D:/rbt/work/check-monaco",
  "osmium": "C:/path/to/osmium.exe",
  "checkReferences": "nodes"
}
```

```powershell
java -jar $jar import-osm --working-directory="$ctx" --request D:/rbt/inputs/osm-import.json
```

The import checks the entire PBF with Osmium and records its SHA-256, file identity, bounds, and object counts. `checkReferences` defaults to `none`. `nodes` checks the nodes referenced by ways, and `all` also checks relation members. A country download can omit cross-border relation members. If `all` fails, complete the geographic extract from a larger current parent snapshot before running layers that require those relations. A receipt records the checks that ran. A successful node check alone gives no assurance that every relation is complete.

Keep the receipt with the PBF. Pass the local receipt as `osmReceipt` in a `render` request or `--osm-receipt` in a direct `build`. The default import receipt is `<input>.source.json`. Use a separate `receipt` when the PBF already has a download receipt.

## Rebind a transferred receipt

Share a completed `import-osm` or `extract-osm` receipt with the identical PBF. Obtain the receipt SHA-256 from the sender or a verified source-package inventory. Use its original scope. A recipient can verify the file in one SHA-256 pass and bind the original parse and reference results to the new local file identity. The original receipt may refer to a path on another computer. This mode needs only Java and preserves any layer or zoom limits recorded in the source receipt.

```json
{
  "schema": "bst.rbt.osm-import/v1",
  "scope": "regional",
  "input": "D:/rbt/sources/copied-monaco.osm.pbf",
  "receipt": "D:/rbt/inputs/copied-monaco.verified.json",
  "fromReceipt": "D:/rbt/incoming/monaco.verified.json",
  "fromReceiptSha256": "REPLACE_WITH_TRUSTED_RECEIPT_SHA256"
}
```

```powershell
java -jar $jar import-osm --working-directory="$ctx" --request D:/rbt/inputs/osm-rebind.json
```

Use the local receipt in the render. A changed PBF or a stronger reference check needs a fresh Osmium import. Use a fresh import when you lack a trusted receipt digest. [Transfer and verify a source package](reuse-and-share-sources.md#prepare-a-source-package)

## Download a pinned snapshot

Save `osm-discover.json` and change `area` to `planet`, a Geofabrik extract ID such as `monaco`, or an ISO country code that resolves to one extract. Discovery fetches the provider metadata and checksum. It records the remote PBF and byte length in the plan.

```json
{
  "operation": "discover",
  "area": "monaco"
}
```

```powershell
java -jar $jar acquire osm --working-directory="$ctx" --request D:/rbt/inputs/osm-discover.json --result D:/rbt/inputs/osm-plan.json
```

Check `remote.bytes` in the plan. Set `maximumDownloadBytes` and `reserveBytes` for your storage. These example limits are sized for a small country. For a planet, set both a suitable transfer ceiling and enough free SSD space for extraction and tile generation.

```json
{
  "operation": "sync",
  "plan": "D:/rbt/inputs/osm-plan.json",
  "store": "D:/rbt/sources/osm",
  "allowDownloads": true,
  "maximumDownloadBytes": 10485760,
  "reserveBytes": 1073741824
}
```

```powershell
java -jar $jar acquire osm --working-directory="$ctx" --request D:/rbt/inputs/osm-sync.json --result D:/rbt/inputs/osm-download.json
```

Sync checks the publisher MD5 before accepting the download. Use the result fields `path`, `sha256`, `publisherMd5` and `sourceUrl` as `input`, `sha256`, `providerMd5` and `sourceUrl` in the import request. The following command writes the verification receipt used by the Monaco country example. Set `osmium` to your installed executable.

```powershell
$download = Get-Content D:/rbt/inputs/osm-download.json -Raw | ConvertFrom-Json
@{
  schema = 'bst.rbt.osm-import/v1'
  scope = $download.scope
  input = $download.path
  sha256 = $download.sha256
  providerMd5 = $download.publisherMd5
  sourceUrl = $download.sourceUrl
  receipt = 'D:/rbt/inputs/monaco.verified.json'
  workDirectory = 'D:/rbt/work/check-monaco'
  osmium = 'C:/path/to/osmium.exe'
  checkReferences = 'nodes'
} | ConvertTo-Json | Set-Content -Encoding utf8 D:/rbt/inputs/osm-import.json
java -jar $jar import-osm --working-directory="$ctx" --request D:/rbt/inputs/osm-import.json
```

Use the verification receipt in the [country render request](render-workflow.md#country-request). Keep the download and verification receipts separately. For offline reuse, keep the same plan and store, set `offline` to `true` in the sync request, and use a new `--result` destination. The result's `downloadedBytes` should be zero. When a provider has replaced the snapshot and the old one is unavailable locally, discover again into a new plan.

## Prepare a reference-complete country input

If you have a verified parent snapshot that covers the region and its dependencies, the JAR can ask Osmium to make the extract and retrieve referenced ways, nodes and relations from that parent. Supply `bounds` in west, south, east, north order or replace `bounds` with the absolute `polygon` path to a GeoJSON or Osmosis `.poly` file. Use a polygon when the selection has multiple parts. The tile archive uses Web Mercator and its output bounds are a separate render setting. A tile bounding box alone does not impose a country boundary on every source.

```json
{
  "schema": "bst.rbt.osm-extract/v1",
  "input": "D:/rbt/sources/larger-parent.osm.pbf",
  "parentReceipt": "D:/rbt/inputs/larger-parent.verified.json",
  "osmium": "C:/path/to/osmium.exe",
  "workDirectory": "D:/rbt/work/extract-monaco",
  "bounds": [7.39, 43.72, 7.45, 43.77],
  "checkReferences": "all",
  "maximumWorkBytes": 4294967296,
  "reserveBytes": 2147483648
}
```

```powershell
java -jar $jar extract-osm --working-directory="$ctx" --request D:/rbt/inputs/extract-monaco.json
```

Use the returned `extract.osm.pbf.source.json` as the render input receipt. The extractor records its parent SHA-256 so all included entities can be traced to one snapshot. If the parent itself lacks members the requested selection needs, use a larger parent that contains them. Prefer the smallest verified parent that contains the full selection. Osmium can scan the entire parent several times even for a small country. Keep the work directory until the preparation and render are complete.
