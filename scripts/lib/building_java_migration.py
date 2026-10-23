"""Narrow, audited shared-Java helper transition; never changes tile bytes/settings."""
import copy
from pathlib import Path
from .building_shards import canonical
from .building_relocation import digest

REPLACEMENTS = {'scripts/Use-Toolchain.ps1', 'scripts/build-building-shards.py'}
ADDITIONS = {'scripts/lib/java_toolchain.py', 'scripts/Resolve-SharedJava.ps1'}


def revised_signature(original, root, originals, reviewed, sha):
    root = Path(root).resolve()
    if set(originals) != REPLACEMENTS or set(reviewed) != REPLACEMENTS | ADDITIONS:
        raise ValueError('Only the two shared-Java helper changes and two new dependency pins are permitted')
    result = copy.deepcopy(original)
    changed = set()
    for path, expected in original['pins'].items():
        actual = Path(path).resolve()
        if not actual.is_relative_to(root):
            raise ValueError('Unexpected pin outside the checkpoint repository')
        relative = actual.relative_to(root).as_posix()
        current = sha(actual)
        if current != expected:
            if relative not in REPLACEMENTS or sha(Path(originals[relative])) != expected or reviewed[relative] != current:
                raise ValueError('Unreviewed changed frozen pin: ' + relative)
            result['pins'][path] = current
            changed.add(relative)
    if changed != REPLACEMENTS:
        raise ValueError('Checkpoint does not have exactly the expected two original helper changes')
    for relative in ADDITIONS:
        path = root / relative
        if str(path) in result['pins'] or sha(path) != reviewed[relative]:
            raise ValueError('Additional shared-Java dependency differs or was already pinned')
        result['pins'][str(path)] = reviewed[relative]
    return result


def transition(connection, original, revised, receipt):
    if {k: v for k, v in original.items() if k != 'pins'} != {k: v for k, v in revised.items() if k != 'pins'}:
        raise ValueError('Shared-Java migration cannot change job settings or source mode')
    if not set(original['pins']) <= set(revised['pins']):
        raise ValueError('Shared-Java migration cannot remove frozen pins')
    changed = {p for p, value in original['pins'].items() if revised['pins'][p] != value}
    added = set(revised['pins']) - set(original['pins'])
    runner = next((Path(p) for p in changed if Path(p).name == 'build-building-shards.py'), None)
    if runner is None:
        raise ValueError('Shared-Java migration has unexpected pin changes')
    root = runner.resolve().parent.parent
    try:
        relative_changed = {Path(p).resolve().relative_to(root).as_posix() for p in changed}
        relative_added = {Path(p).resolve().relative_to(root).as_posix() for p in added}
    except ValueError as error:
        raise ValueError('Shared-Java migration has unexpected pin paths') from error
    if relative_changed != REPLACEMENTS or relative_added != ADDITIONS:
        raise ValueError('Shared-Java migration has unexpected pin changes')
    if receipt.get('backupVerified') is not True or receipt.get('runtimeIdentical') is not True:
        raise ValueError('Verified backup and identical complete Java runtime are required')
    if receipt.get('oldSignatureSha256') != digest(original) or receipt.get('newSignatureSha256') != digest(revised):
        raise ValueError('Migration receipt signature identities differ')
    receipt_sha = digest(receipt)
    with connection:
        current = connection.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()
        if current is None or current[0] != canonical(original):
            raise ValueError('Assembly signature changed before Java migration')
        if connection.execute("SELECT 1 FROM _rbt_state WHERE key='sharedJavaMigration'").fetchone():
            raise ValueError('Shared-Java migration already exists')
        connection.execute('INSERT INTO _rbt_state VALUES(?,?)', ('signatureBeforeSharedJava', canonical(original)))
        connection.execute('INSERT INTO _rbt_state VALUES(?,?)', ('sharedJavaMigration', canonical({'receipt': receipt, 'sha256': receipt_sha})))
        connection.execute("UPDATE _rbt_state SET value=? WHERE key='signature'", (canonical(revised),))
    return receipt_sha
