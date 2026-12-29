#!/usr/bin/env python3
"""Fast local preflight checks for the Limusic iOS port.

Runs without Gradle or Xcode and catches cheap-to-detect issues before dispatching the expensive
macOS CI workflows: malformed/translated resources, placeholder mismatches, JVM imports in changed
commonMain files, staged forbidden files, whitespace errors and version/doc drift.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESOURCES = ROOT / "composeApp/src/commonMain/composeResources"
BASE_LOCALE_DIR = "values"
PLACEHOLDER_RE = re.compile(r"(?<!\d)%(?:\d+\$)?[#0\-+,(]*\d*(?:\.\d+)?[sdifcoxX]")
FORBIDDEN_STAGED_RE = re.compile(r"(?:^|/)dist/|(?:^|/)local\.properties$")


class Report:
    def __init__(self) -> None:
        self.errors: list[str] = []
        self.warnings: list[str] = []
        self.lines: list[str] = []

    def error(self, message: str) -> None:
        self.errors.append(message)

    def warn(self, message: str) -> None:
        self.warnings.append(message)

    def info(self, message: str) -> None:
        self.lines.append(message)


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def placeholder_set(text: str) -> set[str]:
    return {match for match in PLACEHOLDER_RE.findall(text) if match != "%%"}


def normalize_locale(value: str) -> str:
    value = value.strip()
    if value.startswith("values-"):
        value = value[len("values-"):]
    value = re.sub(r"-r([A-Za-z]{2})$", r"-\1", value)
    return value.lower()


def locale_from_dir(path: Path) -> str:
    return normalize_locale(path.name)


def parse_strings(path: Path) -> tuple[dict[str, str], list[str]]:
    tree = ET.parse(path)
    root = tree.getroot()
    entries: dict[str, str] = {}
    duplicates: list[str] = []
    for child in root:
        if child.tag not in {"string", "plurals", "string-array", "array"}:
            continue
        name = child.attrib.get("name")
        if not name:
            continue
        if name in entries:
            duplicates.append(name)
        entries[name] = " ".join(part.strip() for part in child.itertext() if part.strip())
    return entries, duplicates


def check_resources(report: Report, required_locales: set[str]) -> None:
    base_file = RESOURCES / BASE_LOCALE_DIR / "strings.xml"
    try:
        base, base_dupes = parse_strings(base_file)
    except (OSError, ET.ParseError) as exc:
        report.error(f"cannot parse {base_file.relative_to(ROOT)}: {exc}")
        return
    if base_dupes:
        report.error(f"{base_file.relative_to(ROOT)}: duplicate keys: {', '.join(base_dupes)}")

    for locale_dir in sorted(p for p in RESOURCES.glob("values-*") if p.is_dir()):
        strings_file = locale_dir / "strings.xml"
        rel = strings_file.relative_to(ROOT)
        if not strings_file.exists():
            report.warn(f"{rel} is missing")
            continue
        try:
            locale, dupes = parse_strings(strings_file)
        except ET.ParseError as exc:
            report.error(f"{rel}: XML parse error: {exc}")
            continue
        if dupes:
            report.error(f"{rel}: duplicate keys: {', '.join(dupes)}")

        missing = sorted(set(base) - set(locale))
        extra = sorted(set(locale) - set(base))
        mismatches: list[str] = []
        for key in sorted(set(base) & set(locale)):
            expected = placeholder_set(base[key])
            actual = placeholder_set(locale[key])
            if expected != actual:
                mismatches.append(
                    f"{key}: expected {sorted(expected)} but got {sorted(actual)}"
                )
        for message in mismatches:
            report.error(f"{rel}: placeholder mismatch in {message}")
        if extra:
            report.warn(f"{rel}: {len(extra)} extra key(s) not in base strings.xml")
            report.info(f"  extra keys: {', '.join(extra)}")

        code = locale_from_dir(locale_dir)
        if code in required_locales and missing:
            report.error(f"{rel}: {len(missing)} missing key(s) required by --require-complete")
            report.info(f"  missing: {', '.join(missing)}")
        report.info(
            f"strings {locale_dir.name}: {len(locale)}/{len(base)} keys, "
            f"{len(missing)} missing, {len(mismatches)} placeholder issue(s)"
        )


def changed_files() -> list[str]:
    files: set[str] = set()
    diff = git("diff", "--name-only", "-z", "HEAD")
    if diff.returncode == 0:
        files.update(name for name in diff.stdout.split("\0") if name)
    untracked = git("ls-files", "--others", "--exclude-standard", "-z")
    if untracked.returncode == 0:
        files.update(name for name in untracked.stdout.split("\0") if name)
    return sorted(files)


def check_git_and_kotlin(report: Report) -> None:
    for args in (("diff", "--check"), ("diff", "--cached", "--check")):
        result = git(*args)
        if result.returncode != 0:
            output = (result.stdout + result.stderr).strip()
            report.error(f"git {' '.join(args)} failed:\n{output}")

    staged = git("diff", "--cached", "--name-only", "-z", "HEAD")
    names = staged.stdout.split("\0") if staged.returncode == 0 else []
    for name in names:
        if name and FORBIDDEN_STAGED_RE.search(name):
            report.error(f"forbidden generated/local file is staged: {name}")

    for name in changed_files():
        if not name.endswith(".kt") or "commonMain" not in Path(name).parts and "/commonMain/" not in name:
            continue
        path = ROOT / name
        if not path.exists():
            continue
        for lineno, line in enumerate(path.read_text(errors="replace").splitlines(), 1):
            if re.match(r"\s*import\s+(java|javax|android)\.", line):
                report.error(f"{name}:{lineno}: JVM/Android import in commonMain: {line.strip()}")
            if re.search(r"\bString\.format\s*\(", line):
                report.error(f"{name}:{lineno}: String.format is not available in common Kotlin")


def check_versions(report: Report) -> None:
    project = (ROOT / "iosApp/project.yml").read_text()
    version_match = re.search(r'MARKETING_VERSION:\s*"([^"]+)"', project)
    build_match = re.search(r'CURRENT_PROJECT_VERSION:\s*"([^"]+)"', project)
    if not version_match or not build_match:
        report.error("could not read MARKETING_VERSION/CURRENT_PROJECT_VERSION from iosApp/project.yml")
        return
    version = version_match.group(1)
    build = build_match.group(1)
    report.info(f"version iosApp: v{version} (build {build})")

    readme = (ROOT / "README.md").read_text()
    readme_match = re.search(
        r"Status:\s*\**v([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.]+)?)", readme
    )
    if not readme_match:
        report.warn("README.md: no 'Status: vX.Y.Z' reference found to check")
    elif readme_match.group(1) != version:
        report.error(
            f"version mismatch: iosApp/project.yml has {version} but README.md says "
            f"{readme_match.group(1)}"
        )

    port = (ROOT / "IOS-PORT.md").read_text()
    published_line = next(
        (line for line in port.splitlines() if "Version publiée" in line), ""
    )
    port_version = re.search(r"`?v([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.]+)?)`?", published_line)
    port_build = re.search(r"build\s+(\d+)", published_line)
    if not port_version:
        report.warn("IOS-PORT.md: no published version line found to check")
    else:
        if port_version.group(1) != version:
            report.error(
                f"version mismatch: iosApp/project.yml has {version} but IOS-PORT.md says "
                f"{port_version.group(1)}"
            )
        if port_build and port_build.group(1) != build:
            report.error(
                f"build mismatch: iosApp/project.yml has build {build} but IOS-PORT.md says "
                f"build {port_build.group(1)}"
            )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--require-complete",
        action="append",
        default=[],
        metavar="LOCALES",
        help="Comma-separated locales with no allowed missing keys (e.g. fr or fr,de)",
    )
    args = parser.parse_args()
    required = {
        normalize_locale(locale)
        for group in args.require_complete
        for locale in group.split(",")
        if locale.strip()
    }

    report = Report()
    check_resources(report, required)
    check_git_and_kotlin(report)
    check_versions(report)

    for line in report.lines:
        print(line)
    for warning in report.warnings:
        print(f"WARN  {warning}")
    for error in report.errors:
        print(f"ERROR {error}")

    if report.errors:
        print(f"\npreflight failed: {len(report.errors)} error(s), {len(report.warnings)} warning(s)")
        return 1
    print(f"\npreflight passed: 0 errors, {len(report.warnings)} warning(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
