#!/usr/bin/env python3
"""Show which dependency caches exist without publishing downloaded contents."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys


def inventory(source):
    home = Path.home()
    gradle = Path(os.environ.get("GRADLE_USER_HOME") or home / ".gradle")
    konan = Path(os.environ.get("KONAN_DATA_DIR") or home / ".konan")
    properties = (source / "gradle/wrapper/gradle-wrapper.properties").read_text()
    distribution = re.search(r'distributions/(gradle-[\w.-]+)-bin\.zip', properties)[1]
    catalog = (source / "gradle/libs.versions.toml").read_text()
    kotlin = re.search(r'^kotlin = "([^"]+)"', catalog, re.MULTILINE)[1]
    paths = {
        "gradle_wrapper": gradle / "wrapper/dists" / f"{distribution}-bin",
        "maven_artifacts": gradle / "caches/modules-2/files-2.1",
        "maven_metadata": gradle / "caches/modules-2",
        "native_compiler": konan / f"kotlin-native-prebuilt-macos-aarch64-{kotlin}",
        "native_dependencies": konan / "dependencies",
    }
    return {
        label: cache_status(path)
        for label, path in paths.items()
    }


def cache_status(path):
    populated = path.is_dir() and any(path.iterdir())
    size_kib = 0
    if populated:
        try:
            result = subprocess.run(["du", "-sk", str(path)], capture_output=True, text=True, timeout=8, check=True)
            size_kib = int(result.stdout.split()[0])
        except (ValueError, IndexError, OSError, subprocess.SubprocessError):
            size_kib = None
    return {"path": str(path), "populated": populated, "size_kib": size_kib}


if __name__ == "__main__":
    print(json.dumps(inventory(Path(sys.argv[1])), indent=2))
