#!/usr/bin/env python3
"""Fail-closed, provider-independent native validation evidence checks (GPL-3.0)."""
import argparse
from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
import json
import os
from pathlib import Path
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
APPLE_WORKFLOWS = {
    ".github/workflows/ios-foundation.yml",
    ".github/workflows/ios-ipa.yml",
    ".github/workflows/ios-intel-validation.yml",
    ".github/workflows/ios-smoke.yml",
}
ACTIVE = {"queued", "in_progress", "waiting", "pending", "requested"}


def active_runs(runs, current_id=None):
    return [r for r in runs if str(r["id"]) != str(current_id)
            and r.get("status") in ACTIVE
            and r.get("path", "").split("@")[0] in APPLE_WORKFLOWS]


class GuardError(RuntimeError):
    """Safe user-facing diagnostics; never include request headers or raw API bodies."""


def api_failure(error, authenticated):
    # Inspect only to classify, never print the response body (or Authorization header).
    try:
        body = error.read(8192).decode("utf-8", errors="replace").lower()
    finally:
        error.close()
    headers = error.headers or {}
    limited = (error.code == 429 or (error.code == 403 and (
        headers.get("X-RateLimit-Remaining") == "0" or headers.get("Retry-After")
        or "rate limit" in body or "secondary rate" in body)))
    mode = "authenticated" if authenticated else "anonymous"
    prefix = f"GitHub API HTTP {error.code} ({mode}); duplicate-build status is UNKNOWN. "
    if limited:
        timing = []
        retry = headers.get("Retry-After", "")
        if retry.isdigit():
            timing.append(f"Retry-After: {int(retry)} seconds")
        elif retry:
            try:
                instant = parsedate_to_datetime(retry).astimezone(timezone.utc)
                timing.append("retry after: " + instant.isoformat())
            except (TypeError, ValueError, OverflowError):
                pass
        reset = headers.get("X-RateLimit-Reset", "")
        if reset.isdigit():
            try:
                instant = datetime.fromtimestamp(int(reset), timezone.utc)
                timing.append("quota reset: " + instant.isoformat())
            except (ValueError, OverflowError, OSError):
                pass
        advice = ("Wait for the quota/secondary limit to recover before retrying manually. "
                  if authenticated else
                  "Set the secure LIMUSIC_GITHUB_READ_TOKEN variable with repository Actions: read, "
                  "or wait for the anonymous quota to reset before retrying manually. ")
        return GuardError(prefix + "Rate limited. " + advice +
                          ("; ".join(timing) + ". " if timing else "") +
                          "Stopped without retries or sleeps; no build is allowed to proceed.")
    if error.code == 401:
        advice = "Replace the invalid/expired secure token; do not fall back to anonymous access."
    elif error.code in (403, 404):
        advice = ("Check token expiry, selected repository and Actions: read permission. "
                  "A forbidden/not-found response is not evidence that no builds are active.")
    else:
        advice = "Check GitHub availability and retry manually when the API is healthy."
    return GuardError(prefix + advice + " Stopped without retries.")


def check_no_active(repository, current_id=None):
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
        raise GuardError("Expected a GitHub owner/repository name")
    token = os.environ.get("LIMUSIC_GITHUB_READ_TOKEN", "").strip()
    if any(ch.isspace() or ord(ch) > 127 for ch in token):
        raise GuardError("Secure token contains invalid whitespace/non-ASCII characters; "
                         "correct LIMUSIC_GITHUB_READ_TOKEN before retrying.")
    headers = {"User-Agent": "Limusic-native-validation", "Accept": "application/vnd.github+json",
               "X-GitHub-Api-Version": "2022-11-28"}
    if token:
        headers["Authorization"] = "Bearer " + token
    scanned = 0
    # One unfiltered request normally replaces five per-status requests. Inspect every page:
    # an older queued run may sit behind recently completed runs. Never silently truncate.
    for page in range(1, 11):
        url = f"https://api.github.com/repos/{repository}/actions/runs?per_page=100&page={page}"
        request = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(request, timeout=15) as response:
                data = json.load(response)
                link = response.headers.get("Link", "")
        except urllib.error.HTTPError as error:
            raise api_failure(error, bool(token)) from None
        except (urllib.error.URLError, TimeoutError, OSError):
            raise GuardError("GitHub API unreachable; duplicate-build status is UNKNOWN. "
                             "Check network/TLS and retry manually. No automatic retries.") from None
        except (ValueError, UnicodeError):
            raise GuardError("Invalid GitHub API JSON; duplicate-build status is UNKNOWN.") from None
        if (not isinstance(data, dict) or not isinstance(data.get("workflow_runs"), list)
                or type(data.get("total_count")) is not int):
            raise GuardError("Incomplete GitHub API response; duplicate-build status is UNKNOWN.")
        runs = data["workflow_runs"]
        for run in runs:
            if (not isinstance(run, dict) or not isinstance(run.get("id"), int)
                    or not isinstance(run.get("path"), str)
                    or run.get("status") not in ACTIVE | {"completed"}):
                raise GuardError("Unknown GitHub run schema/status; duplicate-build status is UNKNOWN.")
        blocked = active_runs(runs, current_id)
        if blocked:
            raise GuardError("An Apple attempt is already active; do not duplicate it: " +
                             ", ".join(str(r["id"]) for r in blocked))
        scanned += len(runs)
        has_next = bool(re.search(r';\s*rel="next"', link))
        if not has_next:
            if data["total_count"] != scanned:
                raise GuardError("Incomplete/changing GitHub run listing; duplicate-build status is UNKNOWN.")
            print(f"No other active GitHub Apple attempts found ({page} request(s), {scanned} runs, "
                  f"{'authenticated' if token else 'anonymous'}). Check external-provider attempts manually.")
            return
    raise GuardError("GitHub listing exceeds the 10-page safety budget; duplicate-build status is UNKNOWN. "
                     "Review the guard's pagination budget before retrying; no build may proceed.")


def simulator(data, sdk_version=None):
    requested = tuple(map(int, sdk_version.split(".")[:2])) if sdk_version else None
    choices = []
    for runtime, devices in data["devices"].items():
        match = re.search(r"\.iOS-(\d+)-(\d+)(?:-(\d+))?$", runtime)
        if not match or int(match[1]) < 16:
            continue
        if requested and tuple(map(int, match.groups()[:2])) != requested:
            continue
        for device in devices:
            if device.get("isAvailable") and device["name"].startswith("iPhone"):
                choices.append((tuple(int(n or 0) for n in match.groups()), device["udid"]))
    if not choices:
        runtime = sdk_version or ">= 16"
        raise ValueError(f"No available iPhone simulator for iOS {runtime}; inspect installed runtimes")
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
    parser.add_argument("command", choices=["no-active", "simulator", "kotlin", "swift"])
    parser.add_argument("argument")
    parser.add_argument("--current-id")
    parser.add_argument("--sdk-version")
    parser.add_argument("--minimum-passed", type=int, default=2)
    args = parser.parse_args()
    if args.command == "no-active":
        check_no_active(args.argument, args.current_id)
    elif args.command == "kotlin":
        print(json.dumps(kotlin_results(args.argument)))
    else:
        data = json.loads(Path(args.argument).read_text())
        print(simulator(data, args.sdk_version) if args.command == "simulator" else json.dumps(swift_results(data, args.minimum_passed)))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, GuardError) as error:
        sys.exit(str(error))
