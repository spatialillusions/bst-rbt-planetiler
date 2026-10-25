"""Pinned Windows/Linux JDK resolver for fresh producers.

The legacy java_toolchain.py bytes are frozen by completed building archives.
"""
import os
from pathlib import Path
import shutil


def pinned_java(home):
    home=Path(home)
    java=home/'bin'/('java.exe' if os.name=='nt' else 'java')
    release=home/'release'
    try:
        if java.is_file() and release.is_file() and 'IMPLEMENTOR_VERSION="Temurin-25.0.4.1+1"' in release.read_text(encoding='utf-8'):
            return java.resolve()
    except (OSError,UnicodeError):pass
    return None


def java_executable(root):
    candidates = [os.environ.get("JDK25_HOME"), os.environ.get("JAVA_HOME")]
    if os.environ.get("LOCALAPPDATA"):
        candidates.append(str(Path(os.environ["LOCALAPPDATA"]) / "Programs/Eclipse Adoptium/jdk-25.0.4.1+1"))
    executable='java.exe' if os.name=='nt' else 'java'
    candidates += [str(path.parent.parent) for path in sorted((Path(root)/'.tools/jdk').glob('**/bin/'+executable))]
    on_path=shutil.which(executable)
    if on_path:candidates.append(str(Path(on_path).resolve().parent.parent))
    for home in filter(None, candidates):
        java=pinned_java(home)
        if java:return java
    return None
