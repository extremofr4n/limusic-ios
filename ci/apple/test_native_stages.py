import json
from pathlib import Path
import tempfile
import unittest
import native_stages as n


class NativeStageTests(unittest.TestCase):
    def test_sources_are_fixed_and_baseline_is_unchanged(self):
        self.assertEqual(n.stage('baseline')['source'], 'e8e0c5b69aae05dac7108ff80928c286ee2122b6')
        for name in ('baseline', 'airplay', 'romaji', 'offline', 'widgets'):
            self.assertRegex(n.stage(name)['source'], r'^[0-9a-f]{40}$')
        with self.assertRaises(KeyError):
            n.stage('arbitrary-branch')

    def test_required_suites_and_skipped_cases_cannot_be_hidden_by_other_passes(self):
        with tempfile.TemporaryDirectory() as folder:
            p = Path(folder, 'TEST-fixture.xml')
            p.write_text('<testsuite tests="2" name="a.Wanted"><testcase classname="a.Wanted"/>'
                         '<testcase classname="a.Other"/></testsuite>')
            self.assertEqual(n.check_suites(folder, {'Wanted': 1})['total'], 2)
            with self.assertRaises(ValueError):
                n.check_suites(folder, {'Missing': 1})
            with self.assertRaises(ValueError):
                n.check_suites(folder, {'Wanted': 2})
            p.write_text('<testsuite tests="2" skipped="1"><testcase classname="Wanted"/>'
                         '<testcase classname="Other"><skipped/></testcase></testsuite>')
            with self.assertRaises(ValueError):
                n.check_suites(folder, {'Wanted': 1})

    def test_offline_copies_existing_fixtures_without_changing_originals(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for suite in n.stage('offline')['common_overlay']:
                original = root / 'core/common/src/androidHostTest/kotlin/com/simohypers/limusic/common' / (suite + '.kt')
                original.parent.mkdir(parents=True, exist_ok=True)
                original.write_text('fixture ' + suite)
            n.prepare(root, 'offline')
            for suite in n.stage('offline')['common_overlay']:
                relative = Path('kotlin/com/simohypers/limusic/common') / (suite + '.kt')
                self.assertEqual((root / 'core/common/src/iosTest' / relative).read_bytes(),
                                 (root / 'core/common/src/androidHostTest' / relative).read_bytes())
            self.assertTrue((root / 'iosApp/NativeValidationTests/OfflineCompletionTests.swift').exists())
            with self.assertRaises(ValueError):
                n.prepare(root, 'offline')

    def test_independent_stages_do_not_copy_offline_sources(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ('baseline', 'airplay', 'romaji', 'widgets'):
                n.prepare(root, name)
            self.assertEqual(list(root.iterdir()), [])

    def test_owner_review_record_is_explicit_about_provenance(self):
        data = json.loads((n.ROOT / 'evidence/baseline-39ecff6.json').read_text())
        self.assertEqual(data['pipeline_sha'], '39ecff638c761f34c6b192dce58f895c67cff22b')
        self.assertEqual(data['kotlin_simulator_tests']['passed'], 7)
        self.assertTrue(data['physical_device_validated'])
        self.assertEqual(data['physical_device_validation']['device'], 'iPhone 17 Pro Max')
        self.assertFalse(data['physical_device_validation']['ios16_device_validated'])
        self.assertFalse(data['feature_prs_validated'])
        self.assertIsNone(data['artifact']['sha256'])


if __name__ == '__main__':
    unittest.main()
