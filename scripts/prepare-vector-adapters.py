"""Create exact selected-layer EPSG:4326 GeoPackages for Planetiler readers.

Uses validated source manifests; preserves fields, feature IDs and feature counts.
Never replaces raw inputs. Existing generated packages are rebuilt on input change.
"""
from lib.storage_paths import repository_relative
import argparse
import hashlib
import json
from pathlib import Path
import re
import sqlite3
from contextlib import closing
from osgeo import gdal, ogr

ROOT = Path(__file__).resolve().parents[1]
gdal.UseExceptions()
ogr.UseExceptions()


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def prepare(source_id):
    source_manifest = ROOT / "test-data/prepared/auxiliary" / source_id / "prepared.json"
    source = read(source_manifest)
    if source["status"] != "complete":
        raise ValueError("Source is not validated")
    selected = source["validations"]
    if source_id == "natural_earth_10m":
        referenced = set()
        for sql in (ROOT / "vendor/rbt-schema/carto_sql").glob("*.sql"):
            referenced.update(re.findall(r"aux_data\.(ne_\w+)", sql.read_text(encoding="utf-8")))
        selected = [v for v in selected if v["logicalLayer"] in referenced]
        # Centerlines are a separate source, not a table in the NE package.
        missing = referenced - {v["logicalLayer"] for v in selected} - {"ne_physical_centerlines"} - {"ne_10m_bathymetry_"+v for v in ("a_10000","b_9000","c_8000","d_7000","e_6000","f_5000","g_4000","h_3000","i_2000","j_1000","k_200")}
        if missing:
            raise ValueError(f"Missing selected NE layers: {missing}")
    destination = ROOT / "test-data/prepared/adapters" / source_id
    destination.mkdir(parents=True, exist_ok=True)
    output = destination / "selected.gpkg"
    manifest = destination / "selected.source.json"
    signature = {"sourceManifestSha256": digest(source_manifest), "selected": [v["logicalLayer"] for v in selected], "targetCrs": "EPSG:4326", "gdalVersion": gdal.VersionInfo("RELEASE_NAME"), "storagePathsHelperSha256": digest(ROOT/'scripts/lib/storage_paths.py')}
    if manifest.exists() and output.exists():
        old = read(manifest)
        if old.get("signature") == signature and old.get("bytes") == output.stat().st_size and old.get("status") == "complete":
            print(f"CACHED adapter {source_id}", flush=True)
            return
    temporary = destination / "selected.part.gpkg"
    if temporary.exists():
        # This is an explicitly named generated file, never a raw/reference source.
        temporary.rename(destination / f"abandoned-{temporary.stat().st_mtime_ns}.gpkg")
    counts = []
    for item in selected:
        data = ROOT / item["path"]
        options = ["-preserve_fid", "-t_srs", "EPSG:4326", "-nlt", "GEOMETRY", "-nln", item["logicalLayer"], "-lco", "SPATIAL_INDEX=YES"]
        if temporary.exists():
            options += ["-update"]
        result = gdal.VectorTranslate(str(temporary), str(data), format="GPKG", layers=[item["sourceLayer"]], options=options)
        if result is None:
            raise ValueError(f"Conversion failed: {source_id}/{item['logicalLayer']}")
        result = None
        check = ogr.Open(str(temporary), 0)
        layer = check.GetLayerByName(item["logicalLayer"])
        count = layer.GetFeatureCount()
        if count != item["featureCount"]:
            raise ValueError(f"Feature count changed: {count} != {item['featureCount']}")
        fields = [layer.GetLayerDefn().GetFieldDefn(i).GetName() for i in range(layer.GetLayerDefn().GetFieldCount())]
        expected_fields = [f["name"] for f in item["fields"]]
        if fields != expected_fields:
            raise ValueError("Conversion changed field names/order")
        if layer.GetSpatialRef().GetAuthorityCode(None) != "4326":
            raise ValueError("Conversion CRS mismatch")
        counts.append({"layer": item["logicalLayer"], "features": count})
        layer = None
        check = None
        print(f"ADAPTER {source_id}/{item['logicalLayer']}: {count}", flush=True)
    with closing(sqlite3.connect(f"file:{temporary.as_posix()}?mode=ro", uri=True)) as connection:
        if connection.execute("PRAGMA quick_check").fetchone()[0] != "ok":
            raise ValueError("GeoPackage integrity failure")
    temporary.replace(output)
    report = {"status": "complete", "signature": signature, "path": str(repository_relative(output)), "bytes": output.stat().st_size, "sha256": digest(output), "layers": counts}
    manifest.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", default="natural_earth_10m,disdi,ne_physical_centerlines")
    args = parser.parse_args()
    for source_id in args.only.split(","):
        prepare(source_id)
