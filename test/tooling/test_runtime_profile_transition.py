import copy
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile


ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib import runtime_profile_transition as flow


def pin(path):
    return dict(path=str(path), size=path.stat().st_size,
                sha256=hashlib.sha256(path.read_bytes()).hexdigest())


class RuntimeProfileTransitionTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()

    def document(self, name, value):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value))
        return pin(path)

    def jar(self, name, *, timer=b'old', resource=b'unchanged'):
        path = self.root / name
        with zipfile.ZipFile(path, 'w') as archive:
            archive.writestr('org/releasablebasemaptiles/rbt/RbtMain.class', b'main')
            archive.writestr(flow.CLASS_ROOT + 'NativeLandcoverUnion.class', timer)
            archive.writestr('layer-contract.json', resource)
        return dict(pin(path), main_class_sha256=hashlib.sha256(b'main').hexdigest())

    def fixture(self):
        old = self.jar('old.jar')
        new = self.jar('new.jar', timer=b'buffered')
        dependency = self.root / 'original.py'
        dependency.write_text('old source')
        original_dependency = pin(dependency)
        alias = self.root / 'preserved.py'
        alias.write_bytes(dependency.read_bytes())
        state = dict(profiles={family: old for family in flow.FAMILIES}, dependencies=[original_dependency])
        source = self.document('source-bindings.json', state)
        results = {}
        for family in ('core', 'cemeteries'):
            results[family] = self.document(family + '/result.json', dict(family=family, profile=old,
                status='family-source-and-routine-archive-checks-pass'))
        identity = dict(pid=17, birth='fixture')
        terminal = self.document('failed-terminal.json', dict(status='failed', exit_code=1,
            identity=identity, job=dict(active_processes=0)))
        ledger = self.document('ledger.json', dict(schema='bst.owned-process-ledger/v1',status='complete',
            job_births_reconciled=True,observation_handles_closed=True,all_held_kernel_terminals=True,
            actual_integer_exits_from_kernel=True, processes=[dict(identity=identity, exit_code=1, exit_filetime=1)]))
        transition = dict(schema='bst.rbt.runtime-profile-transition/v1',
            status='qualified-timer-only-runtime-transition', source_state=source,
            completed_families=['core', 'cemeteries'], completed_results=results,
            failed_terminal=terminal, closed_scopes=[dict(terminal=terminal, ledger=ledger)],
            profiles={family: dict(previous=old, current=new) for family in ('landcover', 'buildings')},
            dependency_aliases=[dict(previous=original_dependency, current=pin(alias))],
            implementation=[pin(Path(flow.__file__).resolve()), pin(ROOT / 'scripts/regional-rbt-v2.py')])
        dependency.write_text('new maintained implementation')
        self.document('runtime-profile-transition.json', transition)
        return state, transition

    def test_no_transition_preserves_original_state(self):
        state = dict(profiles={})
        self.assertIs(state, flow.effective_state(self.root, state))

    def test_closed_prefix_and_original_source_state_remain_unchanged(self):
        state, transition = self.fixture()
        original = copy.deepcopy(state)
        result = flow.effective_state(self.root, state)
        self.assertEqual(original, state)
        self.assertEqual(original, flow.read(self.root / 'source-bindings.json'))
        self.assertEqual(state['profiles']['core'], result['profiles']['core'])
        self.assertEqual(transition['profiles']['landcover']['current'], result['profiles']['landcover'])
        self.assertEqual(str(self.root / 'preserved.py'), result['dependencies'][0]['path'])
        self.assertIn('runtime_profile_transition', result)

    def test_non_timer_jar_resource_change_rejected(self):
        state, transition = self.fixture()
        changed = self.jar('changed.jar', timer=b'buffered', resource=b'changed semantics')
        for revision in transition['profiles'].values():
            revision['current'] = changed
        self.document('runtime-profile-transition.json', transition)
        with self.assertRaisesRegex(ValueError, 'non-timer'):
            flow.effective_state(self.root, state)

    def test_completed_family_cannot_switch_profile(self):
        state, transition = self.fixture()
        transition['profiles']['core'] = transition['profiles']['landcover']
        self.document('runtime-profile-transition.json', transition)
        with self.assertRaisesRegex(ValueError, 'remaining geometry families'):
            flow.effective_state(self.root, state)

    def test_alias_must_preserve_original_bytes(self):
        state, transition = self.fixture()
        alias = self.root / 'preserved.py'
        alias.write_text('different source')
        transition['dependency_aliases'][0]['current'] = pin(alias)
        self.document('runtime-profile-transition.json', transition)
        with self.assertRaisesRegex(ValueError, 'exact original Python'):
            flow.effective_state(self.root, state)

    def test_live_failed_worker_prevents_transition(self):
        state, transition = self.fixture()
        failed = flow.read(transition['failed_terminal']['path'])
        failed['job']['active_processes'] = 1
        transition['failed_terminal'] = self.document('failed-terminal.json', failed)
        self.document('runtime-profile-transition.json', transition)
        with self.assertRaisesRegex(ValueError, 'Closed failed producer'):
            flow.effective_state(self.root, state)

    def test_accepted_result_drift_is_rejected(self):
        state, transition = self.fixture()
        (self.root / 'core/result.json').write_text('{}')
        with self.assertRaisesRegex(ValueError, 'file size differs|file changed'):
            flow.effective_state(self.root, state)


if __name__ == '__main__':
    unittest.main()
