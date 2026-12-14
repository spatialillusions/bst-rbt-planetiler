"""Pinned Windows Wagyu DLL and order-preserving polygon WKB transport.

No GEOS parsing, snapping, fixing, orientation or normalization precedes Wagyu.
The enclosing persistent worker supplies process memory and request time limits.
"""
import ctypes as c
import hashlib
import json
import math
from pathlib import Path
import struct
import time

ROOT = Path(__file__).resolve().parents[2]
MAX_BYTES = 64*1024**2


def commands_from_wkb(raw, maximum):
    offset = 0; commands = []
    def take(fmt):
        nonlocal offset
        size = struct.calcsize(fmt)
        if offset+size > len(raw): raise ValueError('Truncated polygon WKB')
        values = struct.unpack_from(fmt, raw, offset); offset += size
        return values[0] if len(values) == 1 else values
    def polygon(nested=False):
        byte_order = take('B')
        if byte_order not in (0, 1): raise ValueError('Invalid WKB byte order')
        endian = '<' if byte_order else '>'
        kind = take(endian+'I')
        if kind == 6 and not nested:
            count = take(endian+'I')
            if count > maximum: raise ValueError('Polygon count exceeds budget')
            for _ in range(count): polygon(True)
        elif kind == 3:
            count = take(endian+'I')
            if count > maximum: raise ValueError('Ring count exceeds budget')
            for _ in range(count):
                points = take(endian+'I')
                if points < 4 or len(commands)+points > maximum:
                    raise ValueError('Ring exceeds vertex budget or is not closed')
                start = len(commands)
                for index in range(points):
                    x, y = take(endian+'dd')
                    if any(not math.isfinite(v) or v != int(v) or abs(v) > 2**25 for v in (x, y)):
                        raise ValueError('Wagyu requires bounded integer grid coordinates')
                    commands.append((1 if index == 0 else 2, int(x), int(y)))
                if commands[start][1:] != commands[-1][1:]: raise ValueError('Unclosed polygon ring')
        else: raise ValueError('Wagyu accepts only 2D Polygon/MultiPolygon WKB')
    if len(raw) > MAX_BYTES: raise ValueError('WKB byte budget exceeded')
    polygon()
    if offset != len(raw): raise ValueError('Trailing polygon WKB bytes')
    return commands


def wkb_from_commands(commands):
    polygons = []; ring = []
    def finish():
        if not ring: return
        if len(ring) < 4 or ring[0] != ring[-1]: raise ValueError('Unclosed Wagyu result')
        area = sum(a[0]*b[1]-b[0]*a[1] for a, b in zip(ring, ring[1:]))
        if area > 0: polygons.append([ring.copy()])
        elif area < 0 and polygons: polygons[-1].append(ring.copy())
        else: raise ValueError('Wagyu returned a degenerate or orphan ring')
    for op, x, y in commands:
        if op == 1: finish(); ring.clear()
        elif op != 2 or not ring: raise ValueError('Invalid Wagyu command sequence')
        ring.append((x, y))
    finish()
    output = bytearray(struct.pack('<BII', 1, 6, len(polygons)))
    for polygon in polygons:
        output += struct.pack('<BII', 1, 3, len(polygon))
        for coordinates in polygon:
            output += struct.pack('<I', len(coordinates))
            for x, y in coordinates: output += struct.pack('<dd', x, y)
    if len(output) > MAX_BYTES: raise ValueError('Wagyu output byte budget exceeded')
    return bytes(output)


class WagyuOutputVerticesExceeded(Exception):
    pass


class Wagyu:
    def __init__(self):
        lock = ROOT/'config/wagyu-kernel.json'
        config = json.loads(lock.read_text(encoding='utf-8'))
        library = (ROOT/config['library']).resolve()
        if not library.is_relative_to((ROOT/'.tools').resolve()): raise ValueError('Wagyu library escapes tools')
        self.config_sha256 = hashlib.sha256(lock.read_bytes()).hexdigest()
        self.library_sha256 = hashlib.sha256(library.read_bytes()).hexdigest()
        self.maximum = config['maximumVertices']
        if not config.get('binarySha256') or self.library_sha256 != config['binarySha256']:
            raise ValueError('Wagyu library differs from qualified lock')
        self.lib = c.CDLL(str(library))
        self.clean = self.lib.rbt_wagyu_clean
        self.clean.argtypes = [c.POINTER(c.c_int64), c.c_size_t, c.c_size_t, c.POINTER(c.POINTER(c.c_int64)), c.POINTER(c.c_size_t), c.c_char_p, c.c_size_t]
        self.clean.restype = c.c_int
        self.free = self.lib.rbt_wagyu_free
        self.free.argtypes = [c.POINTER(c.c_int64)]; self.free.restype = None

    def clean_commands(self, commands, maximum):
        if not 1 <= maximum <= self.maximum or len(commands) > maximum: raise ValueError('Wagyu vertex budget exceeded')
        data = (c.c_int64*(len(commands)*3))(*(value for point in commands for value in point))
        output = c.POINTER(c.c_int64)(); count = c.c_size_t(); error = c.create_string_buffer(4096)
        try:
            status = self.clean(data, len(commands), maximum, c.byref(output), c.byref(count), error, len(error))
            if status:
                reason = error.value.decode('utf-8', errors='replace')
                if reason == 'Wagyu output exceeds vertex budget':
                    raise WagyuOutputVerticesExceeded(maximum + 1)
                raise ValueError('Wagyu cleanup failed: ' + reason)
            if count.value > maximum: raise WagyuOutputVerticesExceeded(count.value)
            return [(output[i*3], output[i*3+1], output[i*3+2]) for i in range(count.value)]
        finally:
            if output: self.free(output)

    def request(self, stream, count, maximum_vertices, exact):
        if count != 1: raise ValueError('Wagyu cleanup requires one complete polygon group')
        started = time.monotonic(); header = exact(stream, 4); length = struct.unpack('>I', header)[0]
        if not 0 < length <= MAX_BYTES: raise ValueError('Wagyu input byte budget exceeded')
        raw = exact(stream, length)
        commands = commands_from_wkb(raw, min(maximum_vertices, self.maximum))
        refusal = {}
        try:
            result = self.clean_commands(commands, min(maximum_vertices, self.maximum))
            output = wkb_from_commands(result)
            vertices = len(result)
        except WagyuOutputVerticesExceeded as error:
            vertices = error.args[0]
            output = b''
            refusal = {'sizeLimit': 'output-vertices', 'observedOutputSize': vertices}
        return output, {'operation': 'wagyu-clean', 'inputGeometries': 1, 'inputVertices': len(commands), 'outputVertices': vertices,
                        'inputBytes': length, 'outputBytes': len(output), 'inputSha256': hashlib.sha256(header+raw).hexdigest(),
                        'outputSha256': hashlib.sha256(output).hexdigest(), 'seconds': time.monotonic()-started, **refusal}
