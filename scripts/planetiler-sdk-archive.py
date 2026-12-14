"""Restore the qualified upstream SDK ZIP envelope around freshly built payloads.

The recipe stores each original local ZIP header, literal build/service metadata,
and the original ZIP central directory. All code, assets, and native payloads
come from the source build, in their original compressed form. The caller pins
both the recipe and the complete restored archive by SHA-256.
"""

import argparse
from contextlib import contextmanager
import gzip
from pathlib import Path
import struct
import zipfile


MAGIC = b'RBT-PLANETILER-ZIP-v1\n'
UINT = struct.Struct('<I')
HEADER = struct.Struct('<4s5H3I2H')
MAX_MEMBERS = 50_000
MAX_METADATA = 128 * 1024
MAX_TAIL = 8 * 1024 * 1024


@contextmanager
def new_file(path):
    stream = path.open('xb')
    try:
        with stream:
            yield stream
    except BaseException:
        path.unlink()
        raise


def read_exact(stream, length):
    value = stream.read(length)
    if len(value) != length:
        raise ValueError('Truncated ZIP or ZIP recipe')
    return value


def local_header(stream):
    header = read_exact(stream, HEADER.size)
    magic, _, flags, method, _, _, crc, packed, size, name_length, extra_length = HEADER.unpack(header)
    if magic != b'PK\x03\x04' or flags not in (0, 0x800) or method not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
        raise ValueError('Unsupported SDK ZIP local header')
    name = read_exact(stream, name_length)
    extra = read_exact(stream, extra_length)
    return header + name + extra, (name.decode('utf-8'), method, crc, packed, size)


def allows_literal(name):
    return (name == 'buildinfo.properties' or name.startswith('META-INF/services/') or
            name.startswith('META-INF/maven/') and name.rsplit('/', maxsplit=1)[-1] in ('pom.xml', 'pom.properties'))


def members(archive):
    entries = archive.infolist()
    index = {entry.filename: entry for entry in entries}
    if len(index) != len(entries) or not 1 <= len(entries) <= MAX_MEMBERS:
        raise ValueError('Unexpected SDK ZIP member inventory')
    return index


def local_payload(archive, member):
    archive.fp.seek(member.header_offset)
    header, identity = local_header(archive.fp)
    name, method, crc, packed, size = identity
    if (name, method, crc, packed, size) != (member.filename, member.compress_type, member.CRC,
                                             member.compress_size, member.file_size):
        raise ValueError(f'SDK ZIP entry header differs from the central directory: {name}')
    return header, identity, read_exact(archive.fp, packed)


def create_recipe(original, rebuilt, recipe):
    """Regenerate the recipe only after validating every non-metadata member."""
    with zipfile.ZipFile(original) as before, zipfile.ZipFile(rebuilt) as after:
        originals, built = members(before), members(after)
        if originals.keys() != built.keys():
            raise ValueError('Rebuilt SDK member inventory differs')
        with new_file(recipe) as raw, gzip.GzipFile(fileobj=raw, mode='wb', filename='', mtime=0) as writer:
            writer.write(MAGIC)
            writer.write(UINT.pack(len(originals)))
            literal_bytes = 0
            end = 0
            for name, old in originals.items():
                if end != old.header_offset:
                    raise ValueError('Unexpected gap between original ZIP entries')
                header, _, payload = local_payload(before, old)
                end = before.fp.tell()
                _, _, fresh_payload = local_payload(after, built[name])
                writer.write(header)
                if payload == fresh_payload:
                    writer.write(b'\x00')
                else:
                    literal_bytes += len(payload)
                    if not allows_literal(name) or literal_bytes > MAX_METADATA:
                        raise ValueError(f'Raw ZIP payload changed outside the build metadata: {name}')
                    writer.write(b'\x01')
                    writer.write(payload)
            if end != before.start_dir:
                raise ValueError('Unexpected gap before ZIP central directory')
            tail = before.fp.read(MAX_TAIL + 1)
            if len(tail) > MAX_TAIL:
                raise ValueError('SDK ZIP central directory exceeds the recipe limit')
            writer.write(UINT.pack(len(tail)))
            writer.write(tail)


def restore_archive(rebuilt, recipe, output):
    with zipfile.ZipFile(rebuilt) as archive, gzip.open(recipe, 'rb') as layout, new_file(output) as writer:
        if read_exact(layout, len(MAGIC)) != MAGIC:
            raise ValueError('Unrecognized SDK ZIP recipe')
        index = members(archive)
        count, = UINT.unpack(read_exact(layout, UINT.size))
        if count != len(index):
            raise ValueError('Rebuilt SDK member count differs')
        literal_bytes = 0
        for _ in range(count):
            header, identity = local_header(layout)
            name, method, _, packed, _ = identity
            old = index.pop(name, None)
            if old is None:
                raise ValueError(f'Missing or duplicate rebuilt SDK member: {name}')
            marker = read_exact(layout, 1)
            if marker == b'\x00':
                if (old.compress_type, old.CRC, old.compress_size, old.file_size) != identity[1:]:
                    raise ValueError(f'Rebuilt SDK compressed member differs: {name}')
                _, _, payload = local_payload(archive, old)
            elif marker == b'\x01':
                literal_bytes += packed
                if not allows_literal(name) or method != zipfile.ZIP_DEFLATED or literal_bytes > MAX_METADATA:
                    raise ValueError(f'Recipe literal is outside the build metadata allowance: {name}')
                payload = read_exact(layout, packed)
            else:
                raise ValueError(f'Invalid SDK ZIP recipe member marker: {name}')
            writer.write(header)
            writer.write(payload)
        tail, = UINT.unpack(read_exact(layout, UINT.size))
        if tail > MAX_TAIL:
            raise ValueError('Oversized SDK ZIP central directory')
        writer.write(read_exact(layout, tail))
        if layout.read(1):
            raise ValueError('Unexpected trailing SDK ZIP recipe data')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    create = commands.add_parser('create-recipe')
    create.add_argument('original', type=Path)
    create.add_argument('rebuilt', type=Path)
    create.add_argument('recipe', type=Path)
    restore = commands.add_parser('restore')
    restore.add_argument('rebuilt', type=Path)
    restore.add_argument('recipe', type=Path)
    restore.add_argument('output', type=Path)
    args = parser.parse_args()
    if args.command == 'create-recipe':
        create_recipe(args.original, args.rebuilt, args.recipe)
    else:
        restore_archive(args.rebuilt, args.recipe, args.output)


if __name__ == '__main__':
    main()
