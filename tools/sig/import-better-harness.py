"""Import pinned @qoder-ai/better-harness npm contents as individual managed files."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import tarfile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'
PLUGIN = 'builtin-plugins/@qoder-ai/better-harness'
GUEST = 'root/dsha-better-harness'
# QoderAI/better-harness@c6240a808923630db9d6397ced789eab509f0f66 (0.7.0-alpha2); npm pack --ignore-scripts
ARCHIVE = '9c7ae3dfb1a965dbe8bb395f706ff4d939b48712f57274e92a86b990b9a5e23f'


def members(path, expected):
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError('NPM_ARCHIVE_DIGEST:' + path.name)
    with tarfile.open(path, 'r:gz') as tar:
        for entry in tar:
            name = entry.name
            if (not entry.isfile() or not re.fullmatch(r'package/[A-Za-z0-9_@+./-]+', name)
                    or any(part in ('', '.', '..', 'node_modules') for part in name.split('/'))):
                raise ValueError('NPM_ARCHIVE_MEMBER:' + name)
            yield name[8:], tar.extractfile(entry).read()


def payload(archive):
    for name, data in members(archive, ARCHIVE):
        yield PLUGIN + '/' + name, GUEST + '/' + name, data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path)
    parser.add_argument('--write', action='store_true', help='populate new paths only')
    args = parser.parse_args()
    rows = sorted(payload(args.archive))
    manifest = ASSETS / 'managed-runtime-inputs.json'
    data = json.loads(manifest.read_bytes())
    records = [dict(asset=asset, target=target, executable=False) for asset, target, _ in rows]
    if args.write:
        for asset, _, content in rows:
            path = ASSETS / asset
            if not path.resolve().is_relative_to(ASSETS.resolve()):
                raise ValueError('SPIG_DESTINATION:' + asset)
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open('xb') as stream:
                stream.write(content)
        data['installs'] += records
        manifest.write_bytes((json.dumps(data, ensure_ascii=False, indent=2) + '\n').encode())
    for asset, _, content in rows:
        if (ASSETS / asset).read_bytes() != content:
            raise ValueError('SPIG_CONTENT:' + asset)
    if records != [row for row in data['installs'] if row['target'].startswith(GUEST + '/')]:
        raise ValueError('SPIG_INSTALL_RECORDS')
    print('Verified', len(rows), 'managed files against pinned @qoder-ai/better-harness archive')


if __name__ == '__main__':
    main()
