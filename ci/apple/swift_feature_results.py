#!/usr/bin/env python3
"""Verify that each named XCTest suite executed in its own result bundle."""
import json
from pathlib import Path
import sys

PREFLIGHT = 'AudioRenderingPreflightTests'
RENDERING = {'EqualizerTests', 'CrossfadeTests'}
REQUIRED = {
    'NativeIntegrationTests': 4,
    'OfflineCompletionTests': 1,
    'AudioCapabilityTests': 1,
    'EqualizerDSPTests': 1,
    'EqualizerTests': 1,
    'CrossfadeTests': 5,
    'WidgetPublisherTests': 3,
}


def verify(summary, name):
    count = 1 if name == PREFLIGHT else REQUIRED[name]
    expected = dict(passedTests=count, totalTestCount=count, failedTests=0, skippedTests=0, expectedFailures=0)
    if (summary.get('result') != 'Passed'
            or any(type(summary.get(key)) is not int or summary[key] != value for key, value in expected.items())):
        raise ValueError(f'{name} must execute {count} passing tests with no failures or skips')
    return summary


def main():
    command, suite_or_mode, path = sys.argv[1:]
    if command == 'plan':
        if suite_or_mode not in {'full', 'development'}:
            raise ValueError(f'Unknown test plan: {suite_or_mode}')
        lines = []
        for name in REQUIRED:
            if suite_or_mode == 'development' and name in RENDERING:
                continue
            bundle = 'LimusicWidgetTests' if name == 'WidgetPublisherTests' else 'IntegratedNativeTests'
            lines.append(f'{bundle} {name}')
        Path(path).write_text('\n'.join(lines) + '\n')
    elif command == 'check':
        verify(json.loads(Path(path).read_text()), suite_or_mode)
    else:
        raise ValueError(f'Unknown command: {command}')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, KeyError, TypeError, OSError) as error:
        sys.exit(str(error))
