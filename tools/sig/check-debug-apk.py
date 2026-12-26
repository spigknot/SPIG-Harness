"""Verify a SPIG-Harness debug APK, including identity, providers, signature and offline payloads.

Usage: python tools/sig/check-debug-apk.py app.apk path/to/android-sdk/build-tools/36.0.0
Run only on the finished, signed artifact, not an intermediate manifest.
"""
import hashlib
import json
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path


def check(apk, build_tools, parallel=False):
    package = 'dsh.android.client.sig.debug' if parallel else 'dsh.android.client.sig'
    win = os.name == 'nt'
    aapt = str(build_tools / ('aapt.exe' if win else 'aapt'))
    signer = str(build_tools / ('apksigner.bat' if win else 'apksigner'))
    def output(*args):
        return subprocess.run(args, check=True, capture_output=True, text=True,
                              encoding='utf-8', errors='replace').stdout
    info = output(aapt, 'dump', 'badging', str(apk))
    if not re.search(r"^package: name='" + re.escape(package) + "'", info, re.M):
        raise ValueError('Expected package ' + package)
    if "application-label:'SPIG-Harness'" not in info or 'application-debuggable' not in info:
        raise ValueError('Not the labeled SPIG-Harness debug variant')
    manifest = output(aapt, 'dump', 'xmltree', str(apk), 'AndroidManifest.xml')
    for authority in ('documents', 'shizuku', 'updates'):
        if f'"{package}.{authority}"' not in manifest:
            raise ValueError(f'Provider identity mismatch: {authority}')
    output(signer, 'verify', '--verbose', str(apk))
    with zipfile.ZipFile(apk) as archive:
        for name in ('assets/offline-rootfs.bin', 'assets/dsh-runtime.bin', 'assets/ubuntu-tools.bin'):
            if archive.getinfo(name).file_size < 1:
                raise ValueError('Missing offline payload: ' + name)
        descriptor = json.loads(archive.read('assets/runtime-descriptor.json'))
        registry = json.loads(archive.read('assets/builtin-plugins.json'))
        if [item['name'] for item in registry['plugins'] if not item['internal']] != [
                'spig-dsh-toolkit', '@qoder-ai/better-harness']:
            raise ValueError('Unexpected optional plugins')
        if descriptor['dshVersion'] != '0.2.2-rc.5' or '-dsh0.2.2-rc.5' not in info:
            raise ValueError('DSH generation mismatch')
        actual = {name[7:] for name in archive.namelist()
                  if name.startswith(('assets/builtin-plugins/', 'assets/spig-deps/'))}
        expected = {name for name in descriptor['inputs'] if name.startswith(
            ('builtin-plugins/spig-dsh-toolkit/', 'builtin-plugins/@qoder-ai/better-harness/', 'spig-deps/undici/'))}
        if (actual != expected
                or 'builtin-plugins/spig-dsh-toolkit/subagent-presets.patch.yml' not in actual
                or 'builtin-plugins/@qoder-ai/better-harness/.dsh-plugin/cordis.patch.yml' not in actual):
            raise ValueError('Plugin payload mismatch: ' + str(sorted(actual ^ expected)[:10]))
        for name in expected | {'builtin-plugins.json', 'managed-runtime-inputs.json', 'dsh-runtime.bin',
                                'managed-package-proofs.json', 'app-integration/index.js'}:
            with archive.open('assets/' + name) as source:
                digest = hashlib.sha256()
                for block in iter(lambda: source.read(1048576), b''):
                    digest.update(block)
            if digest.hexdigest() != descriptor['inputs'][name]:
                raise ValueError('APK payload digest mismatch: ' + name)
        print('PASS:', package, 'signature, providers, DSH', descriptor['dshVersion'],
              'and', len(actual), 'toolkit/dependency files')


if __name__ == '__main__':
    if sys.argv[3:] not in ([], ['--parallel']):
        raise SystemExit('Usage: check-debug-apk.py APK BUILD_TOOLS [--parallel]')
    check(Path(sys.argv[1]).resolve(strict=True), Path(sys.argv[2]).resolve(strict=True),
          parallel=sys.argv[3:] == ['--parallel'])
