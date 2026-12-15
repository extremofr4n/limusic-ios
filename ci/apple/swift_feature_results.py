#!/usr/bin/env python3
"""One build-for-testing; each named suite runs without rebuilding and has its own xcresult."""
import json
from pathlib import Path
import sys
from validation import swift_results
REQUIRED={
    'NativeIntegrationTests':2,
    'OfflineCompletionTests':1,
    'AudioCapabilityTests':1,
    'EqualizerDSPTests':1,
    'AudioRenderingPreflightTests':1,
    'EqualizerTests':1,
    'CrossfadeTests':2,
    'WidgetPublisherTests':1,
}


def verify(summary, name):
    swift_results(summary, REQUIRED[name])
    if summary.get('skippedTests',0) or summary['passedTests']!=summary['totalTestCount']:
        raise ValueError('Native Swift suite must have no failed, missing or skipped tests: '+name)
    return summary


if __name__=='__main__':
    try:
        if sys.argv[1]=='plan':
            lines=[]
            for name in REQUIRED:
                bundle='LimusicWidgetTests' if name=='WidgetPublisherTests' else 'IntegratedNativeTests'
                lines.append(f'{bundle} {name}')
            Path(sys.argv[2]).write_text('\n'.join(lines)+'\n')
        else:
            verify(json.loads(Path(sys.argv[3]).read_text()),sys.argv[2])
    except (ValueError, KeyError) as error: sys.exit(str(error))
