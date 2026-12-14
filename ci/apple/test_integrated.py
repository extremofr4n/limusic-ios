import json
from pathlib import Path
import tempfile
import unittest
import verify_integrated as v
import swift_feature_results as s


class IntegratedTests(unittest.TestCase):
    def test_all_features_must_be_enabled(self):
        source=Path(__file__).resolve().parents[2]
        v.source_policy(source)
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder)
            path=root/'composeApp/src/iosMain/kotlin/com/simohypers/limusic/expect'
            path.mkdir(parents=True)
            (path/'PlatformCapabilities.ios.kt').write_text('actual val downloads: Boolean = false')
            with self.assertRaises(ValueError): v.source_policy(root)
    def test_required_native_swift_suites_cannot_be_substituted(self):
        for name,count in s.REQUIRED.items():
            summary={'passedTests':count,'failedTests':0,'skippedTests':0,'totalTestCount':count}
            self.assertEqual(s.verify(summary,name),summary)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,passedTests=0),name)
            with self.assertRaises(ValueError):
                s.verify(dict(summary,skippedTests=1),name)
    def test_integrated_common_suite_includes_offline_and_fade(self):
        plan=json.loads((v.ROOT/'integrated-suites.json').read_text())
        self.assertEqual(sum(plan['common']['suites'].values()),29)
        self.assertIn('IosOfflinePersistenceTest',plan['offline']['suites'])
        self.assertIn('AudioRoutePickerTest',plan['airplay']['suites'])
        self.assertIn('JapaneseNativeReadingTest',plan['romaji']['suites'])

if __name__=='__main__': unittest.main()
