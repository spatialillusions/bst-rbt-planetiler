"""Build a z0–4 replacement MBTiles layer for overview landcover qualification."""

import argparse
from contextlib import contextmanager
import gzip
import json
from pathlib import Path
import sqlite3
import struct
import zipfile

import mapbox_vector_tile as mvt
from mapbox_vector_tile.Mapbox import vector_tile_pb2
import numpy as np
from osgeo import gdal, ogr
from pmtiles.reader import Reader
from pmtiles.tile import Compression, TileType


LAYER = "landcover_small_polygon"
EXTENT = 4096
OPTIONS = {"y_coord_down": True}


@contextmanager
def open_rbt(path):
    with path.open("rb") as stream:
        start, size = 0, path.stat().st_size
        if path.suffix.lower() == ".mapbundle":
            with zipfile.ZipFile(path) as archive:
                member = archive.getinfo("data/RBT.pmtiles")
                if member.compress_type != zipfile.ZIP_STORED:
                    raise ValueError("The RBT member must use ZIP STORE")
                stream.seek(member.header_offset)
                magic, *header = struct.unpack("<4s5H3I2H", stream.read(30))
                if magic != b"PK\x03\x04":
                    raise ValueError("Invalid RBT ZIP local header")
                start = member.header_offset + 30 + sum(header[-2:])
                size = member.file_size

        def read(offset, length):
            if not (0 <= offset <= size and 0 <= length <= min(size - offset, 32 << 20)):
                raise ValueError("RBT read outside the bounded archive range")
            stream.seek(start + offset)
            data = stream.read(length)
            if len(data) != length:
                raise EOFError("Truncated RBT range")
            return data

        reader = Reader(read)
        header = reader.header()
        if header["tile_type"] != TileType.MVT or header["tile_compression"] not in {
            Compression.GZIP, Compression.NONE
        }:
            raise ValueError("Expected an uncompressed or gzip MVT PMTiles archive")
        yield reader


def overview_layer(data):
    if not data:
        return None
    if data.startswith(b"\x1f\x8b"):
        data = gzip.decompress(data)
    # Avoid reconstructing geometries from unrelated MVT layers.
    tile = vector_tile_pb2.tile()
    tile.ParseFromString(data)
    for layer in tile.layers:
        if layer.name == LAYER:
            isolated = vector_tile_pb2.tile()
            isolated.layers.add().CopyFrom(layer)
            return mvt.decode(isolated.SerializeToString(), default_options=OPTIONS)[LAYER]
    return None


def burn_tile(layer, step, categories):
    side = EXTENT // step
    image = gdal.GetDriverByName("MEM").Create("", side, side, 1, gdal.GDT_Byte)
    image.SetGeoTransform((0, step, 0, 0, 0, step))
    if layer is None:
        return image.ReadAsArray()
    if layer["extent"] != EXTENT:
        raise ValueError("Unexpected overview tile extent")
    vectors = ogr.GetDriverByName("MEM").CreateDataSource("")
    polygons = vectors.CreateLayer("painter_order")
    polygons.CreateField(ogr.FieldDefn("category", ogr.OFTInteger))
    for item in layer["features"]:
        properties = item["properties"]
        if set(properties) != {"subclass", "z_level"}:
            raise ValueError(f"Unexpected overview properties: {properties!r}")
        key = (properties["subclass"], properties["z_level"])
        if key not in categories:
            if len(categories) == 255:
                raise ValueError("Too many overview categories")
            categories[key] = len(categories) + 1
        geometry = ogr.CreateGeometryFromJson(json.dumps(item["geometry"], separators=(",", ":")))
        if geometry is None or geometry.GetGeometryName() not in {"POLYGON", "MULTIPOLYGON"}:
            raise ValueError("Expected overview polygon geometry")
        feature = ogr.Feature(polygons.GetLayerDefn())
        feature.SetGeometry(geometry)
        feature.SetField(0, categories[key])
        polygons.CreateFeature(feature)
    # The published overview draws opaque fills in feature order. Default burn
    # semantics test cell centers and let later features overwrite earlier ones.
    gdal.RasterizeLayer(image, [1], polygons, options=["ATTRIBUTE=category"])
    return image.ReadAsArray()


def tile_halo(world, side, x, y, halo):
    rows = np.arange(y * side - halo, (y + 1) * side + halo)
    cols = np.arange(x * side - halo, (x + 1) * side + halo)
    inside = (rows >= 0) & (rows < world.shape[0])
    cells = np.zeros((len(rows), len(cols)), dtype=np.uint8)
    cells[inside] = world[np.ix_(rows[inside], cols % world.shape[1])]
    return cells


