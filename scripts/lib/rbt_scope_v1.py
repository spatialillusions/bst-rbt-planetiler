"""Explicit geographic contracts for the shared fresh RBT command/leaf tools."""
import math

GIB=1024**3
WORLD_BOUNDS=[-180.0,-85.0511287798066,180.0,85.0511287798066]
WORLD_ARGUMENT=','.join(map(str,WORLD_BOUNDS))
REGIONAL_LIMITS=dict(data_bytes=80*GIB,generated_bytes=72*GIB,node_bytes=64*GIB,maximum_output_bytes=8*GIB,memory_mib=32768)
PLANET_LIMITS=dict(data_bytes=400*GIB,generated_bytes=384*GIB,node_bytes=256*GIB,maximum_output_bytes=192*GIB,memory_mib=40960)


def scope(configuration):
    names={'bst.rbt.regional-recipe-config/v1':'regional','bst.rbt.planet-recipe-config/v1':'planet'}
    try:return names[configuration.get('schema')]
    except (KeyError,TypeError):raise ValueError('Explicit regional or planet recipe configuration required') from None


def planet_bounds(value):
    try:values=list(map(float,value.split(',')))
    except (TypeError,ValueError,AttributeError):raise ValueError('Exact global Web Mercator bounds required') from None
    if len(values)!=4 or not all(map(math.isfinite,values)) or values!=WORLD_BOUNDS:
        raise ValueError('Exact global Web Mercator bounds required; no regional crop in planet mode')
    return values
