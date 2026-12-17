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
import struct
import sys
import xml.etree.ElementTree as ET

args = sys.argv[1:]
tool = Path(sys.argv[0]).name
case = os.environ["MOCK_CASE"]
intel = os.environ["MOCK_MODE"] == "intel"
report_target = "iosX64Test" if intel else "iosSimulatorArm64Test"
with open(os.environ["MOCK_TRACE"], "a") as log:
    log.write(f"{tool} {args}\n")
if tool == "uname":
    print("Darwin" if args == ["-s"] else ("x86_64" if intel else "arm64"))
elif tool == "git":
    print("0" * 40)
elif tool == "java":
    print('openjdk version "21.0.8"')
elif tool == "xcodegen":
    if "audio-preflight.yml" in args and case == "preflight-generation-failure":
        sys.exit(1)
elif tool == "swiftc":
    executable = Path(args[args.index("-o") + 1])
    executable.write_text("#!/bin/sh\nexit 0\n")
    executable.chmod(0o755)
elif tool == "gradlew":
    if case == "dependency-failure":
        sys.exit(1)
    for plan in json.loads(Path("ci/apple/integrated-suites.json").read_text()).values():
        report = Path(plan["report"]).with_name(report_target)
        report.mkdir(parents=True, exist_ok=True)
        for suite, count in plan["suites"].items():
            document = ET.Element("testsuite", tests=str(count), failures="0", errors="0", skipped="0")
            for number in range(count):
                ET.SubElement(document, "testcase", classname=suite, name=f"test{number}")
            ET.ElementTree(document).write(report / f"TEST-{suite}.xml")
    report = Path("core/domain/build/test-results") / report_target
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
        trace = Path(os.environ["MOCK_TRACE"]).read_text()
        first_attempt = trace.count("xcrun ['simctl', 'list', 'devices'") == 1
        if (case == "discovery-timeout" and first_attempt) or case == "discovery-exhausted":
            print('{"devices":', end="")
            print("simctl exceeded 120s", file=sys.stderr)
            sys.exit(124)
        if case == "discovery-initializing" and first_attempt:
            print("CoreSimulatorService connection became invalid.", file=sys.stderr)
            sys.exit(70)
        if case == "discovery-permanent-error":
            print("simctl: invalid option", file=sys.stderr)
            sys.exit(64)
        devices = [] if case == "discovery-no-runtime" else [
            {"name": "iPhone fixture", "isAvailable": True, "udid": "fixture-device"},
        ]
        print(json.dumps({"devices": {"com.apple.CoreSimulator.SimRuntime.iOS-26-0": devices}}))
    elif args[:2] == ["simctl", "bootstatus"] and case == "boot-timeout":
        sys.exit(124)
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
        count = {"NativeIntegrationTests": 4, "CrossfadeTests": 5, "WidgetPublisherTests": 3}.get(suite, 1)
        result.mkdir()
        (result / "Info.plist").touch()
        (result / "fixture.json").write_text(json.dumps(
            dict(passedTests=count, totalTestCount=count, failedTests=0, skippedTests=0,
                 expectedFailures=0, result="Passed")))
    elif "-derivedDataPath" in args:
        derived = Path(args[args.index("-derivedDataPath") + 1])
        products = derived / "Build/Products"
        products.mkdir(parents=True)
        if "build-for-testing" in args:
            (products / "Scheme.xctestrun").write_bytes(plistlib.dumps({"fixture": True}))
        if args[args.index("-scheme") + 1] == "AudioPreflight":
            assert args[args.index("-project") + 1].endswith("LimusicAudioPreflight.xcodeproj")
            sys.exit(1 if case == "preflight-build-failure" else 0)
        if "-sdk" in args and case == "device-link-failure":
            sys.exit(65)
        app = products / ("Debug-iphoneos" if "-sdk" in args else "Debug-iphonesimulator") / "Limusic.app"
        widget = app / "PlugIns/LimusicWidget.appex"
        for folder, executable, suffix, package in (
            (app, "Limusic", "", "APPL"), (widget, "LimusicWidget", ".widget", "XPC!"),
        ):
            folder.mkdir(parents=True)
            binary = folder / executable
            platform = 2 if "-sdk" in args and case != "simulator-as-device" else 7
            binary.write_bytes(struct.pack("<8I", 0xFEEDFACF, 0x0100000C, 0, 2, 1, 24, 0, 0) +
                               struct.pack("<6I", 0x32, 24, platform, 16 << 16, 26 << 16, 0))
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
        if case == "widget-debug-dylib" and "-sdk" in args:
            (widget / "LimusicWidget.debug.dylib").touch()
