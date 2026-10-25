"""Resolve the shared pinned JDK before a portable repository installation."""
import os
from pathlib import Path
import shutil


def java_executable(root):
    candidates = [os.environ.get("JDK25_HOME"), os.environ.get("JAVA_HOME")]
    if os.environ.get("LOCALAPPDATA"):
        candidates.append(str(Path(os.environ["LOCALAPPDATA"]) / "Programs/Eclipse Adoptium/jdk-25.0.4.1+1"))
    for home in filter(None, candidates):
        home = Path(home)
        release = home / "release"
        java = home / "bin" / ("java.exe" if os.name == "nt" else "java")
        if java.is_file() and release.is_file() and 'IMPLEMENTOR_VERSION="Temurin-25.0.4.1+1"' in release.read_text():
            return java
    if os.name == "nt":
        return next((Path(root) / ".tools/jdk").glob("**/bin/java.exe"), None)
    return shutil.which("java")
