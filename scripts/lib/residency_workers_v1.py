"""Portable bounded CPU/affinity/quota-based residency worker selection."""
import math


def select(hardware):
    cpu=hardware.get('effectiveCpuCount')
    if type(cpu) not in (int,float) or not math.isfinite(cpu) or not 0<cpu<=4096:
        raise ValueError('Residency workers require a finite positive effective CPU count')
    count=max(1,math.ceil(cpu))
    return {'kind':'residency-worker-policy-v1','effectiveCpuCount':cpu,
            'queryWorkers':min(8,count),'validationWorkers':min(32,count*2)}
