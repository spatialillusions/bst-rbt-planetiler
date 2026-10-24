"""Execute pinned 006 hydrographic SQL over validated NGA/USGS/NE inputs with DuckDB.

The SELECT is used unchanged. Outputs are global point GeoParquet for Planetiler's
bounded reader; DuckDB has a 4 GB memory limit and spills into a unique temp directory.
Run --self-test to verify source priority, exclusions, classes and explicit name overrides.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import tempfile
import duckdb

ROOT = Path(__file__).resolve().parents[1]
RULE = ROOT / "vendor/rbt-schema/carto_sql/006_geonames_hydrographic.sql"


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


def source_longitude_sql(column, family):
    if not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*',column) or family not in {'usgs_domestic_names','nga_geonames_hydrographic'}:
        raise ValueError('Unknown hydrographic coordinate column/source')
    value=f'{column}::DOUBLE'
    if family=='usgs_domestic_names':
        # Original Tippecanoe projection.cpp clamps finite longitude to +/-360
        # before world32 wrapping. USGS geometry is not deduplicated or joined
        # spatially in SQL 006, so doing this before the SELECT preserves its
        # output semantics. Keep NULL/nonfinite values invalid for the audit.
        bounded=f'least(360.0,greatest(-360.0,{value}))'
        return f"CASE WHEN {value} IS NULL OR NOT isfinite({value}) THEN {value} WHEN {value} BETWEEN -180 AND 180 THEN {value} ELSE (({bounded} + 180) % 360 + 360) % 360 - 180 END"
    # NGA's coordinate groups and ordering are a separate existing policy.
    return f"CASE WHEN {value} BETWEEN -180 AND 180 THEN {value} ELSE (({value} + 180) % 360 + 360) % 360 - 180 END"


def adapter_folder(region=None, override=None):
    folder=Path(override).resolve() if override else (ROOT/'test-data/prepared'/('regions/'+region if region else 'adapters')/'hydrographic-label').resolve()
    if not any(folder.is_relative_to((ROOT/name).resolve()) for name in ['test-data/prepared','test-output']):
        raise ValueError('Hydrographic output must remain under prepared data or test-output')
    return folder


def query():
    sql = RULE.read_text(encoding="utf-8")
    start = sql.index("WITH geonames_hydro AS (")
    end = sql.index("FROM combined c;", start) + len("FROM combined c")
    return sql[start:end]


def connection():
    con = duckdb.connect()
    con.execute("INSTALL spatial; LOAD spatial; SET threads=4; SET memory_limit='4GB'; SET geometry_always_xy=true; CREATE SCHEMA aux_data")
    return con


def self_test():
    con = connection()
    con.execute("""
      CREATE TABLE aux_data.nga_geonames_hydrographic(full_nm_nd VARCHAR,desig_cd VARCHAR,name_rank VARCHAR,display VARCHAR,nt VARCHAR,geometry GEOMETRY);
      INSERT INTO aux_data.nga_geonames_hydrographic VALUES
        ('Conventional','BAY',NULL,NULL,'C',ST_Point(1,1)),
        ('Native','LK',NULL,NULL,'N',ST_Point(1,1)),
        ('Variant','STM',NULL,NULL,'V',ST_Point(2,2)),
        (NULL,'STM',NULL,NULL,'C',ST_Point(3,3)),
        ('Non-null priority','LK',NULL,NULL,'N',ST_Point(3,3)),
        ('Major lake','LKI',NULL,NULL,'N',ST_Point(4,4)),
        ('Unknown class','OTHER',NULL,NULL,'D',ST_Point(5,5));
      CREATE TABLE aux_data.usgs_domestic_names(feature_name VARCHAR,feature_class VARCHAR,bgn_type VARCHAR,geometry GEOMETRY);
      INSERT INTO aux_data.usgs_domestic_names VALUES
        ('Domestic stream','Stream','Official',ST_Point(-100,40)),
        ('Unofficial','Lake','Variant',ST_Point(-101,40)),
        ('','Lake','Official',ST_Point(-102,40)),
        ('Not hydro','Summit','Official',ST_Point(-103,40)),
        ('MAJOR LAKE','Lake','Official',ST_Point(-104,40));
      CREATE TABLE aux_data.ne_10m_geography_marine_polys(name VARCHAR,featurecla VARCHAR,scalerank INTEGER,min_label DOUBLE,geometry GEOMETRY);
      INSERT INTO aux_data.ne_10m_geography_marine_polys VALUES ('Gulf of Mexico','Gulf',2,2.5,ST_GeomFromText('POLYGON((-95 20,-90 20,-90 25,-95 25,-95 20))'));
      CREATE TABLE aux_data.ne_10m_lakes(name VARCHAR,featurecla VARCHAR,scalerank INTEGER,min_label DOUBLE,geometry GEOMETRY);
      INSERT INTO aux_data.ne_10m_lakes VALUES
        ('Major lake','Lake',2,3,ST_GeomFromText('POLYGON((0 0,1 0,1 1,0 1,0 0))')),
        ('Lake Ontario','Lake',1,2,ST_GeomFromText('POLYGON((2 0,3 0,3 1,2 1,2 0))')),
        ('Unranked','Lake',NULL,2,ST_GeomFromText('POLYGON((4 0,5 0,5 1,4 1,4 0))'));
    """)
    cursor = con.execute(query())
    columns = [item[0] for item in cursor.description]
    rows = {row[0]: dict(zip(columns, row)) for row in cursor.fetchall()}
    assert set(rows) == {"Conventional", "Non-null priority", "Major lake", "Unknown class", "Domestic stream", "Gulf of America", "Lake America"}, rows.keys()
    assert rows["Conventional"]["class"] == "bay(s)"
    assert rows["Unknown class"]["class"] is None
    assert rows["Domestic stream"]["desig_cd"] == "STM"
    assert rows["Major lake"]["scalerank"] == 2 and rows["Major lake"]["min_label"] == 3
    assert rows["Lake America"]["desig_cd"] == "LK"
    print("PASS hydrographic SQL fixtures: coordinate deduplication, null/name priority, source eligibility, global NE name precedence, classes and explicit renames", flush=True)
    con.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--region", help="Use an explicitly bounded NGA REST recovery input")
    parser.add_argument("--output-directory",type=Path,help="Optional versioned prepared/generated destination; existing mismatched outputs still reject reuse")
    args = parser.parse_args()
    if args.self_test:
        self_test()
        return
    provenance = read(ROOT / "vendor/rbt-schema-provenance.json")
    # The repository checker independently verifies every vendored file. Check this rule here too.
    expected = next(item["sha256"] for item in provenance["files"] if item["path"] == "carto_sql/006_geonames_hydrographic.sql")
    if sha(RULE) != expected:
        raise ValueError("Pinned hydrographic rule checksum changed")
    folder=adapter_folder(args.region,args.output_directory)
    started = datetime.now(timezone.utc).isoformat()
    sources = []
    inputs = {}
    for source_id in ("nga_geonames_hydrographic", "usgs_domestic_names"):
        if source_id == "nga_geonames_hydrographic":
            scope = args.region or "global"
            manifest = ROOT / "test-data/auxiliary/nga-rest" / scope / "hydrographic/records.source.json"
            if not manifest.exists():
                raise ValueError(f"Complete NGA REST acquisition first for {scope}; the downloaded feature-class ZIP has incomplete coverage")
            prepared = read(manifest)
            data = Path(prepared["path"])
            if prepared.get("status") != "complete" or sha(data) != prepared["sha256"]:
                raise ValueError("NGA recovery source is not finalized")
            inputs[source_id] = data
            sources.append({"id": source_id, "scope": scope, "path": str(data), "sha256": sha(data), "manifestSha256": sha(manifest), "rows": prepared["rows"], "requestBounds": prepared["requestBounds"]})
            continue
        manifest = ROOT / "test-data/prepared/auxiliary" / source_id / "prepared.json"
        prepared = read(manifest)
        if prepared.get("status") != "complete" or not prepared.get("deep"):
            raise ValueError(f"Deeply prepare {source_id} first")
        data = ROOT / prepared["validations"][0]["path"]
        inputs[source_id] = data
        sources.append({"id": source_id, "path": str(data), "sha256": sha(data), "manifestSha256": sha(manifest), "rows": prepared["validations"][0]["rows"]})
    ne_manifest = ROOT / "test-data/prepared/adapters/natural_earth_10m/selected.source.json"
    ne_state = read(ne_manifest)
    ne = ROOT / ne_state["path"]
    if ne_state.get("status") != "complete" or sha(ne) != ne_state["sha256"]:
        raise ValueError("Prepare the selected Natural Earth adapter first")
    sources.append({"id": "natural_earth_10m", "path": str(ne), "sha256": sha(ne), "manifestSha256": sha(ne_manifest)})
    signature = {"ruleSha256": sha(RULE), "adapterSha256": sha(Path(__file__)), "sources": sources, "duckdbVersion": duckdb.__version__}
    folder.mkdir(parents=True, exist_ok=True)
    output = folder / "labels.parquet"
    manifest = folder / "labels.source.json"
    if output.exists() and manifest.exists():
        old = read(manifest)
        if old.get("status") == "complete" and old.get("signature") == signature and sha(output) == old.get("sha256"):
            print(f"CACHED {output}", flush=True)
            return
        raise ValueError("Existing hydrographic adapter has different inputs; archive it before rebuilding")
    con = connection()
    temporary_root = ROOT / "test-output/tmp"
    temporary_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="hydrographic-", dir=temporary_root) as temporary:
        con.execute(f"SET temp_directory={literal(temporary)}")
        for source_id, (delimiter, lon, lat) in {
            "nga_geonames_hydrographic": ("\t", "long_dd", "lat_dd"),
            "usgs_domestic_names": ("|", "prim_long_dec", "prim_lat_dec"),
        }.items():
            # OGR reads blank source fields as NULL. Preserve all other text without trimming.
            # USGS includes valid unwrapped Aleutian longitudes; wrap only out-of-range values.
            longitude = source_longitude_sql(lon,source_id)
            con.execute(f"CREATE VIEW aux_data.{source_id} AS SELECT *,ST_Point({longitude},{lat}::DOUBLE) AS geometry FROM read_csv({literal(inputs[source_id])},delim={literal(delimiter)},header=true,all_varchar=true,nullstr='',strict_mode=true)")
        for layer in ("ne_10m_geography_marine_polys", "ne_10m_lakes"):
            con.execute(f"CREATE VIEW aux_data.{layer} AS SELECT * EXCLUDE(geom),geom AS geometry FROM ST_Read({literal(ne)},layer={literal(layer)})")
        partial = folder / "labels.part.parquet"
        if partial.exists():
            partial.rename(folder / f"abandoned-{partial.stat().st_mtime_ns}.parquet")
        print("Executing pinned hydrographic SQL", flush=True)
        con.execute(f"COPY ({query()}) TO {literal(partial)} (FORMAT PARQUET,COMPRESSION ZSTD)")
        count, invalid = con.execute(f"SELECT count(*),count(*) FILTER(WHERE geometry IS NULL OR NOT ST_IsValid(geometry) OR ST_X(geometry) NOT BETWEEN -180 AND 180 OR ST_Y(geometry) NOT BETWEEN -90 AND 90) FROM read_parquet({literal(partial)})").fetchone()
        geo = con.execute(f"SELECT value FROM parquet_kv_metadata({literal(partial)}) WHERE key='geo'::BLOB").fetchone()
        if not count or invalid or not geo:
            raise ValueError(f"Invalid hydrographic output: rows={count}, invalid={invalid}, geo={bool(geo)}")
        con.close()
    partial.replace(output)
    state = {"status": "complete", "path": str(output), "signature": signature, "rows": count, "bytes": output.stat().st_size, "sha256": sha(output), "geometryAxisOrder": "xy", "startedUtc": started, "completedUtc": datetime.now(timezone.utc).isoformat(), "knownLimitations": ["Equal-priority NGA rows at identical coordinates have unspecified order in upstream SQL.", "Actual historical source snapshots differ from the supplied reference."]}
    manifest.write_text(json.dumps(state, indent=2) + "\n", encoding="utf-8")
    print(f"READY {output}: {count:,} label points", flush=True)


if __name__ == "__main__":
    main()
