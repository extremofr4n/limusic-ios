#!/usr/bin/env python3
"""Pinned, opt-in feature validation; never dispatches a provider build (GPL-3.0)."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent
COMMON = {"AudioFilesTest": 5, "ConnectivityTest": 1, "StreamQualityTest": 1}


def stage(name):
    return json.loads((ROOT / "stages.json").read_text())[name]


def check_suites(folder, expected):
    # Import lazily so validation's source selector can import stage without a cycle.
    from validation import kotlin_results
    result = kotlin_results(folder)
    if result["skipped"]:
        raise ValueError("Skipped native tests are not accepted")
    counts = dict.fromkeys(expected, 0)
    for file in Path(folder).glob("TEST-*.xml"):
        root = ET.parse(file).getroot()
        for case in root.iter("testcase"):
            if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
                raise ValueError("Native testcase was skipped or failed")
            name = case.get("classname", root.get("name", ""))
            for suite in expected:
                if re.search(r"(?:^|[.$/])" + re.escape(suite) + r"(?:$|\[)", name):
                    counts[suite] += 1
    if any(counts[name] < count for name, count in expected.items()):
        raise ValueError(f"Required native suites missing/short: {counts}; expected {expected}")
    return dict(result, required_suites=counts)


def prepare(source, name):
    plan = stage(name)
    for suite in plan.get("common_overlay", {}):
        # These existing JVM fixtures use only common Kotlin/coroutines APIs.
        # Copy only in the ephemeral checkout; Android tests/source stay unchanged.
        relative = Path("kotlin/com/simohypers/limusic/common") / (suite + ".kt")
        original = source / "core/common/src/androidHostTest" / relative
        target = source / "core/common/src/iosTest" / relative
        if target.exists():
            raise ValueError("Refusing to overwrite native test source")
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(original, target)
    if name == "offline":
        destination = source / "iosApp/NativeValidationTests"
        destination.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / "OfflineCompletionTests.swift", destination / "OfflineCompletionTests.swift")


def feature(source, name, output, simulator):
    plan = stage(name)
    if "task" not in plan:
        return
    command = ["./gradlew", "--no-daemon", "--no-configuration-cache", "--max-workers=2",
               "-Dorg.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC -Dfile.encoding=UTF-8",
               "-PiosTestDeviceId=" + simulator, plan["task"]]
    for suite in plan["suites"]:
        command += ["--tests", "*" + suite + "*"]
    with (output / "feature-kotlin.log").open("w") as log:
        with subprocess.Popen(command, cwd=source, stdout=subprocess.PIPE,
                              stderr=subprocess.STDOUT, text=True, errors="replace") as process:
            for line in process.stdout:
                print(line, end="", flush=True)
                log.write(line)
            code = process.wait()
    # Preserve available XML even when the native task fails.
    report = source / plan["report"]
    if report.is_dir():
        shutil.copytree(report, output / "feature-test-results", dirs_exist_ok=True)
    if code:
        raise ValueError(f"Feature native test task failed with exit {code}; see feature-kotlin.log")
    summary = check_suites(report, plan["suites"])
    (output / "feature-test-summary.json").write_text(json.dumps(summary, indent=2))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["prepare", "common", "feature", "minimum-swift"])
    parser.add_argument("stage")
    parser.add_argument("source", nargs="?", type=Path)
    parser.add_argument("output", nargs="?", type=Path)
    parser.add_argument("simulator", nargs="?")
    args = parser.parse_args()
    plan = stage(args.stage)
    if args.command == "minimum-swift":
        print(plan["swift_minimum"])
    elif args.command == "prepare":
        prepare(args.source, args.stage)
    elif args.command == "common":
        summary = check_suites(args.source / "core/common/build/test-results/iosSimulatorArm64Test",
                               dict(COMMON, **plan.get("common_overlay", {})))
        print(json.dumps(summary))
    else:
        feature(args.source, args.stage, args.output, args.simulator)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError) as error:
        sys.exit(str(error))
