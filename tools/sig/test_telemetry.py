import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_telemetry as gate


class TelemetryTest(unittest.TestCase):
    def test_managed_launchers(self):
        gate.check(lambda path: (gate.ROOT / path).read_text(encoding='utf-8'))

    def test_regressions_block_build(self):
        for suffix, old, new in [
            ('RuntimeLauncher.java', 'DSH_TELEMETRY_DISABLED', 'OTHER'),
            ('RecoveryRuntime.java', 'DSH_TELEMETRY_DISABLED', 'OTHER'),
            ('dsha-runtime-env.sh', 'DSH_TELEMETRY_DISABLED=1', 'DSH_TELEMETRY_DISABLED='),
            ('recovery-profile.patch.yml', 'session-telemetry-otel', 'other'),
            ('package.json', gate.REVIEWED[0], 'future'),
            ('lock.json', gate.REVIEWED[1], 'future'),
        ]:
            def mutate(path):
                text = (gate.ROOT / path).read_text(encoding='utf-8')
                return text.replace(old, new) if path.endswith(suffix) else text

            with self.subTest(suffix=suffix), self.assertRaises(ValueError):
                gate.check(mutate)