elif tool == "ditto":
    shutil.copytree(args[0], args[1])
'''


class IntegratedWorkflowTests(unittest.TestCase):
    def test_release_and_development_exit_and_artifact_policy(self):
        scenarios = [
            ("full", "pass", True),
            ("full", "audio-hang", False),
            ("full", "audio-launch-error", False),
            ("full", "preflight-build-failure", False),
            ("full", "preflight-generation-failure", False),
            ("development", "pass", True),
            ("development", "discovery-timeout", True),
            ("development", "discovery-initializing", True),
            ("development", "discovery-exhausted", False),
            ("development", "discovery-permanent-error", False),
            ("development", "discovery-no-runtime", False),
            ("development", "boot-timeout", False),
            ("development", "preflight-build-failure", True),
            ("development", "preflight-generation-failure", True),
            ("development", "dependency-failure", False),
            ("development", "device-link-failure", False),
            ("development", "simulator-as-device", False),
            ("development", "widget-debug-dylib", False),
            ("development", "swift-result-error", False),
            ("development", "packaging-failure", False),
        ]
        for mode, case, succeeds in scenarios:
            with self.subTest(mode=mode, case=case), tempfile.TemporaryDirectory() as directory:
                self.check_workflow(Path(directory), mode, case, succeeds)

    def test_intel_device_artifact_requires_its_supported_checks(self):
        for case, succeeds in (
            ('pass', True), ('audio-hang', True), ('preflight-build-failure', True),
            ('boot-timeout', True), ('dependency-failure', False), ('device-link-failure', False),
        ):
            with self.subTest(case=case), tempfile.TemporaryDirectory() as directory:
                self.check_workflow(Path(directory), 'intel', case, succeeds)

    def check_workflow(self, root, mode, case, succeeds):
        source = root / 'source'
        source.mkdir()
        for name in ('ci/apple', 'iosApp', 'gradle', 'scripts/tests'):
            shutil.copytree(ROOT / name, source / name, ignore=shutil.ignore_patterns('__pycache__'))
        flag = Path('composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect/PlatformCapabilities.ios.kt')
        (source / flag).parent.mkdir(parents=True)
        shutil.copyfile(ROOT / flag, source / flag)
        validation = source / 'ci/apple/validation.py'
        # Only the read-only GitHub conflict check needs bypassing in fixtures.
        validation.rename(validation.with_name('real_validation.py'))
        validation.write_text(
            'from real_validation import kotlin_results, main\n'
            'import sys\n'
            'if __name__ == "__main__":\n'
            '    if sys.argv[1] != "no-active": main()\n'
        )
        tools = root / 'tools'
        tools.mkdir()
        stub = tools / 'stub'
        stub.write_text('#!/usr/bin/env python3\n' + MOCK)
        stub.chmod(0o755)
        for command in ('uname', 'git', 'xcodebuild', 'xcodegen', 'xcrun', 'java', 'swiftc', 'ditto', 'lipo',
                        'system_profiler', 'sleep'):
            (tools / command).symlink_to(stub.name)
        (source / 'gradlew').symlink_to(stub)
        output = root / 'output'
        trace = root / 'trace.log'
        env = os.environ | dict(
            PATH=f'{tools}:{os.environ["PATH"]}', LIMUSIC_NATIVE_OUTPUT=str(output),
            MOCK_CASE=case, MOCK_TRACE=str(trace), MOCK_MODE=mode, GITHUB_REPOSITORY='fixture/limusic',
            GITHUB_RUN_ID='1', LIMUSIC_REVIEWED_SOURCE='0' * 40, CM_COMMIT='0' * 40,
            GRADLE_USER_HOME=str(root / 'gradle'), KONAN_DATA_DIR=str(root / 'konan'),
        )
        command = ['bash', str(source / 'ci/apple/validate_intel.sh')] if mode == 'intel' else [
            'bash', str(source / 'ci/apple/validate_integrated.sh'), str(source), mode,
        ]
        result = subprocess.run(
            command, cwd=source,
            env=env, text=True, capture_output=True, timeout=30,
        )
        self.assertEqual(result.returncode == 0, succeeds, result.stdout + result.stderr)
        logs = trace.read_text()
        if mode != 'intel' and case.startswith('discovery-'):
            attempts = 2 if case in {'discovery-timeout', 'discovery-initializing', 'discovery-exhausted'} else 1
            self.assertEqual(logs.count("xcrun ['simctl', 'list', 'devices'"), attempts)
            self.assertEqual(logs.count("sleep ['5']"), attempts - 1)
            self.assertIn('simulator-discovery-1.log (limit 120s)', result.stdout)
            self.assertTrue((output / 'simulator-discovery-1.log').is_file())
            self.assertEqual((output / 'simulator-discovery-2.log').exists(), attempts == 2)
            if succeeds:
                self.assertIn('simulator-boot.log (limit 900s)', result.stdout)
                self.assertIn("xcrun ['simctl', 'bootstatus', 'fixture-device', '-b']", logs)
            else:
                self.assertNotIn("'bootstatus'", logs)
                self.assertNotIn('gradlew', logs)
        if mode != 'intel' and case == 'boot-timeout':
            self.assertIn('simulator-boot.log (limit 900s)', result.stdout)
            self.assertEqual(logs.count("xcrun ['simctl', 'bootstatus'"), 1)
            self.assertNotIn('gradlew', logs)
        if mode == 'full' and 'gradlew' in logs:
            self.assertLess(logs.index('AudioRenderingPreflightTests'), logs.index('gradlew'))
        if case == 'audio-hang':
            self.assertFalse(any('xcresulttool' in line and '/audio-preflight/Results.xcresult' in line
                                 for line in logs.splitlines()))
            if mode == 'full':
                self.assertNotIn('gradlew', logs)
        if mode == 'development':
            self.assertNotIn('AudioPreflight', logs)
            self.assertNotIn('audio-preflight.yml', logs)
            if succeeds:
                self.assertLess(logs.index("'generic/platform=iOS'"), logs.index('test-without-building'))
            self.assertNotIn('-only-testing:IntegratedNativeTests/EqualizerTests', logs)
            self.assertNotIn('-only-testing:IntegratedNativeTests/CrossfadeTests', logs)
        packages = list((output / 'ipa').glob('*.ipa'))
        package_expected = succeeds or (mode == 'intel' and case == 'dependency-failure')
        self.assertEqual(bool(packages), package_expected)
        if package_expected and not succeeds:
            manifest = (output / 'ipa/UNVERIFIED.txt').read_text()
            self.assertIn('intel_core_native_tests=failed_or_incomplete', manifest)
            self.assertIn('device_package_integrity=passed', manifest)
        self.assertEqual((output / 'ipa/SUCCESS.txt').exists(), succeeds and mode == 'full')
        if succeeds and mode == 'development':
            self.assertIn('UNVERIFIED', packages[0].name)
            manifest = (output / 'ipa/UNVERIFIED.txt').read_text()
            self.assertIn('simulator_audio_preflight=not_run', manifest)
            self.assertIn('equalizer_rendering=not_run\ncrossfade_rendering=not_run', manifest)
            self.assertIn('phase_2_device_acceptance=unverified', manifest)
        if succeeds and mode == 'intel':
            self.assertIn('ARCHS=arm64', logs)
            self.assertNotIn('-scheme Limusic -sdk iphonesimulator', logs)
            manifest = (output / 'ipa/UNVERIFIED.txt').read_text()
            self.assertIn('equalizer_rendering=not_run', manifest)
            self.assertIn('integrated_app_xctest=not_run_missing_x86_64_dependencies', manifest)
            if case == 'boot-timeout':
                self.assertIn('intel_core_native_tests=not_run_simulator_unavailable', manifest)
                self.assertIn(':lastfm:compileTestKotlinIosX64', logs)
            else:
                self.assertIn(':lastfm:iosX64Test', logs)
                self.assertIn('ARCHS=x86_64', logs)
                statuses = {'pass': 'passed', 'audio-hang': 'timed_out',
                            'preflight-build-failure': 'not_run_probe_build_unavailable'}
                self.assertIn(f'independent_audio_preflight={statuses[case]}', manifest)
        if succeeds and mode != 'intel':
            self.assertIn(':lastfm:iosSimulatorArm64Test', logs)
        if succeeds:
            subprocess.run(['shasum', '-a', '256', '-c', 'ipa-sha256.txt'],
                           cwd=output / 'ipa', check=True, capture_output=True)
        expected_log = {
            'preflight-build-failure': 'audio-preflight/build.log',
            'preflight-generation-failure': 'audio-preflight/xcodegen.log',
            'dependency-failure': 'kotlin-native.log',
            'device-link-failure': 'xcode-device.log',
            'simulator-as-device': 'xcode-device.log',
            'widget-debug-dylib': 'xcode-device.log',
            'swift-result-error': 'swift-features/WidgetPublisherTests/xcresulttool.log',
            'packaging-failure': 'xcode-device.log',
        }.get(case)
        if expected_log and not succeeds and mode != 'intel':
            self.assertTrue((output / expected_log).exists(), result.stdout + result.stderr)
