import json
from pathlib import Path
import plistlib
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
            summary={'passedTests':count,'failedTests':0,'skippedTests':0,'totalTestCount':count}
            self.assertEqual(s.verify(summary,name),summary)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,passedTests=0),name)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,skippedTests=1),name)

    def test_device_candidate_requires_independent_host_audio_evidence(self):
        failed = dict(passedTests=0, failedTests=1, skippedTests=0, totalTestCount=1)
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            test_log = output / 'test.log'
            host_log = output / 'host-coreaudio.log'
            host_log.write_text('HALC_ProxyIOContext server startup failed with error 268451843\n')
            (output / 'simulator-coreaudio.log').touch()
            test_log.write_text('preflight stage=plain_player failed position=0\n')
            self.assertEqual(s.confirm_host_audio_blocker(failed, output, 65), 'plain_player')
            for summary, status, message in (
                (failed, 65, 'preflight stage=passthrough_tap failed'),
                (dict(failed, skippedTests=1), 65, 'preflight stage=plain_player failed'),
                (failed, 70, 'preflight stage=plain_player failed'),
                ({}, 124, 'Audio test host environment was not applied'),
                ({}, 124, 'LiMusic preflight stage=passthrough_tap started'),
                ({}, 124, 'LiMusic preflight stage=plain_player started\npreflight stage=plain_player passed'),
            ):
                with self.subTest(status=status, message=message):
                    test_log.write_text(message)
                    with self.assertRaises(ValueError):
                        s.confirm_host_audio_blocker(summary, output, status)
            test_log.write_text('LiMusic preflight stage=session_activation started')
            self.assertEqual(s.confirm_host_audio_blocker({}, output, 124), 'session_activation')
            host_log.write_text('unrelated failure')
            with self.assertRaisesRegex(ValueError, 'No matching HALC'):
                s.confirm_host_audio_blocker({}, output, 124)
    def test_integrated_common_suite_includes_offline_and_fade(self):
        plan=json.loads((v.ROOT/'integrated-suites.json').read_text())
        self.assertEqual(sum(plan['common']['suites'].values()),29)
        self.assertIn('IosOfflinePersistenceTest',plan['offline']['suites'])
        self.assertIn('AudioRoutePickerTest',plan['airplay']['suites'])
        self.assertIn('JapaneseNativeReadingTest',plan['romaji']['suites'])

    def test_missing_suite_preserves_other_feature_results(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            output = root / 'artifacts'
            output.mkdir()
            plan = json.loads((v.ROOT/'integrated-suites.json').read_text())
            report = root / plan['airplay']['report']
            report.mkdir(parents=True)
            (report/'TEST-picker.xml').write_text(
                '<testsuite tests="2" failures="0" errors="0" skipped="0">'
                '<testcase classname="app.AudioRoutePickerTest" name="testOne"/>'
                '<testcase classname="app.AudioRoutePickerTest" name="testTwo"/>'
                '</testsuite>'
            )
            with self.assertRaisesRegex(ValueError, 'Missing or failing native test results'):
                v.verify(root, output)
            results = json.loads((output/'kotlin-features.json').read_text())
            self.assertEqual(results['airplay']['required_suites'], {'AudioRoutePickerTest': 2})
            self.assertIn('error', results['romaji'])
            self.assertTrue((output/'airplay/kotlin-results/TEST-picker.xml').is_file())

if __name__=='__main__': unittest.main()
