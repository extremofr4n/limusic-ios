#!/usr/bin/env python3
"""Fail-closed, provider-independent native validation evidence checks (GPL-3.0)."""
import argparse
import json
from pathlib import Path
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

BASELINE = "e8e0c5b69aae05dac7108ff80928c286ee2122b6"
WIDGETS = "9f995bfb949f57ae62687b894c5ec7801842ba0c"
APPLE_WORKFLOWS = {".github/workflows/ios-foundation.yml", ".github/workflows/ios-ipa.yml"}
ACTIVE = {"queued", "in_progress", "waiting", "pending", "requested"}


def active_runs(runs, current_id=None):
    return [r for r in runs if str(r["id"]) != str(current_id)
            and r.get("status") in ACTIVE
            and r.get("path", "").split("@")[0] in APPLE_WORKFLOWS]


def check_no_active(repository, current_id=None):
    # Public read-only API: no token, provider account or billing permissions needed.
    blocked = []
    for status in sorted(ACTIVE):
        page = 1
        while True:
            url = (f"https://api.github.com/repos/{repository}/actions/runs"
                   f"?status={status}&per_page=100&page={page}")
            request = urllib.request.Request(url, headers={"User-Agent": "Limusic-native-validation"})
            with urllib.request.urlopen(request, timeout=30) as response:
                runs = json.load(response)["workflow_runs"]
            blocked.extend(active_runs(runs, current_id))
            if len(runs) < 100:
                break
            page += 1
    if blocked:
        raise ValueError("An Apple attempt is already active; do not duplicate it: " +
                         ", ".join(str(r["id"]) for r in blocked))
    print("No other active GitHub Apple attempts found. Check external-provider attempts manually.")


def simulator(data):
    choices = []
    for runtime, devices in data["devices"].items():
        match = re.search(r"\.iOS-(\d+)-(\d+)(?:-(\d+))?$", runtime)
        if not match or int(match[1]) < 16:
            continue
        for device in devices:
            if device.get("isAvailable") and device["name"].startswith("iPhone"):
                choices.append((tuple(int(n or 0) for n in match.groups()), device["udid"]))
    if not choices:
        raise ValueError("No available iPhone simulator with iOS >= 16; install a runtime first")
    return max(choices)[1]


def kotlin_results(folder):
    files = sorted(Path(folder).glob("TEST-*.xml"))
    total = failures = skipped = 0
    for file in files:
        root = ET.parse(file).getroot()
        total += int(root.get("tests", 0))
        failures += int(root.get("failures", 0)) + int(root.get("errors", 0))
        skipped += int(root.get("skipped", 0))
    if not files or total <= skipped or failures:
        raise ValueError(f"Kotlin tests missing/zero/failed: total={total}, skipped={skipped}, failures={failures}")
    return {"total": total, "skipped": skipped, "failures": failures}


def swift_results(data, minimum=2):
    if (data["failedTests"] != 0 or data["passedTests"] < minimum
            or data["totalTestCount"] < data["passedTests"]):
        raise ValueError("Expected the required passing native integration tests and no failures")
    return data


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["source", "no-active", "simulator", "kotlin", "swift"])
    parser.add_argument("argument")
    parser.add_argument("--current-id")
    parser.add_argument("--minimum-passed", type=int, default=2)
    args = parser.parse_args()
    if args.command == "source":
        print({"baseline": BASELINE, "widgets": WIDGETS}[args.argument])
    elif args.command == "no-active":
        check_no_active(args.argument, args.current_id)
    elif args.command == "kotlin":
        print(json.dumps(kotlin_results(args.argument)))
    else:
        data = json.loads(Path(args.argument).read_text())
        print(simulator(data) if args.command == "simulator" else json.dumps(swift_results(data, args.minimum_passed)))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError) as error:
        sys.exit(str(error))
