import copy
import importlib.util
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
spec = importlib.util.spec_from_file_location('parallel_core_controller', ROOT/'scripts/build-country-core-parallel.py')
module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)


class ParallelCountryCoreTest(unittest.TestCase):
    def settings(self, **changes):
        values = dict(join_threads=8, finish_render_threads=8, water_union_threads=8,
                      geometry_native_workers=2, qa_threads=8, heap='24g', memory_mib=32768)
        values.update(changes)
        return module.execution_controls(SimpleNamespace(**values))

    def test_oversubscribed_memory_or_invalid_worker_counts_fail_before_generation(self):
        self.settings(geometry_native_workers=6, heap='18g')
        for changes in [dict(geometry_native_workers=8), dict(join_threads=0), dict(qa_threads=33),
                        dict(geometry_native_workers=9), dict(geometry_native_workers=1, heap='28g')]:
            with self.assertRaises(ValueError): self.settings(**changes)

    def test_ignored_geometry_water_or_memory_arguments_cannot_be_published(self):
        execution = self.settings()
        build = dict(joinThreads=8, finishRenderThreads=8, geometryNativeWorkers=2,
                     commandArguments=module.execution_arguments(execution), nativeGeometryPool={'completedCalls': 0})
        module.verify_execution(build, execution)
        for key in ['joinThreads', 'finishRenderThreads', 'geometryNativeWorkers']:
            changed = copy.deepcopy(build); changed[key] = 1
            with self.assertRaises(ValueError): module.verify_execution(changed, execution)
        for argument in build['commandArguments']:
            changed = copy.deepcopy(build); changed['commandArguments'].remove(argument)
            with self.assertRaises(ValueError): module.verify_execution(changed, execution)
        changed = copy.deepcopy(build); changed['nativeGeometryPool']['completedCalls'] = 1
        with self.assertRaises(ValueError): module.verify_execution(changed, execution)

    def test_full_qa_requires_all_tiles_and_actual_requested_workers(self):
        execution = self.settings()
        module.verify_parallel_qa({'tiles': 20, 'workers': {'threads': 8, 'completed': 20}}, execution)
        for workers in [{}, {'threads': 1, 'completed': 20}, {'threads': 8, 'completed': 19}]:
            with self.assertRaises(ValueError): module.verify_parallel_qa({'tiles': 20, 'workers': workers}, execution)

    def test_missing_and_legacy_profiles_are_rejected_without_target_fallback(self):
        with tempfile.TemporaryDirectory() as tmp:
            profile = Path(tmp)/'profile.jar'
            with self.assertRaises(ValueError): module.require_parallel_profile(profile)
            with zipfile.ZipFile(profile, 'w') as jar:
                jar.writestr('org/releasablebasemaptiles/rbt/RbtMain.class', b'legacy')
                jar.writestr('com/onthegomap/planetiler/VectorTile.class', b'legacy')
            with self.assertRaises(ValueError): module.require_parallel_profile(profile)
