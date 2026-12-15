#!/usr/bin/env python3
"""Time-box an Apple diagnostic or XCTest command and its subprocesses."""
import os
import signal
import subprocess
import sys


def run(seconds, command):
    with subprocess.Popen(command, start_new_session=True) as process:
        try:
            status = process.wait(timeout=seconds)
            return status if status >= 0 else 128 - status
        except subprocess.TimeoutExpired:
            print(f"{command[0]} exceeded {seconds}s; terminating its process group", file=sys.stderr)
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            process.wait()
            return 124


if __name__ == "__main__":
    sys.exit(run(int(sys.argv[1]), sys.argv[2:]))
