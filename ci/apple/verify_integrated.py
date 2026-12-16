#!/usr/bin/env python3
"""Fail-closed, individual evidence from one integrated compile/test invocation."""
import json
from pathlib import Path
import plistlib
import shutil
import struct
import sys
import re
import xml.etree.ElementTree as ET
from validation import kotlin_results

ROOT=Path(__file__).resolve().parent


def check_suites(folder, expected):
    result = kotlin_results(folder)
    if result["skipped"]:
        raise ValueError("Skipped native tests are not accepted")
    counts = dict.fromkeys(expected, 0)
    for file in Path(folder).glob("TEST-*.xml"):
        root = ET.parse(file).getroot()
        for case in root.iter("testcase"):
            if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
                raise ValueError("Native testcase was skipped or failed")
            name = case.get("classname", root.get("name", ""))
            for suite in expected:
                if re.search(r"(?:^|[.$/])" + re.escape(suite) + r"(?:$|\[)", name):
                    counts[suite] += 1
    if counts != expected:
        raise ValueError(f"Native suite counts differ: {counts}; expected {expected}")
    return dict(result, required_suites=counts)


def verify(source, output, test_task="iosSimulatorArm64Test", required=None):
    summary={}
    failed=[]
    for name,plan in json.loads((ROOT/'integrated-suites.json').read_text()).items():
        if required is not None and name not in required:
            continue
        report=source/Path(plan['report']).with_name(test_task)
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
    for flag in ('downloads', 'storageStats', 'crossfade', 'equalizer', 'volumeNormalization'):
        if not re.search(r'actual val '+flag+r': Boolean = true',capabilities):
            raise ValueError('Integrated capability must be enabled: '+flag)
    project=(source/'iosApp/project.yml').read_text()
    if 'iOS: "16.0"' not in project or 'IntegratedNativeTests' not in project or 'LimusicWidget' not in project:
        raise ValueError('iOS16, native tests and widget extension are required')
    ios = source / 'iosApp'
    app_info = plistlib.loads((ios / 'Limusic/Info.plist').read_bytes())
    if app_info.get('NSSupportsLiveActivities') is not True:
        raise ValueError('The app must declare support for Live Activities')
    verify_app_modes(app_info)
    for product in ('Limusic', 'LimusicWidget'):
        entitlements = plistlib.loads((ios / f'{product}.entitlements').read_bytes())
        if entitlements.get('com.apple.security.application-groups') != ['group.com.simohypers.limusic']:
            raise ValueError(f'{product} must use the shared LiMusic App Group')
    widget_info = plistlib.loads((ios / 'LimusicWidget/Info.plist').read_bytes())
    verify_widget_extension(widget_info)


def verify_app_modes(info):
    if 'audio' not in info.get('UIBackgroundModes', []):
        raise ValueError('Background audio mode is missing from Info.plist')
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


def verify_device_executable(path):
    """The device build explicitly requests a single arm64 slice."""
    header = struct.Struct('<8I')
    load_command = struct.Struct('<2I')
    build_version = struct.Struct('<6I')
    with path.open('rb') as binary:
        raw = binary.read(header.size)
        if len(raw) != header.size:
            raise ValueError(f'{path}: missing Mach-O header')
        magic, cpu, subtype, filetype, count, size, _, _ = header.unpack(raw)
        # MH_MAGIC_64, CPU_TYPE_ARM64, non-arm64e subtype, MH_EXECUTE.
        if magic != 0xFEEDFACF or cpu != 0x0100000C or (subtype & 0xFFFFFF) not in (0, 1) or filetype != 2:
            raise ValueError(f'{path}: expected a single arm64 Mach-O executable')
        if size > path.stat().st_size - header.size or count > size // load_command.size:
            raise ValueError(f'{path}: invalid Mach-O load command table')
        offset = 0
        deployment = []
        for _ in range(count):
            binary.seek(header.size + offset)
            raw = binary.read(load_command.size)
            if len(raw) != load_command.size:
                raise ValueError(f'{path}: truncated Mach-O load command')
            command, length = load_command.unpack(raw)
            if length < load_command.size or offset + length > size:
                raise ValueError(f'{path}: invalid Mach-O load command size')
            if command == 0x32:  # LC_BUILD_VERSION
                binary.seek(header.size + offset)
                raw = binary.read(build_version.size)
                if length < build_version.size or len(raw) != build_version.size:
                    raise ValueError(f'{path}: truncated Mach-O build version')
                _, _, platform, minos, _, _ = build_version.unpack(raw)
                deployment.append((platform, minos))
            offset += length
    if offset != size or deployment != [(2, 16 << 16)]:
        raise ValueError(f'{path}: expected the iOS device platform and minimum OS 16.0, got {deployment}')


def verify_device_app(app):
    verify_app(app)
    for bundle, executable in ((app, 'Limusic'), (app / 'PlugIns/LimusicWidget.appex', 'LimusicWidget')):
        if (bundle / 'embedded.mobileprovision').exists():
            raise ValueError(f'{bundle}: unexpected embedded provisioning profile')
        for split_binary in (f'{executable}.debug.dylib', '__preview.dylib'):
            if (bundle / split_binary).exists():
                raise ValueError(f'{bundle}: unexpected separate development binary {split_binary}')
        verify_device_executable(bundle / executable)


if __name__=='__main__':
    try:
        if sys.argv[1]=='source': source_policy(Path(sys.argv[2]))
        elif sys.argv[1]=='widget-plist': verify_widget_plist(Path(sys.argv[2]))
        elif sys.argv[1]=='app': verify_app(Path(sys.argv[2]))
        elif sys.argv[1]=='device': verify_device_app(Path(sys.argv[2]))
        elif sys.argv[1]=='x64-results': verify(Path(sys.argv[2]), Path(sys.argv[3]), 'iosX64Test', {'common', 'lastfm'})
        else: verify(Path(sys.argv[2]), Path(sys.argv[3]))
    except (ValueError, KeyError, OSError, plistlib.InvalidFileException) as error: sys.exit(str(error))
