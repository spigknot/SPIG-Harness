"""Fail closed if a managed launch loses the DSH session opt-out."""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAVA = 'app/src/main/java/com/deepseekharness/app/'
ASSETS = 'app/src/main/assets/'
# Recheck the opt-out patch and desktop-only product analytics before upgrading.
REVIEWED = ('0.3.0-rc.5', '0.2.2-rc.1')


def check(read):
    versions = (json.loads(read('tools/dsh-runtime/package.json'))['dependencies']['@deepseek-ai/dsh'],
                json.loads(read('tools/recovery-runtime/lock.json'))['dshVersion'])
    if versions != REVIEWED:
        raise ValueError('Revalidate DSH telemetry opt-out before updating runtimes')
    paths = {
        JAVA + 'runtime/RuntimeLauncher.java': (
            'builder.environment().putAll(spec.environment);',
            'builder.environment().put("DSH_TELEMETRY_DISABLED", "1");'),
        JAVA + 'recovery/RecoveryRuntime.java': (
            'env.clear();', 'env.put("DSH_TELEMETRY_DISABLED", "1");', 'return builder.start();'),
        ASSETS + 'dsha-runtime-env.sh': ('export DSH_TELEMETRY_DISABLED=1',),
        ASSETS + 'recovery-profile.patch.yml': ('- id: session-telemetry-otel\n  disabled: true',),
    }
    for path, markers in paths.items():
        source = read(path)
        if path.endswith('.yml'):
            if '\n' + markers[0] + '\n' not in '\n' + source + '\n':
                raise ValueError(path)
            continue
        lines = [line.strip() for line in source.splitlines()]
        if sum('DSH_TELEMETRY_DISABLED' in line for line in lines) != 1:
            raise ValueError(path)
        pos = 0
        for marker in markers:
            if marker not in lines[pos:]:
                raise ValueError(f'{path}: missing or misplaced {marker}')
            pos = lines.index(marker, pos) + 1


if __name__ == '__main__':
    check(lambda name: (ROOT / name).read_text(encoding='utf-8'))
    print('PASS managed DSH session telemetry opt-out')
