"""Packaging invariants for the experimental fork; no release signing identity is provisioned."""
import re
import struct
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def png_size(path):
    data = path.read_bytes()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise AssertionError(f'not a PNG: {path}')
    return struct.unpack('>II', data[16:24])


class ForkIdentity(unittest.TestCase):
    def test_debug_is_always_a_separate_application(self):
        script = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
        self.assertRegex(script, r"debug\s*\{\s*applicationIdSuffix '\.sig'\s+resValue 'string', 'app_name', 'SPIG-Harness'")
        self.assertRegex(script, r"if \(debugPackage\) \{[^}]+applicationIdSuffix '\.sig\.debug'", re.S)

    def test_no_official_release_variant_in_lab_fork(self):
        script = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
        self.assertIn("beforeVariants(selector().withBuildType('release')) { variant -> variant.enable = false }", script)

    def test_repository_points_to_spig_harness_fork(self):
        constants = (ROOT / 'app/src/main/java/com/deepseekharness/app/util/Constants.java').read_text(encoding='utf-8')
        self.assertIn('https://github.com/spigknot/SPIG-Harness', constants)
        self.assertNotIn('spigknot/SIG-DSHA', constants)

    def test_start_targets_dsh_and_about_names_the_app_in_every_locale(self):
        res = ROOT / 'app/src/main/res'
        for suffix in ('', '-en', '-pt', '-fr', '-b+zh+Hant', '-ja', '-ko', '-ru', '-ar', '-la'):
            with self.subTest(locale=suffix):
                strings = {s.get('name'): (s.text or '').strip('"')
                           for xml in (res / ('values' + suffix)).glob('*.xml')
                           for s in ET.parse(xml).findall('string')}
                self.assertRegex(strings['ui2_start'], r'\bDSH\b')
                self.assertIn('SPIG Harness', strings['ui2_about'])
                self.assertIn('DSH', strings['about_tagline'])
                self.assertNotIn('QQ', strings['about_community'])
                self.assertIn('SPIG Harness', strings['accessibility_service_label'])
                # Único rótulo que cita o upstream: ele abre, de propósito, o site externo do DSHA.
                strings.pop('ui2_community')
                for key, text in strings.items():
                    self.assertNotRegex(text, r'DSH-A-Su|(?<!/)\bDSHA\b(?!-data-)', key)
                if suffix == '-en':
                    self.assertEqual('Start DSH', strings['ui2_start'])
                    self.assertEqual('About SPIG Harness', strings['ui2_about'])

    def test_about_links_point_to_the_fork_not_upstream_support(self):
        ui = ROOT / 'app/src/main/java/com/deepseekharness/app/ui'
        for name in ('AboutDialog', 'AboutFragment', 'MainActivity', 'QuickActionsBubble'):
            source = (ui / (name + '.java')).read_text(encoding='utf-8')
            self.assertFalse(any(s in source for s in ('About DSHA', 'QQ_GROUP', 'mqqapi:')), name)
        layout = ET.parse(ROOT / 'app/src/main/res/layout/dialog_about.xml')
        ids = {view.get('{http://schemas.android.com/apk/res/android}id') for view in layout.iter()}
        self.assertIn('@+id/about_issues', ids)
        self.assertNotIn('@+id/about_qq', ids)
        audit = (ROOT / 'app/src/debug/java/com/deepseekharness/app/ui/LogPanelAudit.java').read_text(encoding='utf8')
        self.assertIn('R.id.about_issues', audit)
        self.assertIn('AboutDialog.ISSUES_URL.equals', audit)
        dialog = (ui / 'AboutDialog.java').read_text(encoding='utf-8')
        self.assertIn('Constants.REPOSITORY_URL', dialog)
        self.assertIn('GITHUB_URL + "/issues"', dialog)

    def test_launcher_uses_spig_adaptive_icon_and_keeps_upstream_icons(self):
        manifest = (ROOT / 'app/src/main/AndroidManifest.xml').read_text(encoding='utf-8')
        self.assertIn('android:icon="@mipmap/spig_ic_launcher"', manifest)
        self.assertIn('android:roundIcon="@mipmap/spig_ic_launcher_round"', manifest)
        resources = ROOT / 'app/src/main/res'
        for name in ('ic_launcher_v137', 'ic_launcher_round_v137'):
            self.assertTrue((resources / 'mipmap-anydpi-v26' / f'{name}.xml').is_file())
        for name in ('spig_ic_launcher', 'spig_ic_launcher_round'):
            adaptive = (resources / 'mipmap-anydpi-v26' / f'{name}.xml').read_text(encoding='utf-8')
            self.assertIn('@color/spig_launcher_background', adaptive)
            self.assertIn('@drawable/spig_launcher_foreground', adaptive)
        foreground = (resources / 'drawable/spig_launcher_foreground.xml').read_text(encoding='utf-8')
        self.assertIn('@drawable/spig_harness_brand', foreground)
        self.assertIn('android:inset="18%"', foreground)
        self.assertEqual(png_size(resources / 'drawable-nodpi/spig_harness_brand.png'), (1024, 1024))
        for density, size in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
            for name in ('spig_ic_launcher', 'spig_ic_launcher_round'):
                self.assertEqual(png_size(resources / f'mipmap-{density}' / f'{name}.png'), (size, size))


if __name__ == '__main__':
    unittest.main()
