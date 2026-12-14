"""Linux-executable fixtures for CI evidence/selection barriers, not native test results."""
import tempfile
from pathlib import Path
import unittest
import validation as v


class EvidenceTests(unittest.TestCase):
    def test_existing_baseline_attempt_blocks_even_on_other_branch(self):
        run = {"id": 49398773857, "status": "queued", "path": ".github/workflows/ios-foundation.yml"}
        self.assertEqual(v.active_runs([run], "999"), [run])

    def test_current_run_is_excluded(self):
        run = {"id": 123, "status": "in_progress", "path": ".github/workflows/ios-foundation.yml"}
        self.assertEqual(v.active_runs([run], "123"), [])

    def test_completed_failures_and_unrelated_runs_do_not_block(self):
        self.assertEqual(v.active_runs([
            {"id": 1, "status": "completed", "path": ".github/workflows/ios-foundation.yml"},
            {"id": 2, "status": "in_progress", "path": ".github/workflows/pr-gate.yml"},
        ]), [])

    def test_waiting_ipa_also_blocks(self):
        run = {"id": 1, "status": "waiting", "path": ".github/workflows/ios-ipa.yml"}
        self.assertEqual(v.active_runs([run]), [run])

    def test_selects_available_newest_ios_not_lexical_or_tvos(self):
        def device(name, udid, available=True):
            return {"name": name, "udid": udid, "isAvailable": available}
        self.assertEqual(v.simulator({"devices": {
            "com.apple.CoreSimulator.SimRuntime.iOS-18-5": [device("iPhone 16", "older")],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-0": [device("iPhone 17", "newest")],
            "com.apple.CoreSimulator.SimRuntime.iOS-27-0": [device("iPhone 18", "unavailable", False)],
            "com.apple.CoreSimulator.SimRuntime.tvOS-27-0": [device("iPhone invalid", "tv")],
        }}), "newest")

    def test_missing_or_pre_ios16_simulator_fails(self):
        for data in ({"devices": {}}, {"devices": {"com.apple.CoreSimulator.SimRuntime.iOS-15-0": [
            {"name": "iPhone", "udid": "old", "isAvailable": True}]}}):
            with self.assertRaises(ValueError):
                v.simulator(data)

    def test_missing_kotlin_results_fail(self):
        with tempfile.TemporaryDirectory() as folder, self.assertRaises(ValueError):
            v.kotlin_results(folder)

    def test_zero_skipped_or_failed_kotlin_results_fail(self):
        for attributes in ('tests="0"', 'tests="2" skipped="2"', 'tests="2" failures="1"',
                           'tests="2" errors="1"'):
            with tempfile.TemporaryDirectory() as folder:
                Path(folder, "TEST-sample.xml").write_text(f"<testsuite {attributes}/>")
                with self.assertRaises(ValueError):
                    v.kotlin_results(folder)

    def test_actual_kotlin_counts_aggregate(self):
        with tempfile.TemporaryDirectory() as folder:
            Path(folder, "TEST-a.xml").write_text('<testsuite tests="3" skipped="1"/>')
            Path(folder, "TEST-b.xml").write_text('<testsuite tests="4"/>')
            self.assertEqual(v.kotlin_results(folder), {"total": 7, "skipped": 1, "failures": 0})

    def test_swift_zero_failures_or_missing_evidence_are_rejected(self):
        for data in ({"passedTests": 0, "failedTests": 0, "totalTestCount": 0},
                     {"passedTests": 2, "failedTests": 1, "totalTestCount": 3},
                     {"passedTests": 2}, {}):
            with self.assertRaises((ValueError, KeyError)):
                v.swift_results(data)

    def test_widget_stage_requires_extra_passing_native_fixture(self):
        data = {"passedTests": 2, "failedTests": 0, "totalTestCount": 2}
        self.assertEqual(v.swift_results(data), data)
        with self.assertRaises(ValueError):
            v.swift_results(data, minimum=3)
        data = {"passedTests": 3, "failedTests": 0, "totalTestCount": 3}
        self.assertEqual(v.swift_results(data, minimum=3), data)


if __name__ == "__main__":
    unittest.main()
