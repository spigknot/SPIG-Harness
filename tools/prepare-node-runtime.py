#!/usr/bin/env python3
"""Fetch the pinned Node.js linux-arm64 release and keep only its executable.

The Ubuntu base (identity 10) is shared byte-for-byte with the independent recovery
runtime, so a DSH that needs a newer Node 24.x gets a managed overlay of one file
instead of a new base. The output is a fixed build input: not committed, verified
against tools/node-runtime/lock.json on every build.
"""
import argparse
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import tarfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / 'tools/node-runtime/lock.json'
ASSETS = ROOT / 'app/src/main/assets'
ASSET = ASSETS / 'node-runtime.tar.gz'
LICENSE = ASSETS / 'licenses/node-LICENSE.txt'
TARGET = 'usr/local/bin/node'
DOWNLOAD_LIMIT = 96 * 1024 * 1024
BINARY_LIMIT = 160 * 1024 * 1024


def digest(data):
    return hashlib.sha256(data).hexdigest()


def load_lock(path=LOCK):
    lock = json.loads(Path(path).read_text(encoding='utf-8'))
    version = lock.get('version', '')
    if lock.get('schema') != 1 or lock.get('tool') != 'node' or not re.fullmatch(r'24\.\d+\.\d+', version):
        raise ValueError('NODE_RUNTIME_LOCK_SCHEMA')
    root = 'node-v%s-linux-arm64' % version
    if lock.get('url') != 'https://nodejs.org/dist/v%s/%s.tar.gz' % (version, root) \
            or lock.get('sourceMember') != root + '/bin/node' or lock.get('member') != 'bin/node':
        raise ValueError('NODE_RUNTIME_LOCK_SOURCE')
    for key in ('sourceSha256', 'sha256', 'binarySha256', 'licenseSha256'):
        if not re.fullmatch(r'[a-f0-9]{64}', lock.get(key, '')):
            raise ValueError('NODE_RUNTIME_LOCK_DIGEST:' + key)
    if type(lock.get('binaryBytes')) is not int or not 0 < lock['binaryBytes'] <= BINARY_LIMIT \
            or type(lock.get('bytes')) is not int or not 0 < lock['bytes'] <= DOWNLOAD_LIMIT:
        raise ValueError('NODE_RUNTIME_LOCK_BYTES')
    return lock


def check_binary(binary, lock):
    if len(binary) != lock['binaryBytes'] or digest(binary) != lock['binarySha256']:
        raise ValueError('NODE_RUNTIME_BINARY_DIGEST')
    # ELF64, little endian, EM_AARCH64.
    if binary[:6] != b'\x7fELF\x02\x01' or binary[18:20] != b'\xb7\x00':
        raise ValueError('NODE_RUNTIME_BINARY_PLATFORM')


def unpack(source, lock):
    if digest(source) != lock['sourceSha256']:
        raise ValueError('NODE_RUNTIME_SOURCE_DIGEST')
    with tarfile.open(fileobj=io.BytesIO(source), mode='r:gz') as archive:
        member = archive.getmember(lock['sourceMember'])
        if not member.isfile():
            raise ValueError('NODE_RUNTIME_MEMBER_TYPE')
        binary = archive.extractfile(member).read(BINARY_LIMIT + 1)
        text = archive.extractfile(lock['sourceMember'].split('/')[0] + '/LICENSE').read()
    check_binary(binary, lock)
    if digest(text) != lock['licenseSha256']:
        raise ValueError('NODE_RUNTIME_LICENSE_DIGEST')
    return binary, text


def pack(binary):
    output = io.BytesIO()
    with gzip.GzipFile(fileobj=output, mode='wb', filename='', mtime=0, compresslevel=9) as compressed:
        with tarfile.open(fileobj=compressed, mode='w|', format=tarfile.USTAR_FORMAT) as archive:
            item = tarfile.TarInfo('bin/node')
            item.size, item.mode = len(binary), 0o755
            archive.addfile(item, io.BytesIO(binary))
    return output.getvalue()


def verify(root=ROOT):
    """Bind the asset, its license and the managed install row to one lock."""
    root = Path(root)
    lock = load_lock(root / 'tools/node-runtime/lock.json')
    assets = root / 'app/src/main/assets'
    asset = assets / 'node-runtime.tar.gz'
    if not asset.is_file():
        raise ValueError('NODE_RUNTIME_ASSET_MISSING: run tools/prepare-node-runtime.py')
    data = asset.read_bytes()
    if len(data) != lock['bytes'] or digest(data) != lock['sha256']:
        raise ValueError('NODE_RUNTIME_ASSET_DIGEST')
    if digest((assets / 'licenses/node-LICENSE.txt').read_bytes()) != lock['licenseSha256']:
        raise ValueError('NODE_RUNTIME_LICENSE_DIGEST')
    rows = [row for row in json.loads((assets / 'managed-runtime-inputs.json').read_text(encoding='utf-8'))['installs']
            if row.get('asset') == asset.name or row.get('target') == TARGET]
    if rows != [dict(asset=asset.name, target=TARGET, executable=True,
                     extract=dict(member=lock['member'], sha256=lock['binarySha256']))]:
        raise ValueError('NODE_RUNTIME_MANAGED_INSTALL')
    return lock


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='verify the restored asset without the network')
    parser.add_argument('--source', type=Path, help='already downloaded official archive')
    args = parser.parse_args()
    if not args.check:
        lock = load_lock()
        if args.source:
            source = args.source.read_bytes()
        else:
            with urllib.request.urlopen(lock['url'], timeout=300) as stream:
                source = stream.read(DOWNLOAD_LIMIT + 1)
        binary, text = unpack(source, lock)
        ASSET.write_bytes(pack(binary))
        LICENSE.write_bytes(text)
        print('packed', ASSET.stat().st_size, digest(ASSET.read_bytes()))
    lock = verify()
    with tarfile.open(ASSET, 'r:gz') as archive:
        names = archive.getnames()
        if names != ['bin/node']:
            raise ValueError('NODE_RUNTIME_ARCHIVE_MEMBERS')
        check_binary(archive.extractfile('bin/node').read(BINARY_LIMIT + 1), lock)
    print('PASS Node', lock['version'], 'linux-arm64 managed overlay')


if __name__ == '__main__':
    main()
