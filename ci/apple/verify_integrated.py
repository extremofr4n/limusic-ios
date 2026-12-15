#!/usr/bin/env python3
"""Fail-closed, individual evidence from one integrated compile/test invocation."""
import json
from pathlib import Path
import shutil
import sys
import re
import xml.etree.ElementTree as ET
from native_stages import check_suites

ROOT=Path(__file__).resolve().parent


def verify(source, output):
    summary={}
    failed=[]
    for name,plan in json.loads((ROOT/'integrated-suites.json').read_text()).items():
        report=source/plan['report']
        destination=output/name
        destination.mkdir(exist_ok=True)
        if report.is_dir():
            shutil.copytree(report,destination/'kotlin-results',dirs_exist_ok=True)
        try:
            summary[name]=check_suites(report,plan['suites'])
        except (ValueError, OSError, ET.ParseError) as error:
            failed.append(name)
            summary[name]={'error':str(error)}
        (destination/'summary.json').write_text(json.dumps(summary[name],indent=2))
    (output/'kotlin-features.json').write_text(json.dumps(summary,indent=2))
    if failed:
        raise ValueError('Missing or failing native test results: '+', '.join(failed))


def source_policy(source):
    capabilities=(source/'composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect/PlatformCapabilities.ios.kt').read_text()
    for flag in ('downloads','storageStats','crossfade','equalizer'):
        if not re.search(r'actual val '+flag+r': Boolean = true',capabilities):
            raise ValueError('Integrated capability must be enabled: '+flag)
    project=(source/'iosApp/project.yml').read_text()
    if 'iOS: "16.0"' not in project or 'IntegratedNativeTests' not in project or 'LimusicWidget' not in project:
        raise ValueError('iOS16, native tests and widget extension are required')


if __name__=='__main__':
    try:
        if sys.argv[1]=='source': source_policy(Path(sys.argv[2]))
        else: verify(Path(sys.argv[2]),Path(sys.argv[3]))
    except (ValueError, KeyError) as error: sys.exit(str(error))
