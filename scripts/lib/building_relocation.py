"""Explicit, byte-verified namespace transition for a paused owned assembly.

Historical evidence stays unchanged. Callers must retain a working old-path
alias until those historical artifacts have a separately verified migration.
"""
import copy
import hashlib
from pathlib import Path

from .building_shards import canonical

def digest(value):return hashlib.sha256(canonical(value).encode()).hexdigest()

def rebase_signature(signature,old_root,new_root,sha):
    old_root=Path(old_root).absolute();new_root=Path(new_root).resolve()
    if old_root==new_root:raise ValueError('Relocation needs different path namespaces')
    if not signature.get('pins'):raise ValueError('Original signature has no frozen pins')
    result=copy.deepcopy(signature);pins={};mapping=[];seen=set()
    for original,expected in signature['pins'].items():
        path=Path(original)
        if not path.is_absolute():raise ValueError('Frozen pin is not absolute')
        try:relative=path.relative_to(old_root)
        except ValueError:raise ValueError('Frozen pin is outside original repository: '+original)
        if '..' in relative.parts or not relative.parts:raise ValueError('Unsafe frozen pin path')
        actual=(new_root/relative).resolve()
        if not actual.is_relative_to(new_root) or actual in seen:raise ValueError('Escaped/duplicate relocated pin')
        if not actual.is_file() or sha(actual)!=expected:raise ValueError('Relocated pin bytes differ: '+str(actual))
        seen.add(actual);pins[str(actual)]=expected
        mapping.append({'original':original,'actual':str(actual),'sha256':expected})
    result['pins']=pins
    return result,mapping

def transition(connection,original,relocated,receipt):
    if {k:v for k,v in original.items() if k!='pins'}!={k:v for k,v in relocated.items() if k!='pins'}:raise ValueError('Relocation changed non-path job settings')
    if sorted(original['pins'].values())!=sorted(relocated['pins'].values()):raise ValueError('Relocation changed frozen content identities')
    receipt_digest=digest(receipt)
    with connection:
        current=connection.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()
        if current is None or current[0]!=canonical(original):raise ValueError('Assembly signature changed before relocation')
        if connection.execute("SELECT count(*) FROM _rbt_state WHERE key='relocation'").fetchone()[0]:raise ValueError('Existing relocation requires explicit chain handling')
        connection.execute('INSERT INTO _rbt_state VALUES(?,?)',('signatureBeforeRelocation',canonical(original)))
        connection.execute('INSERT INTO _rbt_state VALUES(?,?)',('relocation',canonical({'receipt':receipt,'sha256':receipt_digest})))
        connection.execute("UPDATE _rbt_state SET value=? WHERE key='signature'",(canonical(relocated),))
    return receipt_digest
