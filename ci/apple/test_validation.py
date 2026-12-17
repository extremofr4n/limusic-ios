"""Linux-executable fixtures for CI evidence/selection barriers, not native test results."""
import contextlib
import io
import json
import os
import tempfile
import urllib.error
from unittest.mock import patch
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

    def test_intel_simulator_matches_selected_xcode_sdk(self):
        data = {"devices": {
            "com.apple.CoreSimulator.SimRuntime.iOS-26-0": [
                {"name": "iPhone 16", "udid": "older", "isAvailable": True}],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-5": [
                {"name": "iPhone 17", "udid": "matching", "isAvailable": True}],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-6": [
                {"name": "iPhone 17 Pro", "udid": "newer", "isAvailable": True}],
        }}
        self.assertEqual(v.simulator(data, "26.5"), "matching")
        with self.assertRaisesRegex(ValueError, "26.4"):
            v.simulator(data, "26.4")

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


class Reply(io.BytesIO):
    def __init__(self, runs=(), total=None, link=""):
        super().__init__(json.dumps({"workflow_runs": list(runs),
                                    "total_count": len(runs) if total is None else total}).encode())
        self.headers = {"Link": link}


class ApiGuardTests(unittest.TestCase):
    def setUp(self):
        self.environment = patch.dict(os.environ, {}, clear=True)
        self.environment.start()
        self.addCleanup(self.environment.stop)
        self.output = io.StringIO()
        self.capture = contextlib.redirect_stdout(self.output)
        self.capture.__enter__()
        self.addCleanup(self.capture.__exit__, None, None, None)

    def error(self, code, body="rate limit exceeded", headers=None):
        return urllib.error.HTTPError("https://api.github.com/fixture", code, "error", headers or {},
                                      io.BytesIO(body.encode()))

    def test_anonymous_uses_one_request_without_authorization(self):
        with patch.object(v.urllib.request, "urlopen", return_value=Reply()) as request:
            v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)
        self.assertIsNone(request.call_args.args[0].get_header("Authorization"))
        self.assertNotIn("status=", request.call_args.args[0].full_url)

    def test_secure_token_is_only_in_authorization_header(self):
        os.environ["LIMUSIC_GITHUB_READ_TOKEN"] = "fixture-token-not-a-credential"
        with patch.object(v.urllib.request, "urlopen", return_value=Reply()) as request:
            v.check_no_active("owner/repo")
        req = request.call_args.args[0]
        self.assertEqual(req.get_header("Authorization"), "Bearer fixture-token-not-a-credential")
        self.assertNotIn("fixture-token", req.full_url)
        self.assertNotIn("fixture-token", self.output.getvalue())
        self.assertIn("authenticated", self.output.getvalue())

    def test_primary_403_reports_reset_without_retry(self):
        error = self.error(403, headers={"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "1800000000"})
        with patch.object(v.urllib.request, "urlopen", side_effect=error) as request:
            with self.assertRaises(v.GuardError) as raised:
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)
        self.assertIn("quota reset:", str(raised.exception))
        self.assertIn("LIMUSIC_GITHUB_READ_TOKEN", str(raised.exception))
        self.assertIn("UNKNOWN", str(raised.exception))
        self.assertNotIn("No other active", self.output.getvalue())

    def test_secondary_403_honors_retry_after_without_sleeping(self):
        error = self.error(403, "secondary rate limit", {"Retry-After": "120"})
        with patch.object(v.urllib.request, "urlopen", side_effect=error) as request:
            with self.assertRaisesRegex(v.GuardError, "Retry-After: 120 seconds"):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)

    def test_retry_after_http_date_is_reported_without_waiting(self):
        error = self.error(429, "", {"Retry-After": "Wed, 21 Oct 2015 07:28:00 GMT"})
        with patch.object(v.urllib.request, "urlopen", side_effect=error) as request:
            with self.assertRaisesRegex(v.GuardError, "2015-10-21T07:28:00"):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)

    def test_malformed_secure_token_fails_before_network(self):
        os.environ["LIMUSIC_GITHUB_READ_TOKEN"] = "fixture\ninvalid"
        with patch.object(v.urllib.request, "urlopen") as request:
            with self.assertRaisesRegex(v.GuardError, "whitespace"):
                v.check_no_active("owner/repo")
        request.assert_not_called()

    def test_complete_paginated_listing_and_current_run_exemption(self):
        current = {"id": 2, "status": "in_progress", "path": ".github/workflows/ios-foundation.yml"}
        done = {"id": 1, "status": "completed", "path": ".github/workflows/ios-foundation.yml"}
        replies = [Reply([current], total=2, link='; rel="next"'), Reply([done], total=2)]
        with patch.object(v.urllib.request, "urlopen", side_effect=replies) as request:
            v.check_no_active("owner/repo", current_id="2")
        self.assertEqual(request.call_count, 2)
        self.assertIn("2 request(s)", self.output.getvalue())

    def test_429_is_rate_limit_even_without_body(self):
        with patch.object(v.urllib.request, "urlopen", side_effect=self.error(429, "")) as request:
            with self.assertRaisesRegex(v.GuardError, "Rate limited"):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)

    def test_authenticated_limit_never_falls_back_or_echoes_body(self):
        token = "fixture-token-not-a-credential"
        os.environ["LIMUSIC_GITHUB_READ_TOKEN"] = token
        error = self.error(403, "rate limit exceeded " + token)
        with patch.object(v.urllib.request, "urlopen", side_effect=error) as request:
            with self.assertRaises(v.GuardError) as raised:
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)
        self.assertIn("authenticated", str(raised.exception))
        self.assertNotIn(token, str(raised.exception) + self.output.getvalue())

    def test_invalid_token_forbidden_and_missing_repo_fail_without_fallback(self):
        os.environ["LIMUSIC_GITHUB_READ_TOKEN"] = "fixture-token-not-a-credential"
        for code in (401, 403, 404):
            with patch.object(v.urllib.request, "urlopen", side_effect=self.error(code, "denied")) as request:
                with self.assertRaises(v.GuardError) as raised:
                    v.check_no_active("owner/repo")
            self.assertIn("UNKNOWN", str(raised.exception))
            self.assertEqual(request.call_count, 1)

    def test_older_active_run_is_found_on_later_page(self):
        old = {"id": 1, "status": "queued", "path": ".github/workflows/ios-ipa.yml"}
        done = {"id": 2, "status": "completed", "path": ".github/workflows/ios-foundation.yml"}
        replies = [Reply([done], total=2, link='<https://api.github.com/unused>; rel="next"'), Reply([old], total=2)]
        with patch.object(v.urllib.request, "urlopen", side_effect=replies) as request:
            with self.assertRaisesRegex(v.GuardError, "already active"):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 2)
        self.assertIn("page=2", request.call_args.args[0].full_url)

    def test_no_requests_after_active_run_found(self):
        run = {"id": 1, "status": "in_progress", "path": ".github/workflows/ios-foundation.yml"}
        with patch.object(v.urllib.request, "urlopen", return_value=Reply([run], total=10, link='; rel="next"')) as request:
            with self.assertRaises(v.GuardError):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 1)

    def test_later_page_rate_limit_fails_closed(self):
        replies = [Reply(total=1, link='; rel="next"'), self.error(403)]
        with patch.object(v.urllib.request, "urlopen", side_effect=replies):
            with self.assertRaisesRegex(v.GuardError, "UNKNOWN"):
                v.check_no_active("owner/repo")
        self.assertNotIn("No other active", self.output.getvalue())

    def test_incomplete_listing_fails_closed(self):
        with patch.object(v.urllib.request, "urlopen", return_value=Reply(total=10)):
            with self.assertRaisesRegex(v.GuardError, "Incomplete"):
                v.check_no_active("owner/repo")

    def test_pagination_budget_is_bounded_and_fails_closed(self):
        replies = [Reply(total=1001, link='; rel="next"') for _ in range(10)]
        with patch.object(v.urllib.request, "urlopen", side_effect=replies) as request:
            with self.assertRaisesRegex(v.GuardError, "10-page"):
                v.check_no_active("owner/repo")
        self.assertEqual(request.call_count, 10)

    def test_unreachable_and_server_error_fail_without_retries(self):
        for error in (urllib.error.URLError("fixture timeout"), self.error(503, "unavailable")):
            with patch.object(v.urllib.request, "urlopen", side_effect=error) as request:
                with self.assertRaises(v.GuardError):
                    v.check_no_active("owner/repo")
            self.assertEqual(request.call_count, 1)

    def test_malformed_json_or_unknown_status_fail_closed(self):
        bad = Reply([{"id": 1, "status": "unexpected", "path": ".github/workflows/ios-ipa.yml"}])
        for reply in (bad, io.BytesIO(b"invalid json")):
            with patch.object(v.urllib.request, "urlopen", return_value=reply):
                with self.assertRaises(v.GuardError):
                    v.check_no_active("owner/repo")


if __name__ == "__main__":
    unittest.main()
