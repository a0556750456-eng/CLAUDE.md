import unittest

from read_app_version import read_version


class ReadAppVersionTest(unittest.TestCase):
    def test_reads_literal_version_and_code(self):
        self.assertEqual(
            ("1.1.3", "32"),
            read_version('defaultConfig {\\n    versionCode = 32\\n    versionName = "1.1.3"\\n}\\n'),
        )

    def test_reads_manul_config_defaults(self):
        self.assertEqual(
            ("1.4.1", "2200"),
            read_version(
                'defaultConfig {\\n'
                '    versionCode = manulConfigValue("manulVersionCode", "2200").toInt()\\n'
                '    versionName = manulConfigValue("manulVersionName", "1.4.1")\\n'
                '}\\n'
            ),
        )

    def test_rejects_missing_duplicate_or_unsafe_versions(self):
        for text in (
            'versionCode = 32\\n',
            'versionCode = 32\\nversionName = "1.1.3"\\nversionName = "1.1.4"\\n',
            'versionCode = 32\\nversionName = projectVersion\\n',
            'versionCode = 32\\nversionCode = 33\\nversionName = "1.1.3"\\n',
            'versionCode = 0\\nversionName = "1.1.3"\\n',
            'versionCode = 32\\nversionName = "1.1.3\\nother=value"\\n',
        ):
            with self.subTest(text=text), self.assertRaises(ValueError):
                read_version(text)


if __name__ == "__main__":
    unittest.main()
