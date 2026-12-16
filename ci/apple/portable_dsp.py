#!/usr/bin/env python3
"""Run the portable DSP suite with a Python stack snapshot if progress stalls."""
import faulthandler
from pathlib import Path
import unittest


if __name__ == "__main__":
    tests = Path(__file__).resolve().parents[2] / "scripts" / "tests"
    faulthandler.dump_traceback_later(30)
    try:
        unittest.main(
            module=None,
            argv=["unittest", "discover", "-v", "-s", str(tests), "-p", "test_*_dsp.py"],
        )
    finally:
        faulthandler.cancel_dump_traceback_later()
