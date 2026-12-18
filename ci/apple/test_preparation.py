"""Shell control-flow fixtures using fake tools; these do not execute Apple tools or builds."""
from pathlib import Path
import subprocess
import tempfile
import unittest

APPLE = Path(__file__).resolve().parent


class PreparationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.bin = self.folder / 'bin'
        self.bin.mkdir()
        self.environment = {
            'PATH': str(self.bin) + ':/usr/bin:/bin',
            'SDK_MARKER': str(self.folder / 'sdk-was-called'),
        }
        self.tool('uname', 'if [ "$1" = -s ]; then echo Darwin; else echo arm64; fi')
        self.tool('java', 'echo \'openjdk version "21.0.1"\' >&2')
        self.tool('xcodebuild', 'echo "Xcode 26.0.1"')
        self.tool('xcrun', 'echo /fixture/swiftc')
        for tool in ('python3', 'zip', 'unzip', 'shasum', 'ditto'):
            self.tool(tool, ':')
        self.tool('xcodegen', 'echo "Version: fixture"')
        self.tool('sdkmanager', 'touch "$SDK_MARKER"; exit 99')

    def tool(self, name, body):
        file = self.bin / name
        file.write_text('#!/bin/bash\nset -eu\n' + body + '\n')
        file.chmod(0o755)

    def prepare(self):
        return subprocess.run(['/bin/bash', str(APPLE / 'prepare-tools.sh')],
                              env=self.environment, text=True, capture_output=True)

    def test_no_android_environment_or_sdkmanager_needed(self):
        result = self.prepare()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('no Android SDK packages', result.stdout)
        self.assertFalse(Path(self.environment['SDK_MARKER']).exists())

    def test_existing_or_missing_android_home_is_not_a_platform_install_request(self):
        for sdk in (self.folder / 'existing-sdk', self.folder / 'nonexistent-sdk'):
            if sdk.name == 'existing-sdk':
                sdk.mkdir()
            self.environment['ANDROID_HOME'] = str(sdk)
            self.environment['ANDROID_SDK_ROOT'] = str(sdk)
            result = self.prepare()
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertFalse(Path(self.environment['SDK_MARKER']).exists())
            self.assertFalse((sdk / 'platforms').exists())

    def test_does_not_rewrite_provider_sdk_environment_files(self):
        for name in ('CM_ENV', 'GITHUB_ENV'):
            file = self.folder / name
            file.write_text('fixture=preserve\n')
            self.environment[name] = str(file)
        self.assertEqual(self.prepare().returncode, 0)
        for name in ('CM_ENV', 'GITHUB_ENV'):
            self.assertEqual(Path(self.environment[name]).read_text(), 'fixture=preserve\n')

    def test_java_21_requirement_is_preserved(self):
        self.tool('java', 'echo \'openjdk version "17.0.1"\' >&2')
        result = self.prepare()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('JDK 21 required', result.stderr)

    def test_missing_apple_tool_remains_a_failure(self):
        self.tool('xcrun', 'exit 1')
        self.assertNotEqual(self.prepare().returncode, 0)

    def test_missing_simulator_sdk_fails_before_installing_tools(self):
        (self.bin / 'xcodegen').unlink()
        self.tool('xcrun', 'if [ "$1" = --sdk ] && [ "$2" = iphonesimulator ]; then exit 1; fi')
        self.tool('brew', 'touch "$SDK_MARKER"')
        self.assertNotEqual(self.prepare().returncode, 0)
        self.assertFalse(Path(self.environment['SDK_MARKER']).exists())

    def test_xcodegen_installed_only_when_missing_without_brew_auto_update(self):
        (self.bin / 'xcodegen').unlink()
        self.tool('brew', '''test "$1" = install
test "$2" = xcodegen
test "$HOMEBREW_NO_AUTO_UPDATE" = 1
printf '#!/bin/bash\\necho fixture\\n' > "$(dirname "$0")/xcodegen"
chmod +x "$(dirname "$0")/xcodegen"''')
        result = self.prepare()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(Path(self.environment['SDK_MARKER']).exists())

    def test_download_policy_preserves_options_and_reaches_child_process(self):
        for previous in ('', '-Dfixture=keep', '-Dorg.gradle.project.android.builder.sdkDownload=true'):
            env = dict(self.environment, GRADLE_OPTS=previous)
            result = subprocess.run(['/bin/bash', '-c',
                                     'source "$1"; /bin/bash -c \'printf "%s" "$GRADLE_OPTS"\'',
                                     'fixture', str(APPLE / 'ios-gradle-env.sh')],
                                    env=env, text=True, capture_output=True, check=True)
            self.assertEqual(result.stdout, (previous + ' ' if previous else '') +
                             '-Dorg.gradle.project.android.builder.sdkDownload=false')


if __name__ == '__main__':
    unittest.main()
