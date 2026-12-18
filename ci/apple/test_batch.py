import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import run_batch as b


class BatchTests(unittest.TestCase):
    def test_separate_pins_outputs_and_no_packaging(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            with patch.object(b.subprocess, 'run') as command:
                b.run(root, root / 'results')
            calls = command.call_args_list
            builds = [c for c in calls if c.args[0][0] == 'bash']
            self.assertEqual(len(builds), 2)
            outputs = set()
            for call, name in zip(builds, b.ORDER):
                self.assertEqual(call.args[0][-2:], [name, 'false'])
                self.assertIn('native-' + name, call.args[0][2])
                outputs.add(call.kwargs['env']['LIMUSIC_NATIVE_OUTPUT'])
            self.assertEqual(len(outputs), 2)
            result = json.loads((root / 'results/batch-status.json').read_text())
            self.assertTrue(all(x['status'] == 'passed' for x in result['stages'].values()))

    def test_first_failure_preserves_failure_and_does_not_run_next_stage(self):
        def fail_build(command, **kwargs):
            if command[0] == 'bash':
                raise subprocess.CalledProcessError(7, command)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            with patch.object(b.subprocess, 'run', side_effect=fail_build):
                with self.assertRaises(subprocess.CalledProcessError):
                    b.run(root, root / 'results')
            result = json.loads((root / 'results/batch-status.json').read_text())
            self.assertEqual(result['stages']['airplay']['status'], 'failed')
            self.assertEqual(result['stages']['romaji']['status'], 'not_run')
            self.assertFalse((root / 'native-romaji').exists())


if __name__ == '__main__':
    unittest.main()
