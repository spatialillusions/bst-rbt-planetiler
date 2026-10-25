"""Execute original ABT per-layer exporter inside an already private oracle case.

The supervising import runner owns process limits and private database cleanup.
This adapter selects explicit existing layer definitions; it does not rewrite
SQL, exporter code, tool flags, attributes or generated geometry.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import pwd
import sqlite3
import sys
from urllib.parse import quote


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--abt', type=Path, required=True)
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--socket', type=Path, required=True)
    parser.add_argument('--layers', required=True)
    parser.add_argument('--kind',choices=['landcover','parks'],default='landcover')
    parser.add_argument('--bundle', action='store_true', help='Run the original selected-layer bundler and metadata writer')
    args = parser.parse_args()
    if sys.platform != 'linux' or os.getuid() == 0:
        raise ValueError('Use the ordinary Linux oracle user')
    work = args.work.resolve()
    if not work.is_relative_to((Path.home() / 'rbt-oracle/runs').resolve()) or not (work / 'database/postmaster.pid').is_file():
        raise ValueError('Exporter requires the supervising runner\'s live private case')
    if args.socket.resolve() != work / 'socket' or os.environ.get('PGHOST') != str(work / 'socket'):
        raise ValueError('Exporter socket differs from the private case')
    layers = args.layers.split(',')
    allowed={'park_polygon'} if args.kind=='parks' else {'landcover_polygon','landcover_label'}
    if not layers or len(set(layers)) != len(layers) or set(layers) - allowed:
        raise ValueError('Select explicit distinct export layers for the requested scope')
    sys.path.insert(0, str(args.abt / 'abtv2-tools'))
    from abt.export.tile_layer_model import TileLayer
    from abt.export.exporter import export_layer
    from abt.utils.pg_config import PGConfig
    from abt.utils.run_reporter import RunReporter
    from psycopg2.extensions import parse_dsn
    root = work / 'export'
    root.mkdir(mode=0o700)
    for name in ['flatgeobuf', 'mbtiles', 'tmp', 'logs']:
        (root / name).mkdir()
    # PGConfig's URI builder accepts an encoded Unix-socket host. Its conn_str
    # is not used here; all supervisory SQL uses explicit connection arguments.
    pg = PGConfig(host=quote(str(args.socket), safe=''), port=55432,
                  user=pwd.getpwuid(os.getuid()).pw_name, password='', database='oracle', log_path=root / 'logs')
    if parse_dsn(pg.uri).get('host') != str(args.socket):
        raise ValueError('Original exporter URI does not resolve to the private socket')
    reporter = RunReporter(run_id='bounded-'+args.kind+'-oracle', command='original-abt-selected-layer-export')
    receipt = root / 'execution.json'
    report = {'status': 'running', 'originalAbtPerLayerExporter': True, 'entireAbtOrchestratorExecuted': False,
              'adapterSha256': sha(Path(__file__)), 'selectedLayers': layers, 'layers': [], 'bundleExecuted': False, 'parityAccepted': False}
    try:
        tile_layers = []
        for name in layers:
            definition = args.abt / 'rbt-schema/export' / (name + '.json')
            layer = TileLayer.from_file(definition, max_detail_const=13, pg_config=pg,
                                        flatgeobuf_dir=root / 'flatgeobuf', mbtiles_dir=root / 'mbtiles',
                                        tmp_dir=root / 'tmp', log_dir=root / 'logs')
            tile_layers.append(layer)
            record = {'name': name, 'definitionSha256': sha(definition),
                      'ogrCommand': layer.ogr_cmd_for(layer.ogr_partial_filename),
                      'tippecanoeCommand': layer.tippecanoe_cmd_for(layer.mbtiles_partial_filename)}
            report['layers'].append(record)
            receipt.write_text(json.dumps(report, indent=2) + '\n')
            export_layer(layer, reporter)
            reporter.write_summary(root / 'summary.json')
            if reporter.overall_status != 'SUCCESS':
                raise RuntimeError('Original per-layer exporter failed; inspect its unmodified summary/logs')
            record['flatgeobufSha256'] = sha(layer.ogr_export_filename)
            archive = layer.mbtiles_export_filename
            with sqlite3.connect(archive.as_uri() + '?mode=ro', uri=True) as db:
                if db.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
                    raise RuntimeError('Original exported SQLite archive failed quick-check')
                record['tilesByZoom'] = list(db.execute('SELECT zoom_level,count(*) FROM tiles GROUP BY zoom_level ORDER BY zoom_level'))
                record['metadata'] = dict(db.execute('SELECT name,value FROM metadata'))
            record.update(archive=str(archive), bytes=archive.stat().st_size, sha256=sha(archive))
        if args.bundle:
            from abt.cli_funcs.bundler import _load_metadata
            from abt.export.bundler_model import Bundler
            from abt.export.bundler import export_bundled
            directory = root / 'bundled'
            directory.mkdir()
            bundle = Bundler(bundled_dir=directory, tile_layers=tile_layers,
                             metadata=_load_metadata(args.abt / 'rbt-schema'), package_name=args.kind+'.mbtiles')
            if len(bundle.tile_list) != len(tile_layers):
                raise RuntimeError('Original bundle omitted a selected exported layer')
            report['bundle'] = {'command': bundle.tile_join_cmd, 'metadataSourceSha256': sha(args.abt / 'rbt-schema/tile-metadata/metadata.py')}
            export_bundled(bundle)
            archive = bundle.bundled_mbtiles_path
            with sqlite3.connect(archive.as_uri() + '?mode=ro', uri=True) as db:
                if db.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
                    raise RuntimeError('Original bundled SQLite archive failed quick-check')
                report['bundle']['metadata'] = dict(db.execute('SELECT name,value FROM metadata'))
                report['bundle']['tilesByZoom'] = list(db.execute('SELECT zoom_level,count(*) FROM tiles GROUP BY zoom_level ORDER BY zoom_level'))
            if any(sha(Path(layer['archive'])) != layer['sha256'] for layer in report['layers']):
                raise RuntimeError('Original bundling changed a per-layer source archive')
            report['bundle'].update(archive=str(archive), bytes=archive.stat().st_size, sha256=sha(archive))
            report['bundleExecuted'] = True
        report['status'] = 'original-abt-selected-layer-export-executed'
    except BaseException as error:
        report.update(status='failed', error=str(error))
        raise
    finally:
        reporter.write_summary(root / 'summary.json')
        receipt.write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps({'status': report['status'], 'layers': layers, 'receipt': str(receipt)}))


if __name__ == '__main__':
    main()
