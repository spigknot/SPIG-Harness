"""Verify a SPIG-Harness debug APK, including identity, providers, signature and offline payloads.

Usage: python tools/sig/check-debug-apk.py app.apk path/to/android-sdk/build-tools/36.0.0
Run only on the finished, signed artifact, not an intermediate manifest.
"""
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path


def check(apk, build_tools):
    win = os.name == 'nt'
    aapt = str(build_tools / ('aapt.exe' if win else 'aapt'))
    signer = str(build_tools / ('apksigner.bat' if win else 'apksigner'))
    def output(*args):
        return subprocess.run(args, check=True, capture_output=True, text=True,
                              encoding='utf-8', errors='replace').stdout
    info = output(aapt, 'dump', 'badging', str(apk))
    if not re.search(r"^package: name='dsh\.android\.client\.sig'", info, re.M):
        raise ValueError('Expected the isolated default SIG package')
    if "application-label:'SPIG-Harness'" not in info or 'application-debuggable' not in info:
        raise ValueError('Not the labeled SPIG-Harness debug variant')
    manifest = output(aapt, 'dump', 'xmltree', str(apk), 'AndroidManifest.xml')
    for authority in ('documents', 'shizuku', 'updates'):
        if f'"dsh.android.client.sig.{authority}"' not in manifest:
            raise ValueError(f'Provider identity mismatch: {authority}')
    output(signer, 'verify', '--verbose', str(apk))
    with zipfile.ZipFile(apk) as archive:
        for name in ('assets/offline-rootfs.bin', 'assets/dsh-runtime.bin', 'assets/ubuntu-tools.bin'):
            if archive.getinfo(name).file_size < 1:
                raise ValueError('Missing offline payload: ' + name)
    print('PASS: SPIG-Harness debug identity, label, providers, APK signature, offline payload presence')


if __name__ == '__main__':
    check(Path(sys.argv[1]).resolve(strict=True), Path(sys.argv[2]).resolve(strict=True))
