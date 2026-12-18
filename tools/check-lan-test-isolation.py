#!/usr/bin/env python3
"""Static tripwire only: never import a runner or launch Java."""
from pathlib import Path
import ast
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
TEST = ROOT / 'app/src/test/java/com/deepseekharness/app'
FIXTURE = ROOT / 'tools/fixtures/lan-proxy-host/LanProxyHostTest.java'
QUARANTINE = 'LAN_UNSAFE_HOST_BIND'


def check():
    retry = TEST / 'LanRebindRetryTest.java'
    forbidden = re.compile(r'\b(?:LanProxyService|LanPortPolicy|LanNetworkState|currentDiscovery|'
                           r'ServerSocket|Socket|NetworkInterface|Thread|Executors|RobolectricTestRunner)\b'
                           r'|java\s*\.\s*(?:net|nio\.channels|lang\.reflect)\b')
    for line, text in enumerate(retry.read_text(encoding='utf-8').splitlines(), 1):
        if forbidden.search(text):
            yield f'{retry.name}:{line}: retry must not reach a live service, worker or socket'
            break
    # BindException is data, not a socket. Never let these contracts open a real endpoint.
    port = TEST / 'util/LanPortPolicyTest.java'
    for path in (port, TEST / 'util/LanBindingBatchTest.java'):
        src = path.read_text(encoding='utf-8').replace('import java.net.BindException;', '')
        src = re.sub(r'\bLanPortPolicy\s*\.\s*(?:preferred|reserved|SHARED_PORT|CURRENT_PORT)\b', '', src)
        if forbidden.search(src) or re.search(r'\b(?:bindEach|freeFixedPort|DatagramSocket|ServerSocketChannel)\b', src):
            yield f'{path.name}: only in-memory acquisitions and port numbers are permitted'
    quarantine = {TEST / 'HarnessServiceLanWaitingTest.java', TEST / 'LanListenerFailureTest.java',
                  FIXTURE}
    gradle = (ROOT / 'app/build.gradle').read_text(encoding='utf-8')
    for path in (retry, port):
        if f'**/{path.stem}*.class' not in gradle:
            yield f'{path.name}: stale compiled classes must remain excluded on the host'
    if 'dependsOn(verifyLanTestIsolation)' not in gradle:
        yield 'missing pre-worker isolation check'
    for path in sorted(quarantine):
        src = path.read_text(encoding='utf-8')
        header = src.split('class ' + path.stem, 1)[0]
        if not re.search(r'^@org\.junit\.Ignore\("' + QUARANTINE, header, re.MULTILINE):
            yield f'{path.name}: real listener fixture not quarantined'
        if path != FIXTURE and f'**/{path.stem}*.class' not in gradle:
            yield f'{path.name}: missing Gradle exclusion'
    runner = ast.parse((ROOT / 'tools/test-lan-proxy.py').read_text(encoding='utf-8'))
    main = next(n for n in runner.body if isinstance(n, ast.FunctionDef) and n.name == 'main')
    if not isinstance(main.body[0], ast.Raise) or QUARANTINE not in ast.dump(main.body[0]):
        yield 'standalone runner can launch the real proxy'
    for path in (ROOT / 'app/src/test/java').rglob('*.java'):
        if path in quarantine:
            continue
        src = path.read_text(encoding='utf-8')
        if re.search(r'\b(?:LanProxyService\s*(?:\.|::)\s*start|LanPortPolicy\s*(?:\.|::)\s*bindEach|'
                     r'ensureLanListening)\b|import\s+static\s+[\w.]+\.(?:LanProxyService|LanPortPolicy)\s*\.\s*\*', src):
            yield f'{path.name}: direct LAN start/bind outside quarantine'


if __name__ == '__main__':
    errors = list(check())
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        sys.exit(1)
    print('PASS: socket-free retry source and LAN quarantine (static only)')
