"""Exercise the actual shell workflow with synthetic Apple commands."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
MOCK = r'''
import json
import os
from pathlib import Path
import plistlib
import shutil
import sys
import xml.etree.ElementTree as ET

args = sys.argv[1:]
tool = Path(sys.argv[0]).name
case = os.environ["MOCK_CASE"]
with open(os.environ["MOCK_TRACE"], "a") as log:
    log.write(f"{tool} {args}\n")
if tool == "uname":
    print("Darwin" if args == ["-s"] else "arm64")
elif tool == "git":
    print("0" * 40)
elif tool == "swiftc":
    executable = Path(args[args.index("-o") + 1])
    executable.write_text("#!/bin/sh\nexit 0\n")
    executable.chmod(0o755)
elif tool == "gradlew":
    if case == "dependency-failure":
        sys.exit(1)
    for plan in json.loads(Path("ci/apple/integrated-suites.json").read_text()).values():
        report = Path(plan["report"])
        report.mkdir(parents=True, exist_ok=True)
        for suite, count in plan["suites"].items():
            document = ET.Element("testsuite", tests=str(count), failures="0", errors="0", skipped="0")
            for number in range(count):
                ET.SubElement(document, "testcase", classname=suite, name=f"test{number}")
            ET.ElementTree(document).write(report / f"TEST-{suite}.xml")
    report = Path("core/domain/build/test-results/iosSimulatorArm64Test")
    report.mkdir(parents=True, exist_ok=True)
    (report / "TEST-Domain.xml").write_text('<testsuite tests="1" failures="0" errors="0" skipped="0"/>')
elif tool == "xcrun":
    if args[-1:] == ["--help"]:
        print("Usage: xcresulttool get test-results summary --path <path>")
    elif args[:4] == ["xcresulttool", "get", "test-results", "summary"]:
        assert args[4] == "--path"
        bundle = Path(args[5])
        assert (bundle / "Info.plist").is_file()
        if case == "swift-result-error" and bundle.parent.name == "WidgetPublisherTests":
            sys.exit(64)
        print((bundle / "fixture.json").read_text())
    elif args[:3] == ["simctl", "list", "devices"]:
        print("{}")
elif tool == "xcodebuild":
    if "-list" in args:
        print(json.dumps({"project": {"schemes": ["AudioPreflight", "Limusic"]}}))
    elif "test-without-building" in args:
        bundle, suite = next(arg for arg in args if arg.startswith("-only-testing:")).split(":", 1)[1].split("/")
        result = Path(args[args.index("-resultBundlePath") + 1])
        run_file = Path(args[args.index("-xctestrun") + 1])
        assert run_file.is_file()
        assert ("preflight-build" in str(run_file)) == (bundle == "AudioPreflightTests")
        if suite == "AudioRenderingPreflightTests" and case in {"audio-hang", "audio-launch-error"}:
            (result / "Staging").mkdir(parents=True)
            sys.exit(124 if case == "audio-hang" else 70)
        count = {"NativeIntegrationTests": 2, "CrossfadeTests": 3}.get(suite, 1)
        result.mkdir()
        (result / "Info.plist").touch()
        (result / "fixture.json").write_text(json.dumps(
            dict(passedTests=count, totalTestCount=count, failedTests=0, skippedTests=0)))
    elif "-derivedDataPath" in args:
        derived = Path(args[args.index("-derivedDataPath") + 1])
        products = derived / "Build/Products"
        products.mkdir(parents=True)
        if "build-for-testing" in args:
            (products / "Scheme.xctestrun").write_bytes(plistlib.dumps({"fixture": True}))
        if args[args.index("-scheme") + 1] == "AudioPreflight":
            sys.exit(1 if case == "preflight-build-failure" else 0)
        app = products / ("Debug-iphoneos" if "-sdk" in args else "Debug-iphonesimulator") / "Limusic.app"
        widget = app / "PlugIns/LimusicWidget.appex"
        for folder, executable, suffix, package in (
            (app, "Limusic", "", "APPL"), (widget, "LimusicWidget", ".widget", "XPC!"),
        ):
            folder.mkdir(parents=True)
            binary = folder / executable
            binary.write_text("fixture")
            binary.chmod(0o755)
            info = dict(CFBundleName=executable, CFBundleExecutable=executable,
                        CFBundleIdentifier="com.simohypers.limusic" + suffix,
                        CFBundlePackageType=package, MinimumOSVersion="16.0",
                        CFBundleShortVersionString="0.1.0", CFBundleVersion="1",
                        UIBackgroundModes=["audio"],
                        CFBundleURLTypes=[{"CFBundleURLSchemes": ["limusic"]}],
                        NSExtension={"NSExtensionPointIdentifier": "com.apple.widgetkit-extension"})
            if case == "packaging-failure" and "-sdk" in args and suffix:
                info["MinimumOSVersion"] = "17.0"
            (folder / "Info.plist").write_bytes(plistlib.dumps(info))
elif tool == "ditto":
    shutil.copytree(args[0], args[1])
'''


class IntegratedWorkflowTests(unittest.TestCase):
    def test_release_and_development_exit_and_artifact_policy(self):
        scenarios = [
            ("full", "pass", True),
            ("full", "audio-hang", False),
            ("development", "audio-hang", True),
            ("development", "audio-launch-error", True),
            ("development", "pass", True),
            ("development", "preflight-build-failure", False),
            ("development", "dependency-failure", False),
            ("development", "swift-result-error", False),
            ("development", "packaging-failure", False),
        ]
        for mode, case, succeeds in scenarios:
            with self.subTest(mode=mode, case=case), tempfile.TemporaryDirectory() as directory:
                self.check_workflow(Path(directory), mode, case, succeeds)

    def check_workflow(self, root, mode, case, succeeds):
        source = root / 'source'
        source.mkdir()
        for name in ('ci/apple', 'iosApp', 'gradle', 'scripts/tests'):
            shutil.copytree(ROOT / name, source / name, ignore=shutil.ignore_patterns('__pycache__'))
        flag = Path('composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect/PlatformCapabilities.ios.kt')
        (source / flag).parent.mkdir(parents=True)
        shutil.copyfile(ROOT / flag, source / flag)
        validation = source / 'ci/apple/validation.py'
        # This fixture supplies boot discovery and the read-only conflict check.
        validation.rename(validation.with_name('real_validation.py'))
        validation.write_text(
            'from real_validation import kotlin_results, main\n'
            'import sys\n'
            'if __name__ == "__main__":\n'
            '    if sys.argv[1] == "simulator": print("fixture-device")\n'
            '    elif sys.argv[1] != "no-active": main()\n'
        )
        tools = root / 'tools'
        tools.mkdir()
        stub = tools / 'stub'
        stub.write_text('#!/usr/bin/env python3\n' + MOCK)
        stub.chmod(0o755)
        for command in ('uname', 'git', 'xcodebuild', 'xcodegen', 'xcrun', 'java', 'swiftc', 'ditto', 'lipo', 'system_profiler'):
            (tools / command).symlink_to(stub.name)
        (source / 'gradlew').symlink_to(stub)
        output = root / 'output'
        trace = root / 'trace.log'
        env = os.environ | dict(
            PATH=f'{tools}:{os.environ["PATH"]}', LIMUSIC_NATIVE_OUTPUT=str(output),
            MOCK_CASE=case, MOCK_TRACE=str(trace), CM_COMMIT='0' * 40,
            GRADLE_USER_HOME=str(root / 'gradle'), KONAN_DATA_DIR=str(root / 'konan'),
        )
        result = subprocess.run(
            ['bash', str(source / 'ci/apple/validate_integrated.sh'), str(source), mode],
            env=env, text=True, capture_output=True, timeout=30,
        )
        self.assertEqual(result.returncode == 0, succeeds, result.stdout + result.stderr)
        logs = trace.read_text()
        if 'gradlew' in logs:
            self.assertLess(logs.index('AudioRenderingPreflightTests'), logs.index('gradlew'))
        if case == 'audio-hang':
            self.assertFalse(any('xcresulttool' in line and '/audio-preflight/Results.xcresult' in line
                                 for line in logs.splitlines()))
            if mode == 'full':
                self.assertNotIn('gradlew', logs)
        if mode == 'development':
            self.assertNotIn('-only-testing:IntegratedNativeTests/EqualizerTests', logs)
            self.assertNotIn('-only-testing:IntegratedNativeTests/CrossfadeTests', logs)
        packages = list(output.glob('*.ipa'))
        self.assertEqual(bool(packages), succeeds)
        self.assertEqual((output / 'SUCCESS.txt').exists(), succeeds and mode == 'full')
        if succeeds and mode == 'development':
            self.assertIn('UNVERIFIED', packages[0].name)
            manifest = (output / 'UNVERIFIED.txt').read_text()
            preflight = {'audio-hang': 'timed_out', 'audio-launch-error': 'result_unavailable'}.get(case, 'passed')
            self.assertIn(f'simulator_audio_preflight={preflight}', manifest)
            self.assertIn('equalizer_rendering=not_run\ncrossfade_rendering=not_run', manifest)
        if succeeds:
            subprocess.run(['shasum', '-a', '256', '-c', 'ipa-sha256.txt'],
                           cwd=output, check=True, capture_output=True)
        expected_log = {
            'preflight-build-failure': 'audio-preflight/build.log',
            'dependency-failure': 'kotlin-native.log',
            'swift-result-error': 'swift-features/WidgetPublisherTests/xcresulttool.log',
            'packaging-failure': 'xcode-device.log',
        }.get(case)
        if expected_log:
            self.assertTrue((output / expected_log).exists(), result.stdout + result.stderr)