def encode_tile(cells, step, halo, properties):
    if not cells.any():
        return gzip.compress(b"", mtime=0)
    height, width = cells.shape
    image = gdal.GetDriverByName("MEM").Create("", width, height, 1, gdal.GDT_Byte)
    image.SetGeoTransform((-halo * step, step, 0, -halo * step, 0, step))
    band = image.GetRasterBand(1)
    band.WriteArray(cells)
    mask = gdal.GetDriverByName("MEM").Create("", width, height, 1, gdal.GDT_Byte)
    mask.GetRasterBand(1).WriteArray(np.asarray(cells != 0, dtype=np.uint8))
    vectors = ogr.GetDriverByName("MEM").CreateDataSource("")
    polygons = vectors.CreateLayer("coverage", geom_type=ogr.wkbPolygon)
    polygons.CreateField(ogr.FieldDefn("category", ogr.OFTInteger))
    gdal.Polygonize(band, mask.GetRasterBand(1), polygons, 0)
    features = [
        {"geometry": json.loads(feature.GetGeometryRef().ExportToJson()),
         "properties": properties[feature.GetField(0)]}
        for feature in polygons
    ]
    return gzip.compress(mvt.encode({"name": LAYER, "features": features},
                                    default_options=OPTIONS), compresslevel=6, mtime=0)


def generate(reader, db, steps):
    header = reader.header()
    if header["min_zoom"] != 0 or header["max_zoom"] < len(steps) - 1:
        raise ValueError("The input archive must cover the requested overview zooms from z0")
    db.executescript("""
        CREATE TABLE metadata (name TEXT PRIMARY KEY, value TEXT NOT NULL);
        CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER,
            tile_data BLOB NOT NULL, PRIMARY KEY (zoom_level,tile_column,tile_row));
    """)
    db.executemany("INSERT INTO metadata VALUES (?,?)", {
        "name": LAYER, "type": "overlay", "version": "1", "format": "pbf",
        "minzoom": "0", "maxzoom": str(len(steps) - 1),
        "json": json.dumps({"vector_layers": [{"id": LAYER, "minzoom": 0,
            "maxzoom": len(steps) - 1, "fields": {"subclass": "String", "z_level": "Number"}}]}),
    }.items())
    for zoom, step in enumerate(steps):
        count = 1 << zoom
        side = EXTENT // step
        world = np.zeros((count * side, count * side), dtype=np.uint8)
        categories = {}
        for y in range(count):
            for x in range(count):
                layer = overview_layer(reader.get(zoom, x, y))
                world[y * side:(y + 1) * side, x * side:(x + 1) * side] = burn_tile(layer, step, categories)
        if not categories:
            raise ValueError(f"No {LAYER} features at z{zoom}")
        properties = {index: {"subclass": key[0], "z_level": key[1]} for key, index in categories.items()}
        halo = 64 // step
        total_bytes = 0
        for y in range(count):
            for x in range(count):
                data = encode_tile(tile_halo(world, side, x, y, halo), step, halo, properties)
                db.execute("INSERT INTO tiles VALUES (?,?,?,?)", (zoom, x, count - 1 - y, data))
                total_bytes += len(data)
        db.commit()
        print(json.dumps({"zoom": zoom, "stepMvtUnits": step, "tiles": count ** 2,
                          "replacementBytes": total_bytes}), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True, help="Local RBT PMTiles or STORE MapBundle")
    parser.add_argument("--output", type=Path, required=True, help="New layer-only MBTiles file")
    parser.add_argument("--steps", type=int, nargs="+", choices=(4, 8, 16, 32), required=True,
                        help="One grid step per zoom from z0. Eight units equal one 512px tile pixel.")
    args = parser.parse_args()
    if len(args.steps) > 5:
        parser.error("Overview qualification ends at z4")
    gdal.UseExceptions()
    ogr.UseExceptions()
    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise FileExistsError(output)
    partial = output.with_name(output.name + ".partial")
    partial.touch(exist_ok=False)
    try:
        with open_rbt(args.input.resolve(strict=True)) as reader:
            db = sqlite3.connect(partial)
            try:
                generate(reader, db, args.steps)
            finally:
                db.close()
        if output.exists():
            raise FileExistsError(output)
        partial.rename(output)
    finally:
        partial.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
