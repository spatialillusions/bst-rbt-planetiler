"""Verify auxiliary content and safely extract archives without altering raw downloads."""
from __future__ import annotations

from lib.storage_paths import repository_relative
import argparse
import csv
import fnmatch
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import sqlite3
import stat
import sys
import zipfile
from datetime import datetime, timezone

ROOT = Path(__file__).resolve().parents[1]


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path: Path, data):
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    temporary.replace(path)


def extract_verified(archive: Path, destination: Path):
    """ZipExtFile verifies each member's CRC at EOF, including during the streamed extraction."""
    destination.mkdir(parents=True, exist_ok=True)
    result = []
    with zipfile.ZipFile(archive) as source:
        for member in source.infolist():
            target = (destination / member.filename).resolve()
            if not target.is_relative_to(destination.resolve()) or stat.S_ISLNK(member.external_attr >> 16):
                raise ValueError(f"Unsafe ZIP member: {member.filename}")
            if member.is_dir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            if shutil.disk_usage(destination).free < member.file_size + 5_000_000_000:
                raise OSError("Insufficient headroom for extraction; preserve reference assets")
            target.parent.mkdir(parents=True, exist_ok=True)
            temporary = Path(str(target) + ".part")
            with source.open(member) as incoming, temporary.open("wb") as output:
                shutil.copyfileobj(incoming, output, length=1024 * 1024)
            if temporary.stat().st_size != member.file_size:
                raise ValueError(f"Wrong extracted size: {member.filename}")
            temporary.replace(target)
            result.append({"path": str(repository_relative(target)), "bytes": member.file_size, "crc32": f"{member.CRC:08x}"})
    return result


def resolve_member(entry, load, extracted: Path, raw: Path) -> Path:
    if not entry["zipped"]:
        return raw
    filename = load.get("aux_file_name")
    if entry["format"] == "gdb":
        candidates = list(extracted.rglob("*.gdb"))
    else:
        candidates = [p for p in extracted.rglob("*") if p.is_file() and filename and p.name.casefold() == filename.casefold()]
    if len(candidates) != 1:
        raise ValueError(f"Expected one {filename or entry['format']} member, found {candidates}")
    return candidates[0]


def inspect_vector(path: Path, load, deep: bool):
    from osgeo import gdal, ogr, osr
    gdal.UseExceptions()
    ogr.UseExceptions()
    dataset = ogr.Open(str(path), 0)
    if dataset is None:
        raise ValueError(f"GDAL cannot open {path}")
    selector = load.get("aux_source_name") or load.get("aux_layer_name")
    available = [dataset.GetLayerByIndex(i).GetName() for i in range(dataset.GetLayerCount())]
    if selector:
        selectors = [selector.casefold()]
        if load.get("aux_folder_name") == "disdi" and load.get("aux_layer_name") == "MirtaLocations":
            selectors.append("*mirtalocations_p")
        selected = [name for name in available if any(fnmatch.fnmatchcase(name.casefold(), pattern) for pattern in selectors)]
    else:
        selected = available
    if len(selected) != 1:
        raise ValueError(f"Expected one layer matching {selector!r} in {path}, found {selected}")
    layer = dataset.GetLayerByName(selected[0])
    definition = layer.GetLayerDefn()
    fields = [{"name": definition.GetFieldDefn(i).GetName(), "type": definition.GetFieldDefn(i).GetTypeName()} for i in range(definition.GetFieldCount())]
    if len({f["name"].casefold() for f in fields}) != len(fields):
        raise ValueError(f"Ambiguous case-folded field names: {path}")
    spatial = layer.GetSpatialRef()
    bathymetry = re.fullmatch(r'ne_10m_bathymetry_[a-k]_(200|1000|2000|3000|4000|5000|6000|7000|8000|9000|10000)', (load.get('aux_layer_name') or ''))
    if bathymetry:
        for suffix in ('.shp','.shx','.dbf','.prj'):
            if not path.with_suffix(suffix).is_file():raise ValueError('Incomplete bathymetry sidecars: '+str(path))
        expected_crs=osr.SpatialReference();expected_crs.ImportFromEPSG(4326)
        expected_crs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
        if spatial is None or not spatial.IsSame(expected_crs):raise ValueError('Bathymetry CRS must be EPSG:4326')
        depth_field=next((f['name'] for f in fields if f['name'].casefold()=='depth'),None)
        if depth_field is None:raise ValueError('Bathymetry depth field missing')
    checked_geometry = 0
    for feature in layer:
        if bathymetry and feature.GetField(depth_field)!=int(bathymetry.group(1)):raise ValueError('Bathymetry band/depth mismatch')
        geometry = feature.GetGeometryRef()
        if geometry is not None and not geometry.IsEmpty():
            if bathymetry and ogr.GT_Flatten(geometry.GetGeometryType()) not in (ogr.wkbPolygon,ogr.wkbMultiPolygon):raise ValueError('Bathymetry requires polygon geometry')
            geometry.ExportToWkb()
            checked_geometry += 1
        if checked_geometry >= 10 and not bathymetry:
            break
    if bathymetry and checked_geometry!=layer.GetFeatureCount():raise ValueError('Bathymetry has null/empty/unreadable geometry')
    result = {"path": str(repository_relative(path)), "sourceLayer": selected[0], "logicalLayer": load.get("aux_layer_name") or entry_logical_name(load), "featureCount": layer.GetFeatureCount(), "fields": fields, "sampleGeometriesDecoded": checked_geometry, "crs": spatial.ExportToWkt() if spatial else None}
    dataset = None
    if deep and path.suffix.lower() == ".gpkg":
        with sqlite3.connect(path.as_uri() + "?mode=ro", uri=True) as db:
            integrity = [row[0] for row in db.execute("PRAGMA quick_check")]
            if integrity != ["ok"]:
                raise ValueError(f"GeoPackage quick_check failed: {integrity}")
        result["sqliteQuickCheck"] = "ok"
    return result


