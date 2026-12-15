#!/usr/bin/env python3
"""Time-box an Apple command and the inherited pipes its descendants can hold."""
import os
import selectors
import signal
import subprocess
import sys
import time


def terminate_group(process):
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass
    try:
        process.wait(timeout=2)
    except subprocess.TimeoutExpired:
        pass


def run(seconds, command):
    deadline = time.monotonic() + seconds
    process = subprocess.Popen(
        command, start_new_session=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
    )
    try:
        with selectors.DefaultSelector() as streams:
            streams.register(process.stdout, selectors.EVENT_READ, sys.stdout.buffer)
            streams.register(process.stderr, selectors.EVENT_READ, sys.stderr.buffer)
            while streams.get_map():
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise subprocess.TimeoutExpired(command, seconds)
                for key, _ in streams.select(remaining):
                    chunk = os.read(key.fd, 65536)
                    if chunk:
                        key.data.write(chunk)
                        key.data.flush()
                    else:
                        streams.unregister(key.fileobj)
            status = process.wait(timeout=max(0, deadline - time.monotonic()))
        return status if status >= 0 else 128 - status
    except subprocess.TimeoutExpired:
        print(f"{command[0]} exceeded {seconds}s; terminating its process group", file=sys.stderr)
        terminate_group(process)
        return 124
    except BaseException:
        terminate_group(process)
        raise
    finally:
        process.stdout.close()
        process.stderr.close()


if __name__ == "__main__":
    sys.exit(run(int(sys.argv[1]), sys.argv[2:]))
