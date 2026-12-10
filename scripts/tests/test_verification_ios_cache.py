import importlib.util
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location('ios_cache', ROOT / 'scripts/ios-ci-cache.py')
CACHE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CACHE)


class CacheCompatibilityTest(unittest.TestCase):
    def test_every_gradle_invocation_inherits_the_same_native_home_without_cli_flags(self):
        with tempfile.TemporaryDirectory(prefix='naviamp cache ') as directory:
            root = Path(directory)
            gradle_home, konan_home = CACHE.configure_homes(root)
            self.assertEqual(root / 'gradle', gradle_home)
            self.assertEqual('konan.data.dir=' + str(konan_home) + '\n',
                             (gradle_home / 'gradle.properties').read_text())
            self.assertFalse((gradle_home / 'caches/gradle.properties').exists())

    def key(self, root=ROOT, architecture='arm64', xcode='Xcode 27.2\nBuild 27B52',
            simulator_sdk='24A1', device_sdk='24A1'):
        return CACHE.compatibility(root, architecture, xcode, simulator_sdk, device_sdk)[1]

    def test_cache_population_skips_the_same_booted_simulator_tests_as_verify(self):
        import re
        workflow = (ROOT / '.github/workflows/verify.yml').read_text()
        verify = set(re.findall(r'-x (:\S+:iosSimulatorArm64Test)', workflow))
        cache = {task for flag, task in zip(CACHE.BOOTED_SIMULATOR_TEST_EXCLUSIONS[::2],
                                            CACHE.BOOTED_SIMULATOR_TEST_EXCLUSIONS[1::2])}
        self.assertEqual(verify, cache)
        for task in cache - {':platforms:ios:iosSimulatorArm64Test'}:
            self.assertIn(task.replace('iosSimulatorArm64Test', 'linkDebugTestIosSimulatorArm64'),
                          CACHE.BOOTED_SIMULATOR_TEST_BINARIES)

    def test_each_native_abi_input_invalidates_the_entire_restore_prefix(self):
        baseline = self.key()
        for argument, value in [('architecture', 'x86_64'), ('xcode', 'Xcode 27.3\nBuild 27C1'),
                                ('simulator_sdk', '24B1'), ('device_sdk', '24B1')]:
            with self.subTest(argument=argument):
                self.assertNotEqual(baseline, self.key(**{argument: value}))

    def test_compiler_and_wrapper_changes_cannot_restore_previous_compiled_outputs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / 'gradle/wrapper').mkdir(parents=True)
            versions = root / 'gradle/libs.versions.toml'
            wrapper = root / 'gradle/wrapper/gradle-wrapper.properties'
            versions.write_text('[versions]\nkotlin = "2.3.21"\n')
            wrapper.write_text('distributionUrl=gradle-9.3.zip\n')
            baseline = self.key(root)
            versions.write_text('[versions]\nkotlin = "2.4.0"\n')
            self.assertNotEqual(baseline, self.key(root))
            versions.write_text('[versions]\nkotlin = "2.3.21"\n')
            wrapper.write_text('distributionUrl=gradle-9.4.zip\n')
            self.assertNotEqual(baseline, self.key(root))

    MAIN = 'refs/heads/main'
    NEW = ['naviamp-ios-v1-abc-gradle-new', 'naviamp-ios-v1-abc-konan-new']

    def entry(self, key, created, ref=MAIN):
        return dict(id=hash(key + created + ref), key=key, ref=ref, created_at=created, size_in_bytes=1)

    def test_pruning_removes_only_older_main_generations_of_the_ios_family(self):
        entries = [
            self.entry(self.NEW[0], '2026-11-30T01:03:33Z'),
            self.entry(self.NEW[1], '2026-11-30T01:03:55Z'),
            self.entry('naviamp-ios-v1-abc-gradle-old', '2026-11-29T20:53:48Z'),
            self.entry('naviamp-ios-v1-old-konan-older', '2026-11-28T20:53:48Z'),
            self.entry('naviamp-ios-v1-abc-gradle-later', '2026-11-30T02:00:00Z'),
            self.entry('naviamp-ios-v1-abc-gradle-pr', '2026-11-29T00:00:00Z', ref='refs/pull/1/merge'),
            self.entry('naviamp-tvos-native-v1-abc', '2026-11-29T00:00:00Z'),
            self.entry('gradle-dependencies-v2-abc', '2026-11-29T00:00:00Z'),
        ]
        stale = {entry['key'] for entry in CACHE.superseded(entries, self.NEW, self.MAIN)}
        self.assertEqual({'naviamp-ios-v1-abc-gradle-old', 'naviamp-ios-v1-old-konan-older'}, stale)

    def test_pruning_deletes_nothing_unless_both_new_entries_were_saved(self):
        entries = [self.entry(self.NEW[0], '2026-11-30T01:03:33Z'),
                   self.entry('naviamp-ios-v1-abc-gradle-old', '2026-11-29T20:53:48Z'),
                   self.entry(self.NEW[1], '2026-11-30T01:03:55Z', ref='refs/heads/other')]
        self.assertEqual([], CACHE.superseded(entries, self.NEW, self.MAIN))

    def test_population_prunes_only_after_a_trusted_main_populate_run(self):
        workflow = (ROOT / '.github/workflows/ios-cache.yml').read_text()
        job = workflow.split('\n  prune:\n', 1)[1].split('\n\n  ', 1)[0]
        self.assertIn('needs: populate', job)
        self.assertIn("needs.populate.result == 'success'", job)
        self.assertIn("(inputs.mode || 'populate') == 'populate'", job)
        self.assertIn('actions: write', job)
        self.assertIn('--keep "$GRADLE_KEY" --keep "$KONAN_KEY"', job)

    def test_task_evidence_distinguishes_cache_hits_execution_and_skips(self):
        text = '> Task :compile FROM-CACHE\n> Task :test\n> Task :test\n> Task :empty NO-SOURCE\n> Task :same UP-TO-DATE\n'
        self.assertEqual({'FROM-CACHE': 1, 'EXECUTED': 1, 'NO-SOURCE': 1, 'UP-TO-DATE': 1},
                         CACHE.outcomes(text))


if __name__ == '__main__':
    unittest.main()
