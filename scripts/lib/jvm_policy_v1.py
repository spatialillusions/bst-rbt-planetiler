"""Finite opt-in G1 memory-return recipe; never arbitrary Java-option input."""
import re

POLICIES=('off','g1-return-v1')
EFFECTIVE={'UseG1GC':'true','MinHeapFreeRatio':'20','MaxHeapFreeRatio':'40',
    'G1PeriodicGCInterval':'30000','G1PeriodicGCInvokesConcurrent':'true',
    'G1PeriodicGCSystemLoadThreshold':'0.000000'}


def validate(name):
    if type(name) is not str or name not in POLICIES:raise ValueError('Unknown JVM policy')
    return name


def arguments(name):
    validate(name)
    if name=='off':return []
    return ['-XX:+UseG1GC','-XX:MinHeapFreeRatio=20','-XX:MaxHeapFreeRatio=40',
        '-XX:G1PeriodicGCInterval=30000','-XX:+G1PeriodicGCInvokesConcurrent',
        '-XX:G1PeriodicGCSystemLoadThreshold=0','-XX:+PrintFlagsFinal','-Xlog:gc=info']


def verify_startup(name,path):
    validate(name)
    if name=='off':return {'name':name,'arguments':[],'effectiveFlags':{}}
    # PrintFlagsFinal precedes main. Bound the read so a long planet log does
    # not become an unbounded allocation or whole-log scan after generation.
    with path.open('rb') as stream:text=stream.read(512*1024).decode('utf-8',errors='replace')
    found={}
    for line in text.splitlines():
        match=re.match(r'^\s*\S+\s+(\w+)\s+:?=\s+(\S+)',line)
        if match and match[1] in EFFECTIVE:
            if match[1] in found:raise ValueError('Duplicate effective JVM flag')
            found[match[1]]=match[2]
    if found!=EFFECTIVE:raise ValueError('Actual JVM memory-return flags differ: '+repr(found))
    return {'name':name,'arguments':arguments(name),'effectiveFlags':found,
            'scope':'Actual startup configuration; memory return and output conservation need measured controls'}