def entry_logical_name(load):
    return Path(load.get("aux_file_name", "unknown")).stem.lower()


def inspect_text(entry, path: Path):
    delimiter = "\t" if entry["id"].startswith("nga_") else "|" if entry["id"] == "usgs_domestic_names" else ","
    flags = " ".join(load.get("aux_load_options", "") or "" for load in entry["importLayers"])
    x_match = re.search(r"X_POSSIBLE_NAMES=(\w+)", flags)
    y_match = re.search(r"Y_POSSIBLE_NAMES=(\w+)", flags)
    rows = missing_coordinates = invalid_coordinates = 0
    unwrapped_longitudes = []
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.reader(stream, delimiter=delimiter, strict=True)
        header = next(reader)
        lowered = [name.casefold() for name in header]
        if len(header) < 2 or len(set(lowered)) != len(header):
            raise ValueError(f"Invalid/duplicate source headers: {path}")
        x_name = x_match.group(1).casefold() if x_match else None
        y_name = y_match.group(1).casefold() if y_match else None
        # OurAirports runways is a relational table; its RBT import options name absent generic coordinate columns.
        if entry["id"] == "ourairports_runways":
            x_name = y_name = None
        if x_name and (x_name not in lowered or y_name not in lowered):
            raise ValueError(f"Missing expected coordinate columns: {path}")
        for record in reader:
            if not record:
                continue
            rows += 1
            if len(record) != len(header):
                raise ValueError(f"Wrong column count at record {rows}: {path}")
            if x_name:
                x, y = record[lowered.index(x_name)], record[lowered.index(y_name)]
                if not x or not y:
                    missing_coordinates += 1
                else:
                    try:
                        longitude, latitude = float(x), float(y)
                        if not (math.isfinite(longitude) and math.isfinite(latitude) and -540 <= longitude <= 540 and -90 <= latitude <= 90):
                            invalid_coordinates += 1
                        elif not -180 <= longitude <= 180:
                            unwrapped_longitudes.append({"record": rows, "longitude": longitude, "latitude": latitude, "normalizedLongitude": (longitude + 180) % 360 - 180})
                    except ValueError:
                        invalid_coordinates += 1
    if not rows:
        raise ValueError(f"Source has no data records: {path}")
    if invalid_coordinates:
        raise ValueError(f"Out-of-range/unparseable coordinates: {invalid_coordinates} in {path}")
    return {"path": str(repository_relative(path)), "rows": rows, "headers": header, "delimiter": delimiter, "missingCoordinates": missing_coordinates, "invalidCoordinates": invalid_coordinates, "unwrappedLongitudes": unwrapped_longitudes, "coordinatePolicy": "Raw values preserved; geographic adapters must wrap unwrapped longitude before projection"}


def prepare(entry, deep: bool):
    raw = ROOT / "test-data" / entry["path"]
    sidecar = read_json(Path(str(raw) + ".source.json"))
    if sidecar.get("status") != "complete" or not raw.is_file():
        raise ValueError(f"Raw source is not complete: {entry['id']}")
    digest = sha256(raw)
    if digest != sidecar["sha256"]:
        raise ValueError(f"Raw checksum mismatch: {entry['id']}")
    destination = ROOT / "test-data/prepared/auxiliary" / entry["id"]
    destination.mkdir(parents=True, exist_ok=True)
    report_path = destination / "prepared.json"
    if report_path.exists():
        previous = read_json(report_path)
        if previous.get("status") == "complete" and previous.get("rawSha256") == digest and (not deep or previous.get("deep")) and all((ROOT / member["path"]).exists() for member in previous.get("members", [])):
            print(f"CACHED {entry['id']}", flush=True)
            return previous
    members = extract_verified(raw, destination) if entry["zipped"] else []
    validations = []
    for load in entry["importLayers"]:
        member = resolve_member(entry, load, destination, raw)
        validations.append(inspect_text(entry, member) if entry["format"] in ("txt", "csv") else inspect_vector(member, load, deep))
    from osgeo import gdal
    result = {"id": entry["id"], "status": "complete", "deep": deep, "rawPath": str(repository_relative(raw)), "rawSha256": digest, "upstreamCommit": sidecar["upstreamCommit"], "members": members, "validations": validations, "gdalVersion": gdal.VersionInfo(), "pythonVersion": sys.version, "completedUtc": datetime.now(timezone.utc).isoformat()}
    result["storagePathsHelperSha256"] = sha256(ROOT/"scripts/lib/storage_paths.py")
    write_json(report_path, result)
    print(f"PREPARED {entry['id']}: {len(validations)} logical inputs", flush=True)
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", default="*")
    parser.add_argument("--deep", action="store_true")
    args = parser.parse_args()
    catalog = read_json(ROOT / "config/auxiliary-sources.json")
    results = []
    for entry in catalog["entries"]:
        if entry["format"] == "geoparquet" or not fnmatch.fnmatchcase(entry["id"], args.only):
            continue
        try:
            results.append(prepare(entry, args.deep))
        except Exception as error:
            print(f"FAILED {entry['id']}: {error}", flush=True)
            results.append({"id": entry["id"], "status": "failed", "error": str(error)})
    if not results:
        raise ValueError("No matching auxiliary inputs")
    report = ROOT / "test-data/prepared/auxiliary/status.json"
    write_json(report, {"results": results, "checkedUtc": datetime.now(timezone.utc).isoformat()})
    return 1 if any(r["status"] != "complete" for r in results) else 0


if __name__ == "__main__":
    raise SystemExit(main())
