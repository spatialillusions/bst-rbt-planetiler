"""Prepare a bounded building subset from the frozen catalog; reuse completed local objects."""
import argparse
import hashlib
import json
from pathlib import Path
from datetime import datetime, timezone
import duckdb
from lib.overture_stac import select_objects

ROOT = Path(__file__).resolve().parents[1]


def load(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--region", default="stockholm")
    args = parser.parse_args()
    areas = load(ROOT / "config/osm-extracts.json")
    area = next(a for a in areas["extracts"] if a["id"] == args.region)
    catalog_file = ROOT / "config/auxiliary-sources.json"
    catalog = load(catalog_file)
    directory = ROOT / "test-data/prepared/regions" / args.region
    directory.mkdir(parents=True, exist_ok=True)
    output = directory / "overture-buildings.parquet"
    manifest_file = directory / "overture-buildings.source.json"
    digest = hashlib.sha256(catalog_file.read_bytes()).hexdigest()
    if output.exists() and manifest_file.exists():
        previous = load(manifest_file)
        if previous.get("status") == "complete" and previous.get("catalogSha256") == digest and previous.get("processingBounds") == area["processingBounds"]:
            print(f"CACHED {output}", flush=True)
            return
        raise ValueError("Existing regional output belongs to a different input snapshot")
    selected, sources = [], []
    print(f"Selecting frozen Overture {catalog['overtureRelease']} objects through STAC", flush=True)
    for entry in select_objects(ROOT, catalog, area["processingBounds"]):
        path = ROOT / "test-data" / entry["path"]
        sidecar = Path(str(path) + ".source.json")
        use_local = path.exists() and sidecar.exists() and load(sidecar).get("status") == "complete" and path.stat().st_size == entry["expectedBytes"]
        selected.append(str(path) if use_local else entry["url"])
        sources.append({"id": entry["id"], "url": entry["url"], "expectedBytes": entry["expectedBytes"], "etag": entry["etag"], "readFrom": "local" if use_local else "https-range"})
    connection = duckdb.connect()
    connection.execute("INSTALL httpfs; LOAD httpfs; INSTALL spatial; LOAD spatial;")
    connection.execute("SET threads=6; SET memory_limit='4GB'; SET preserve_insertion_order=false;")
    connection.execute("SET geometry_always_xy=true")
    temp = ROOT / "test-output/tmp/overture-region"
    temp.mkdir(parents=True, exist_ok=True)
    connection.execute(f"SET temp_directory={literal(temp)}")
    west, south, east, north = map(float, area["processingBounds"])
    inputs = "[" + ",".join(literal(p) for p in selected) + "]"
    query = f"""
      SELECT id, names.primary AS name, subtype, class, has_parts, height,
             ST_Area_Spheroid(geometry) AS area, geometry
      FROM read_parquet({inputs}, union_by_name=true)
      WHERE bbox.xmax >= {west} AND bbox.xmin <= {east}
        AND bbox.ymax >= {south} AND bbox.ymin <= {north}
        AND ST_Intersects(geometry, ST_MakeEnvelope({west}, {south}, {east}, {north}))
        AND ST_Area_Spheroid(geometry) >= 1
    """
    partial = Path(str(output) + ".part")
    if partial.exists():
        partial.rename(Path(str(partial) + ".abandoned-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")))
    print(f"Preparing {args.region} from {len(sources)} pinned objects ({sum(s['readFrom']=='local' for s in sources)} local)", flush=True)
    started = datetime.now(timezone.utc).isoformat()
    connection.execute(f"COPY ({query}) TO {literal(partial)} (FORMAT PARQUET)")
    count = connection.execute(f"SELECT count(*) FROM read_parquet({literal(partial)})").fetchone()[0]
    geo = connection.execute(f"SELECT value FROM parquet_kv_metadata({literal(partial)}) WHERE key='geo'::BLOB").fetchall()
    if not count or not geo:
        raise ValueError("Prepared building subset is empty or lacks GeoParquet metadata")
    partial.replace(output)
    with output.open("rb") as stream:
        output_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    manifest = {"status": "complete", "region": args.region, "catalogSha256": digest, "overtureRelease": catalog["overtureRelease"], "processingBounds": area["processingBounds"], "rows": count, "sha256": output_hash, "bytes": output.stat().st_size, "duckdbVersion": duckdb.__version__, "extensions": connection.execute("SELECT extension_name, extension_version FROM duckdb_extensions() WHERE loaded").fetchall(), "geometryAxisOrder": "xy", "areaRule": "ST_Area_Spheroid source WGS84 geometry, >=1 m2", "startedUtc": started, "completedUtc": datetime.now(timezone.utc).isoformat(), "sources": sources}
    manifest_file.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"PREPARED {count} buildings: {output}", flush=True)


if __name__ == "__main__":
    main()
