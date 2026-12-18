"""Packaging invariants for the experimental fork; no release signing identity is provisioned."""
import re
import struct
import unittest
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
