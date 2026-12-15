#!/usr/bin/env python3
"""Fail-closed, individual evidence from one integrated compile/test invocation."""
import json
from pathlib import Path
import plistlib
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
    ios = source / 'iosApp'
    app_info = plistlib.loads((ios / 'Limusic/Info.plist').read_bytes())
    verify_app_modes(app_info)
    for product in ('Limusic', 'LimusicWidget'):
        entitlements = plistlib.loads((ios / f'{product}.entitlements').read_bytes())
        if entitlements.get('com.apple.security.application-groups') != ['group.com.simohypers.limusic']:
            raise ValueError(f'{product} must use the shared LiMusic App Group')
    widget_info = plistlib.loads((ios / 'LimusicWidget/Info.plist').read_bytes())
    verify_widget_extension(widget_info)


def verify_app_modes(info):
    if 'audio' not in info.get('UIBackgroundModes', []):
        raise ValueError('Background audio entitlement declaration is missing from Info.plist')
    if not any('limusic' in entry.get('CFBundleURLSchemes', []) for entry in info.get('CFBundleURLTypes', [])):
        raise ValueError('Limusic deep-link scheme is missing from Info.plist')


def verify_widget_extension(info):
    if info.get('NSExtension', {}).get('NSExtensionPointIdentifier') != 'com.apple.widgetkit-extension':
        raise ValueError('Expected a WidgetKit extension')


def verify_widget_plist(path):
    with path.open('rb') as file:
        info = plistlib.load(file)
    name = info.get('CFBundleName')
    if not isinstance(name, str) or not name.strip() or '$(' in name or '${' in name:
        raise ValueError(f'{path}: widget CFBundleName must be a non-empty, resolved string')
    verify_widget_extension(info)


def verify_app(app):
    widget = app / 'PlugIns/LimusicWidget.appex'
    records = [
        (app, 'Limusic', 'com.simohypers.limusic', 'APPL'),
        (widget, 'LimusicWidget', 'com.simohypers.limusic.widget', 'XPC!'),
    ]
    versions = []
    for bundle, executable, identifier, kind in records:
        info = plistlib.loads((bundle / 'Info.plist').read_bytes())
        expected = {
            'CFBundleExecutable': executable,
            'CFBundleIdentifier': identifier,
            'CFBundlePackageType': kind,
            'MinimumOSVersion': '16.0',
        }
        for key, value in expected.items():
            if info.get(key) != value:
                raise ValueError(f'{bundle}: {key} must equal {value}')
        if not (bundle / executable).is_file() or not (bundle / executable).stat().st_mode & 0o111:
            raise ValueError(f'{bundle}: missing executable {executable}')
        versions.append((info.get('CFBundleShortVersionString'), info.get('CFBundleVersion')))
    if versions[0] != versions[1] or not all(isinstance(value, str) and value for value in versions[0]):
        raise ValueError('The app and widget must have matching marketing and build versions')
    verify_app_modes(plistlib.loads((app / 'Info.plist').read_bytes()))
    verify_widget_plist(widget / 'Info.plist')


if __name__=='__main__':
    try:
        if sys.argv[1]=='source': source_policy(Path(sys.argv[2]))
        elif sys.argv[1]=='widget-plist': verify_widget_plist(Path(sys.argv[2]))
        elif sys.argv[1]=='app': verify_app(Path(sys.argv[2]))
        else: verify(Path(sys.argv[2]),Path(sys.argv[3]))
    except (ValueError, KeyError, OSError, plistlib.InvalidFileException) as error: sys.exit(str(error))
