"""Independent, bounded PMTiles v3 oracle for DirectPmtilesIndependentTest's synthetic fixture."""

import gzip
import hashlib
from importlib.metadata import version
import json
from pathlib import Path
import sqlite3
import subprocess
import sys

from pmtiles.reader import MemorySource, Reader, all_tiles
from pmtiles.tile import Compression, TileType, deserialize_directory, zxy_to_tileid


def directory_entries(read, header, offset, length, depth=0):
    assert depth < 4
    block = read(offset, length)
    if len(block) != length:
        raise EOFError("referenced directory is truncated")
    for entry in deserialize_directory(block):
        if entry.run_length:
            yield depth + 1, entry
        else:
            assert entry.offset + entry.length <= header["leaf_directory_length"]
            yield from directory_entries(read, header,
                header["leaf_directory_offset"] + entry.offset, entry.length, depth + 1)


def check_archive(path, expected):
    # This qualification fixture contains <5,000 tiny tiles. Prevent accidental use on a regional archive.
    assert path.stat().st_size < 2 << 20
    read = MemorySource(path.read_bytes())
    archive = Reader(read)
    header = archive.header()
    assert header["root_offset"] >= 127
    assert header["root_offset"] + header["root_length"] <= 16384
    assert header["clustered"] and header["tile_type"] == TileType.MVT
    assert header["internal_compression"] == header["tile_compression"] == Compression.GZIP
    seen_offsets = {}
    frontier = 0
    addressed = 0
    previous_end = 0
    tile_entries = 0
    max_depth = 0
    for depth, entry in directory_entries(read, header, header["root_offset"], header["root_length"]):
        max_depth = max(max_depth, depth)
        assert entry.tile_id >= previous_end and entry.length > 0
        previous_end = entry.tile_id + entry.run_length
        if entry.offset in seen_offsets:
            assert entry.length == seen_offsets[entry.offset]
        else:
            assert entry.offset == frontier, "first-use payloads must be contiguous in clustered order"
            frontier += entry.length
            seen_offsets[entry.offset] = entry.length
        addressed += entry.run_length
        tile_entries += 1
    assert header["tile_data_length"] == frontier
    assert header["addressed_tiles_count"] == addressed == len(expected)
    assert header["tile_contents_count"] == len(seen_offsets)
    assert header["tile_entries_count"] == tile_entries < addressed
    seen = set()
    for zxy, stored in all_tiles(read):
        assert zxy not in seen and zxy in expected, f"unexpected tile {zxy}"
        seen.add(zxy)
        original = expected[zxy]
        if original.startswith(b"\x1f\x8b"):
            assert original == stored, f"compressed singleton changed at {zxy}"
        else:
            assert gzip.decompress(stored) == original, f"raw tile changed at {zxy}"
    assert seen == set(expected)
    # Exercise the public random-access path across multiple leaves as well as sequential traversal.
    for zxy in sorted(expected, key=lambda entry: zxy_to_tileid(*entry))[::237]:
        compressed = archive.get(*zxy)
        original = expected[zxy]
        assert gzip.decompress(compressed) == (
            gzip.decompress(original) if original.startswith(b"\x1f\x8b") else original)
    assert archive.get(0, 0, 0) is None and archive.get(13, 10, 10) is None
    assert archive.get(1, 1, 0) is not None and gzip.decompress(archive.get(1, 1, 0)) == b""
    return header, archive.metadata(), max_depth


def main(cli, source, direct, expected_depth):
    assert version("pmtiles") == "3.8.1"
    # The CLI must be the configured pinned release. This also supports its official non-Windows builds.
    version_text = subprocess.check_output([cli, "version"], stderr=subprocess.STDOUT, text=True)
    assert "1.31.2" in version_text
    if sys.platform == "win32":
        with Path(cli).open("rb") as binary:
            assert hashlib.file_digest(binary, "sha256").hexdigest() == (
                "5d6fe5b31e5626fe894c150456558100faa0ff6b6346af7a3158d503741d13db")
    reference = source.with_name("converted.pmtiles")
    subprocess.run([cli, "convert", source, reference, "--tmpdir=" + str(source.parent)], check=True)
    with sqlite3.connect(source.resolve().as_uri() + "?mode=ro", uri=True) as db:
        expected = {(z, x, (1 << z) - 1 - tms): blob for z, x, tms, blob in db.execute(
            "SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles WHERE length(tile_data)>0")}
    direct_header, direct_meta, actual_depth = check_archive(direct, expected)
    ref_header, ref_meta, _ = check_archive(reference, expected)
    assert actual_depth == expected_depth
    direct_source = MemorySource(direct.read_bytes())
    overview_end = zxy_to_tileid(4, 0, 0)
    for depth, entry in directory_entries(direct_source, direct_header,
                                          direct_header["root_offset"], direct_header["root_length"]):
        if entry.tile_id < overview_end:
            assert depth == 1, f"overview tile {entry.tile_id} requires a child directory"
            assert entry.tile_id + entry.run_length <= overview_end
        else:
            assert depth > 1, f"detail tile {entry.tile_id} should be in a leaf fixture"
    direct_reader = Reader(direct_source)
    assert direct_reader.get(3, 7, 0) == direct_reader.get(4, 0, 0) == expected[(4, 0, 0)]
    assert direct_meta == ref_meta
    assert direct_meta["name"] == "Coastal islands" and direct_meta["attribution"] == "Fixture"
    assert [layer["id"] for layer in direct_meta["vector_layers"]] == ["a", "b"]
    for key in ("min_zoom", "max_zoom", "center_zoom", "min_lon_e7", "min_lat_e7", "max_lon_e7",
                "max_lat_e7", "center_lon_e7", "center_lat_e7", "addressed_tiles_count"):
        assert direct_header[key] == ref_header[key], key
    assert direct_header["leaf_directory_length"] > 0
    assert direct_header["tile_data_offset"] < direct_header["metadata_offset"]
    subprocess.run([cli, "verify", direct], check=True)
    # Damage one stored member's gzip CRC while preserving its length, directory, metadata and header.
    damaged = bytearray(direct.read_bytes())
    _, first = next(directory_entries(MemorySource(damaged), direct_header,
                                      direct_header["root_offset"], direct_header["root_length"]))
    damaged[direct_header["tile_data_offset"] + first.offset + first.length - 8] ^= 1
    damaged_path = direct.with_name("damaged.pmtiles")
    with damaged_path.open("xb") as output:
        output.write(damaged)
    try:
        check_archive(damaged_path, expected)
    except (AssertionError, gzip.BadGzipFile):
        pass
    else:
        raise AssertionError("independent conservation accepted a damaged tile")
    # The writer places leaf directories last. Remove the final directory byte from a new owned copy.
    truncated = direct.with_name("truncated-directory.pmtiles")
    with truncated.open("xb") as output:
        output.write(direct.read_bytes()[:-1])
    try:
        check_archive(truncated, expected)
    except EOFError:
        pass
    else:
        raise AssertionError("independent traversal accepted a truncated child directory")
    print(json.dumps({"compared_addresses": len(expected), "entries": direct_header["tile_entries_count"],
                      "distinct_offsets": direct_header["tile_contents_count"], "consumer": version("pmtiles"),
                      "directory_depth": actual_depth, "damaged_payload_rejected": True,
                      "truncated_directory_rejected": True}))


if __name__ == "__main__":
    main(sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]), int(sys.argv[4]))
