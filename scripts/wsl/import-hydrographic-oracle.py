"""Invoke pristine ABT auxiliary import models over private copies of shared case files."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys

def sha(path):
    with Path(path).open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def main():
    p=argparse.ArgumentParser();p.add_argument('--abt',type=Path,required=True);p.add_argument('--case',type=Path,required=True);p.add_argument('--work',type=Path,required=True);p.add_argument('--connection',required=True);args=p.parse_args()
    if sys.platform!='linux' or os.getuid()==0:raise ValueError('Use ordinary Linux oracle user')
    work=args.work.resolve()
    if not work.is_relative_to((Path.home()/'rbt-oracle/runs').resolve()) or not (work/'database/postmaster.pid').is_file():raise ValueError('Use the live private case database')
    sys.path.insert(0,str(args.abt/'abtv2-tools'))
    from abt.aux_data_model import AuxDataLayer
    root=work/'import-inputs';root.mkdir();logs=work/'import-logs';logs.mkdir();records=[]
    for config,source in [('usgs_domestic_names_places.json','DomesticNames_National.txt'),('nga_geonames_hydrographic.json','Hydrographic.txt'),('ne_vector.json','natural-earth.gpkg')]:
        definition=args.abt/'rbt-schema/import/aux_data'/config;model=AuxDataLayer.from_dict(json.loads(definition.read_text()))
        if config=='ne_vector.json':
            wanted={'ne_10m_geography_marine_polys','ne_10m_lakes'}
            model=model.model_copy(update={'aux_load':[layer for layer in model.aux_load if layer.layer_name in wanted]})
            if {layer.layer_name for layer in model.aux_load}!=wanted:raise ValueError('Original NE dependencies differ')
        folder=model.extraction_folder(root);destination=folder/model.aux_load[0].file_name
        original=args.case/source;shutil.copyfile(original,destination)
        if sha(original)!=sha(destination):raise ValueError('Private import copy changed bytes')
        # The original TEXT importer renames only the private copy from .txt to
        # .csv. Source bytes, options and original importer execution stay intact.
        importers=model.init_importer(output_directory=root,log_dir=logs,pg_string=args.connection)
        for importer in importers:
            if importer.importer.prep_error:raise ValueError(importer.importer.prep_error)
            row={'layer':importer.layer,'definitionSha256':sha(definition),'sourceSha256':sha(original),'command':importer.importer.cmd,'options':next(x.ogr_options for x in model.aux_load if x.layer_name==importer.layer),'originalImporterExecuted':False}
            records.append(row);(work/'imports.json').write_text(json.dumps(records,indent=2)+'\n',encoding='utf-8')
            importer.import_to_pg();row['originalImporterExecuted']=True
            (work/'imports.json').write_text(json.dumps(records,indent=2)+'\n',encoding='utf-8')

if __name__=='__main__':main()
