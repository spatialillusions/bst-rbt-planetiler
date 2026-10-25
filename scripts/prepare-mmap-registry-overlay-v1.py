"""Emit one opt-in SDK source overlay; never modify vendor/runtime/target bytes."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

ROOT=Path(__file__).resolve().parents[1]
SDK_SHA='356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e'


def patched(source):
    def once(old,new):
        nonlocal source
        if source.count(old)!=1:raise ValueError('Pinned mmap patch context differs: '+old[:90])
        source=source.replace(old,new)
    once('      // attempt to force-unmap the file, so we can delete it later',
         '      org.releasablebasemaptiles.rbt.runtime.MappedFileRegistryV1.beforeFree(segments);\n'
         '      // attempt to force-unmap the file, so we can delete it later')
    once('    boolean madviseFailed = false;\n',
         '    boolean madviseFailed = false;\n'
         '    var registry = org.releasablebasemaptiles.rbt.runtime.MappedFileRegistryV1.begin(expectedLength);\n')
    once('        MappedByteBuffer buffer = file.map(FileChannel.MapMode.READ_ONLY, segmentStart, segmentLength);\n',
         '        MappedByteBuffer buffer = file.map(FileChannel.MapMode.READ_ONLY, segmentStart, segmentLength);\n'
         '        registry.add(buffer, segmentStart, segmentLength);\n')
    once('    return segmentsArray;\n','    registry.commit();\n    return segmentsArray;\n')
    return source


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory',type=Path,required=True)
    args=parser.parse_args();output=args.output_directory.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use a fresh output directory beneath test-output')
    sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
    with sdk.open('rb') as stream:actual=hashlib.file_digest(stream,'sha256').hexdigest()
    if actual!=SDK_SHA:raise ValueError('Pinned SDK runtime differs')
    with zipfile.ZipFile(sdk) as archive:
        name='com/onthegomap/planetiler/util/ByteBufferUtil.java'
        original=archive.read(name)
    target=output/name;target.parent.mkdir(parents=True)
    generated=patched(original.decode('utf-8')).encode('utf-8')
    target.write_bytes(generated)
    (output/'provenance.json').write_text(json.dumps({'kind':'mmap-registry-source-overlay-v1',
        'sdkSha256':actual,'originalSourceSha256':hashlib.sha256(original).hexdigest(),
        'generatedSourceSha256':hashlib.sha256(generated).hexdigest(),
        'hooks':['before existing unsafe free','begin file batch','record actual map-call arguments','commit after map loop'],
        'defaultEnabled':False},indent=2)+'\n',encoding='utf-8',newline='')
    print(target)


if __name__=='__main__':main()
