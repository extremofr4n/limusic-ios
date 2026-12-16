#!/usr/bin/env python3
"""Expose short, sanitized failure lines when a runner log cannot be downloaded."""
import re
import sys
from pathlib import Path


log = Path(sys.argv[1])
if not log.is_file():
    sys.exit(0)

interesting = re.compile(
    r"error:|^e: |Execution failed|Could not (?:resolve|download)|No matching variant|"
    r"^> | exceeded \d+s|tests? (?:failed|completed)|BUILD FAILED|"
    r"^test_\w+ \(test_\w+_dsp\.|^Timeout \(0:00:30\)!|"
    r'^\s+File "[^"]+_dsp\.py", line', re.IGNORECASE
)
ansi = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")
urls = re.compile(r"https?://[^\s'\"<>]+")
secret = re.compile(r"(?i)\b(?:token|secret|password|authorization|cookie)\s*[:=].*")
rows = []
for line in log.read_text(errors="replace").splitlines():
    line = ansi.sub("", line)
    if interesting.search(line):
        safe = secret.sub("credential=[redacted]", urls.sub("[URL redacted]", line.strip()))
        if safe not in rows:
            rows.append(safe[:400])

for message in rows[-8:]:
    print("::error title=Intel validation diagnostic::" + message.replace("%", "%25"))
