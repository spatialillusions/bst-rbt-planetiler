from pathlib import Path
import os
import hashlib
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import java_toolchain_portable as tool


class JavaToolchainTest(unittest.TestCase):
    def test_completed_building_producer_retains_exact_legacy_resolver(self):
        self.assertEqual('0b3a73395fb77a66f7a27551d8a0b4d72289a0b1ec0dbffdcb92b39526485056',
                         hashlib.sha256((ROOT/'scripts/lib/java_toolchain.py').read_bytes()).hexdigest())

    def install(self,home,version='Temurin-25.0.4.1+1'):
        path=home/'bin'/('java.exe' if os.name=='nt' else 'java')
        path.parent.mkdir(parents=True);path.write_bytes(b'local-runtime-fixture')
        (home/'release').write_text('IMPLEMENTOR_VERSION="'+version+'"\n')
        return path.resolve()

    def test_offline_portable_and_path_runtime_are_pinned_path_objects(self):
        with tempfile.TemporaryDirectory() as temporary,patch.dict(os.environ,{},clear=True):
            root=Path(temporary);home=root/'.tools/jdk/runtime';java=self.install(home)
            with patch.object(tool.shutil,'which',return_value=None):self.assertEqual(java,tool.java_executable(root))
            with patch.object(tool.shutil,'which',return_value=str(java)):
                result=tool.java_executable(root/'different-location')
            self.assertIsInstance(result,Path);self.assertEqual(java,result)

    def test_unqualified_environment_or_path_does_not_silently_change_runtime(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);home=root/'unqualified';java=self.install(home,'Other-25')
            with patch.dict(os.environ,{'JAVA_HOME':str(home)},clear=True),patch.object(tool.shutil,'which',return_value=str(java)):
                self.assertIsNone(tool.java_executable(root))


if __name__=='__main__':unittest.main()
