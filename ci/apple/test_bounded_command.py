"""Regression tests for the CI subprocess deadline."""
from pathlib import Path
import subprocess
import sys
import unittest

WRAPPER = Path(__file__).with_name('bounded_command.py')


class BoundedCommandTests(unittest.TestCase):
    def test_retains_normal_exit_status_and_both_streams(self):
        result = subprocess.run(
            [sys.executable, WRAPPER, '5', sys.executable, '-c',
             "import sys; print('one'); print('two', file=sys.stderr); sys.exit(7)"],
            capture_output=True, text=True, timeout=8,
        )
        self.assertEqual((result.returncode, result.stdout, result.stderr), (7, 'one\n', 'two\n'))

    def test_deadline_covers_pipes_left_open_by_a_child(self):
        result = subprocess.run(
            [sys.executable, WRAPPER, '1', sys.executable, '-c',
             "import subprocess, sys; subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(10)'])"],
            capture_output=True, text=True, timeout=5,
        )
        self.assertEqual(result.returncode, 124)
        self.assertIn('terminating its process group', result.stderr)

    def test_deadline_applies_if_process_closes_both_streams(self):
        result = subprocess.run(
            [sys.executable, WRAPPER, '1', sys.executable, '-c',
             'import os, time; os.close(1); os.close(2); time.sleep(10)'],
            capture_output=True, text=True, timeout=5,
        )
        self.assertEqual(result.returncode, 124)
