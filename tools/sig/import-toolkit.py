"""Import pinned npm contents as individual managed files. No scripts or dependency resolution."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import tarfile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'
PLUGIN = 'builtin-plugins/spig-dsh-toolkit'
GUEST = 'root/dsha-spig-dsh-toolkit'
# spig-dsh-toolkit@f6084cbaeebf0d3490b2a16e9768194a0152bf8c; npm pack --ignore-scripts
TOOLKIT = '3acc06e25ef45cf442d2aa9833c466224a1979d18910ff65d83973bc4778f3f2'
# Exact dependency of the subscriptions component, not DSH's undici@8.
UNDICI = '2bf5b1c41724614729cb383f22c64506b6665869d385de862752c33763fcce1b'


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


def payload(toolkit, undici):
    for name, data in members(toolkit, TOOLKIT):
        yield PLUGIN + '/' + name, GUEST + '/' + name, data
    for name, data in members(undici, UNDICI):
        if name in ('package.json', 'index.js', 'index-fetch.js', 'LICENSE') or (
                name.startswith('lib/') and not name.endswith('.gitkeep')):
            yield ('spig-deps/undici/' + name,
                   GUEST + '/node_modules/undici/' + name, data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('toolkit', type=Path)
    parser.add_argument('undici', type=Path)
    parser.add_argument('--write', action='store_true', help='populate new paths only')
    args = parser.parse_args()
    rows = sorted(payload(args.toolkit, args.undici))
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
    print('Verified', len(rows), 'managed files against both pinned npm archives')


if __name__ == '__main__':
    main()
