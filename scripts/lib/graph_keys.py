"""Explicit managed JTS mode and packaged capability checks, before costly source reads."""
import zipfile

MODES = ('legacy', 'uniform')


def validate(mode):
    if mode not in MODES:
        raise ValueError('Unknown JTS graph-key mode: '+str(mode))
    return mode


def require_profile(profile):
    if not profile.is_file():
        raise ValueError('Stage a qualified graph-mode profile in WORK/frozen-profile.jar')
    with zipfile.ZipFile(profile) as jar:
        required = 'org/releasablebasemaptiles/rbt/JtsGraphKeys.class'
        main = 'org/releasablebasemaptiles/rbt/RbtMain.class'
        if required not in jar.namelist() or main not in jar.namelist() or b'jtsGraphKeys' not in jar.read(main):
            raise ValueError('Profile lacks explicit signed JTS graph-key mode; qualify a fresh profile')


def context_identity(legacy, mode):
    validate(mode)
    result = dict(legacy)
    if mode == 'uniform':
        result.update(version='dam-target-envelopes-v2', jtsGraphKeys=mode)
    return result
