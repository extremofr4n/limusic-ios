import json
from pathlib import Path
import plistlib
import struct
import subprocess
import sys
import tempfile
import unittest
import verify_integrated as v
import swift_feature_results as s


class IntegratedTests(unittest.TestCase):
    def test_processed_widget_plist_requires_resolved_bundle_name(self):
        source = v.ROOT.parents[1] / 'iosApp' / 'LimusicWidget' / 'Info.plist'
        info = plistlib.loads(source.read_bytes())
        self.assertEqual(info['CFBundleName'], '$(PRODUCT_NAME)')
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'Info.plist'
            for name in ('', ' ', '$(PRODUCT_NAME)', '${PRODUCT_NAME}', 42):
                with self.subTest(name=name):
                    path.write_bytes(plistlib.dumps(dict(info, CFBundleName=name), fmt=plistlib.FMT_BINARY))
                    with self.assertRaisesRegex(ValueError, 'CFBundleName'):
                        v.verify_widget_plist(path)
            info.pop('CFBundleName')
            path.write_bytes(plistlib.dumps(info, fmt=plistlib.FMT_BINARY))
            with self.assertRaisesRegex(ValueError, 'CFBundleName'):
                v.verify_widget_plist(path)
            path.write_bytes(plistlib.dumps(dict(info, CFBundleName='LimusicWidget'), fmt=plistlib.FMT_BINARY))
            v.verify_widget_plist(path)

    def test_all_features_must_be_enabled(self):
        source=Path(__file__).resolve().parents[2]
        v.source_policy(source)
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder)
            path=root/'composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect'
            path.mkdir(parents=True)
            (path/'PlatformCapabilities.ios.kt').write_text('actual val downloads: Boolean = false')
            with self.assertRaises(ValueError): v.source_policy(root)
    def test_required_native_swift_suites_cannot_be_substituted(self):
        for name,count in s.REQUIRED.items():
            summary = dict(passedTests=count, failedTests=0, skippedTests=0, expectedFailures=0,
                           totalTestCount=count, result='Passed')
            self.assertEqual(s.verify(summary,name),summary)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,passedTests=0),name)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,skippedTests=1),name)
            for key, value in (('expectedFailures', 1), ('result', 'Failed'), ('passedTests', True)):
                with self.assertRaises(ValueError):
                    s.verify(dict(summary, **{key: value}), name)
            with self.assertRaises(ValueError):
                s.verify({key: value for key, value in summary.items() if key != 'skippedTests'}, name)

    def test_kotlin_gate_requires_the_exact_migration_test_count(self):
        plan = json.loads((v.ROOT/'integrated-suites.json').read_text())
        expected = plan['offline']['suites']['IosOfflineStoreTest']
        self.assertEqual(expected, 7)
        with tempfile.TemporaryDirectory() as folder:
            report = Path(folder)
            for count in (expected - 1, expected, expected + 1):
                cases = ''.join(
                    f'<testcase classname="fixtures.IosOfflineStoreTest" name="test{i}"/>'
                    for i in range(count)
                )
                (report/'TEST-offline.xml').write_text(f'<testsuite tests="{count}">{cases}</testsuite>')
                if count == expected:
                    v.check_suites(report, {'IosOfflineStoreTest': expected})
                else:
                    with self.assertRaisesRegex(ValueError, 'Native suite counts differ'):
                        v.check_suites(report, {'IosOfflineStoreTest': expected})

    def test_device_macho_checks_platform_and_deployment(self):
        header = struct.pack('<8I', 0xFEEDFACF, 0x0100000C, 0, 2, 1, 24, 0, 0)
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'executable'
            for platform, minimum in ((2, 16), (7, 16), (2, 26)):
                with self.subTest(platform=platform, minimum=minimum):
                    path.write_bytes(header + struct.pack('<6I', 0x32, 24, platform, minimum << 16, 26 << 16, 0))
                    if (platform, minimum) == (2, 16):
                        v.verify_device_executable(path)
                    else:
                        with self.assertRaisesRegex(ValueError, 'iOS device platform'):
                            v.verify_device_executable(path)
            path.write_bytes(header)
            with self.assertRaisesRegex(ValueError, 'load command table'):
                v.verify_device_executable(path)

    def test_development_plan_omits_only_rendering_suites(self):
        with tempfile.TemporaryDirectory() as folder:
            plan = Path(folder) / 'plan.txt'
            for mode in ('full', 'development'):
                with self.subTest(mode=mode):
                    subprocess.run([sys.executable, str(v.ROOT / 'swift_feature_results.py'),
                                    'plan', mode, str(plan)], check=True)
                    suites = {line.split()[1] for line in plan.read_text().splitlines()}
                    expected = set(s.REQUIRED)
                    if mode == 'development':
                        expected -= s.RENDERING
                    self.assertEqual(suites, expected)
                    self.assertNotIn(s.PREFLIGHT, suites)

    def test_integrated_common_suite_includes_offline_and_fade(self):
        plan=json.loads((v.ROOT/'integrated-suites.json').read_text())
        self.assertEqual(sum(plan['common']['suites'].values()),34)
        self.assertIn('IosOfflinePersistenceTest',plan['offline']['suites'])
        self.assertIn('AudioRoutePickerTest',plan['airplay']['suites'])
        self.assertEqual(plan['airplay']['suites']['ArtworkPersistenceTest'], 2)
        self.assertIn('JapaneseNativeReadingTest',plan['romaji']['suites'])

    def test_missing_suite_preserves_other_feature_results(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            output = root / 'artifacts'
            output.mkdir()
            plan = json.loads((v.ROOT/'integrated-suites.json').read_text())
            report = root / plan['airplay']['report']
            report.mkdir(parents=True)
            picking = plan['airplay']['suites']
            rows = ''.join(
                f'<testcase classname="app.{suite}" name="test{i}"/>'
                for suite, size in picking.items()
                for i in range(size)
            )
            (report/'TEST-picker.xml').write_text(f'<testsuite tests="{sum(picking.values())}">{rows}</testsuite>')
            with self.assertRaisesRegex(ValueError, 'Missing or failing native test results'):
                v.verify(root, output)
            results = json.loads((output/'kotlin-features.json').read_text())
            self.assertEqual(results['airplay']['required_suites'], picking)
            self.assertIn('error', results['romaji'])
            self.assertTrue((output/'airplay/kotlin-results/TEST-picker.xml').is_file())

if __name__=='__main__': unittest.main()
