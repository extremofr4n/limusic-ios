#!/usr/bin/env python3
"""One build-for-testing; each named suite runs without rebuilding and has its own xcresult."""
import json
from pathlib import Path
import re
import sys
from validation import swift_results
REQUIRED={
    'NativeIntegrationTests':2,
    'OfflineCompletionTests':1,
    'AudioCapabilityTests':1,
    'EqualizerDSPTests':1,
    'AudioRenderingPreflightTests':1,
    'EqualizerTests':1,
    'CrossfadeTests':3,
    'WidgetPublisherTests':1,
}


def verify(summary, name):
    swift_results(summary, REQUIRED[name])
    if summary.get('skippedTests',0) or summary['passedTests']!=summary['totalTestCount']:
        raise ValueError('Native Swift suite must have no failed, missing or skipped tests: '+name)
    return summary


def confirm_host_audio_blocker(summary, output, exit_code):
    """Require independent playback failure or hang with CoreAudio startup evidence."""
    expected = {"passedTests": 0, "failedTests": 1, "skippedTests": 0, "totalTestCount": 1}
    log = (output / "test.log").read_text(errors="replace")
    if exit_code == 124 and not summary:
        stages = re.findall(r"LiMusic preflight stage=(\w+) started", log)
        stage = stages[-1] if stages else None
        if stage not in {"session_activation", "plain_player"} or f"preflight stage={stage} passed" in log:
            raise ValueError("Audio preflight timed out outside session activation or plain AVPlayer playback")
    elif exit_code == 65 and all(summary.get(name) == count for name, count in expected.items()):
        failure = re.search(r"preflight stage=(session_activation|plain_player) failed", log)
        if failure is None:
            raise ValueError("Audio preflight did not report a session activation or plain AVPlayer failure")
        stage = failure[1]
    else:
        raise ValueError("The audio preflight result does not confirm a host playback blocker")
    logs = "\n".join((output / name).read_text(errors="replace") for name in (
        "test.log", "host-coreaudio.log", "simulator-coreaudio.log",
    ))
    hal_timeout = re.search(
        r"HALC_ProxyIOContext[^\n]*(?:\b268451843\b|\b268435460\b|\b0x10004003\b|\b0x10000004\b)",
        logs, re.IGNORECASE,
    )
    if hal_timeout is None:
        raise ValueError("No matching HALC CoreAudio startup timeout was captured")
    return stage


if __name__=='__main__':
    try:
        if sys.argv[1]=='plan':
            lines=[]
            for name in REQUIRED:
                bundle='LimusicWidgetTests' if name=='WidgetPublisherTests' else 'IntegratedNativeTests'
                lines.append(f'{bundle} {name}')
            Path(sys.argv[2]).write_text('\n'.join(lines)+'\n')
        elif sys.argv[1] == "confirm-host-blocker":
            output = Path(sys.argv[2])
            exit_code = int(sys.argv[3])
            raw_summary = (output / "summary.json").read_text().strip()
            summary = {} if exit_code == 124 and not raw_summary else json.loads(raw_summary)
            print(confirm_host_audio_blocker(summary, output, exit_code))
        else:
            verify(json.loads(Path(sys.argv[3]).read_text()),sys.argv[2])
    except (ValueError, KeyError, OSError) as error: sys.exit(str(error))
