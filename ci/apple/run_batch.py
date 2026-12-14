#!/usr/bin/env python3
"""One manual allocation, separate immutable sources/results, fail-fast (GPL-3.0)."""
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from native_stages import stage

ROOT = Path(__file__).resolve().parent
ORDER = ("airplay", "romaji")


def run(workspace, output):
    output.mkdir(parents=True, exist_ok=True)
    manifest = {"stages": {name: {"source": stage(name)["source"], "status": "not_run"}
                            for name in ORDER}, "packaged_ipa": False}
    file = output / "batch-status.json"
    def save():
        file.write_text(json.dumps(manifest, indent=2))
    save()
    for name in ORDER:
        entry = manifest["stages"][name]
        began = time.monotonic()
        entry["status"] = "running"
        save()
        source = workspace / ("native-" + name)
        destination = output / name
        try:
            subprocess.run([sys.executable, str(ROOT / "validation.py"), "no-active",
                            "extremofr4n/limusic-ios"], check=True)
            source.mkdir() # Fresh checkout only; never reuse another stage's build products.
            for command in (["git", "init", str(source)],
                            ["git", "-C", str(source), "remote", "add", "origin",
                             "https://github.com/extremofr4n/limusic-ios.git"],
                            ["git", "-C", str(source), "fetch", "--depth=1", "origin", entry["source"]],
                            ["git", "-C", str(source), "checkout", "--detach", "FETCH_HEAD"]):
                subprocess.run(command, check=True)
            env = dict(os.environ, LIMUSIC_NATIVE_OUTPUT=str(destination))
            subprocess.run(["bash", str(ROOT / "validate.sh"), str(source), name, "false"],
                           check=True, env=env)
            entry["status"] = "passed"
        except (subprocess.CalledProcessError, OSError):
            entry["status"] = "failed"
            raise
        finally:
            entry["elapsed_seconds"] = round(time.monotonic() - began, 2)
            save()


if __name__ == "__main__":
    run(Path(sys.argv[1]).resolve(), Path(os.environ["LIMUSIC_NATIVE_OUTPUT"]).resolve())
