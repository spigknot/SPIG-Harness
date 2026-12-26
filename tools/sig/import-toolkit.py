"""Import pinned npm contents as individual managed files. No scripts or dependency resolution."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'
PLUGIN = 'builtin-plugins/spig-dsh-toolkit'
GUEST = 'root/dsha-spig-dsh-toolkit'
# spig-dsh-toolkit 2.5.0-rc.1（DSH 0.3.0-rc.5）：基于 9c3f9fc 的本地 feat/dsh-0.3，
# 暂存树 f245c6705f18a369798c870c3707b974c27d266d（未提交），npm pack --ignore-scripts。
TOOLKIT = '6aef5f77d1dfe5f9f0b02a31b513c69214a4870ea7b939c008529b6c1359e264'
# Exact dependency of the subscriptions component, not DSH's undici@8.
UNDICI = '2bf5b1c41724614729cb383f22c64506b6665869d385de862752c33763fcce1b'
SAFE_PART = re.compile(r'[A-Za-z0-9_@+.-]+')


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


def selected_undici(name):
    return name in ('package.json', 'index.js', 'index-fetch.js', 'LICENSE') or (
        name.startswith('lib/') and not name.endswith('.gitkeep'))


def payload(toolkit, undici):
    for name, data in members(toolkit, TOOLKIT):
        yield PLUGIN + '/' + name, GUEST + '/' + name, data
    for name, data in members(undici, UNDICI):
        if selected_undici(name):
            yield ('spig-deps/undici/' + name,
                   GUEST + '/node_modules/undici/' + name, data)


def target_of(asset):
    """返回本导入会生成的运行时目标；非精确受管资产返回 None。"""
    if asset.startswith(PLUGIN + '/'):
        name = asset[len(PLUGIN) + 1:]
        if any(part in ('', '.', '..', 'node_modules') for part in name.split('/')):
            return None
        return GUEST + '/' + name
    if asset.startswith('spig-deps/undici/'):
        name = asset[len('spig-deps/undici/'):]
        if selected_undici(name):
            return GUEST + '/node_modules/undici/' + name
    return None


def safe_relative(path):
    """只接受清单内的受管相对路径，拒绝点段、空段和可疑字符。"""
    parts = path.split('/') if isinstance(path, str) else []
    return bool(parts) and all(
        part not in ('', '.', '..') and SAFE_PART.fullmatch(part) for part in parts)


def owns(row):
    """判断清单行是否属于本导入；GUEST 内的伪造路径必须拒绝。"""
    if not isinstance(row, dict):
        raise ValueError('SPIG_REPLACE_OWNERSHIP:' + repr(row))
    asset, target = row.get('asset'), row.get('target')
    if not isinstance(target, str) or not (target == GUEST or target.startswith(GUEST + '/')):
        return False
    if not isinstance(asset, str) or not safe_relative(asset) or not safe_relative(target):
        raise ValueError('SPIG_REPLACE_OWNERSHIP:' + str(asset))
    if target_of(asset) != target:
        raise ValueError('SPIG_REPLACE_OWNERSHIP:' + str(asset))
    return True


def asset_path(asset):
    """把受管资产定位到 ASSETS 内，禁止符号链接和路径逃逸。"""
    if not safe_relative(asset):
        raise ValueError('SPIG_DESTINATION:' + str(asset))
    current = ASSETS
    parts = asset.split('/')
    for index, part in enumerate(parts):
        current = current / part
        if current.is_symlink():
            raise ValueError('SPIG_LINK:' + asset)
        if index < len(parts) - 1 and current.exists() and not current.is_dir():
            raise ValueError('SPIG_DESTINATION:' + asset)
    path = ASSETS / asset
    if not path.resolve().is_relative_to(ASSETS.resolve()):
        raise ValueError('SPIG_DESTINATION:' + asset)
    return path


def ensure_parent(path, created):
    """创建缺少的父目录，并记录本次新建的目录供回滚清理。"""
    missing = []
    parent = path.parent
    while not parent.exists():
        missing.append(parent)
        parent = parent.parent
    for directory in reversed(missing):
        directory.mkdir()
        created.append(directory)


def write_asset(asset, content, previous):
    """发布一个已校验资产；旧受管文件先写临时文件再原子替换。"""
    path = asset_path(asset)
    if not previous:
        with path.open('xb') as stream:
            stream.write(content)
        return
    mode = path.stat().st_mode & 0o777
    fd, name = tempfile.mkstemp(prefix='.spig-', dir=path.parent)
    try:
        with os.fdopen(fd, 'wb') as stream:
            stream.write(content)
        os.chmod(name, mode)
        os.replace(name, path)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def write_manifest(content):
    """清单也使用同目录临时文件和原子替换，避免留下半截 JSON。"""
    manifest = ASSETS / 'managed-runtime-inputs.json'
    fd, name = tempfile.mkstemp(prefix='.spig-', dir=ASSETS)
    try:
        with os.fdopen(fd, 'wb') as stream:
            stream.write(content)
        os.replace(name, manifest)
    finally:
        if os.path.exists(name):
            os.unlink(name)


def verify(rows, data):
    for asset, _, content in rows:
        if (ASSETS / asset).read_bytes() != content:
            raise ValueError('SPIG_CONTENT:' + asset)
    records = [dict(asset=asset, target=target, executable=False) for asset, target, _ in rows]
    if records != [row for row in data['installs'] if row['target'].startswith(GUEST + '/')]:
        raise ValueError('SPIG_INSTALL_RECORDS')


def restore(originals, added, manifest_before, created):
    """发布失败时恢复旧资产、旧清单并移除本次新增文件。"""
    for asset in added:
        path = ASSETS / asset
        if path.exists() or path.is_symlink():
            path.unlink()
    for asset, content in originals.items():
        path = ASSETS / asset
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)
    (ASSETS / 'managed-runtime-inputs.json').write_bytes(manifest_before)
    for directory in reversed(created):
        try:
            directory.rmdir()
        except OSError:
            pass


def publish(rows, new_data, originals, manifest_before):
    """先写资产再原子替换清单；任何写入或校验失败都回滚到旧状态。"""
    added = [asset for asset, _, _ in rows if asset not in originals]
    current = {asset for asset, _, _ in rows}
    created = []
    manifest_after = (json.dumps(new_data, ensure_ascii=False, indent=2) + '\n').encode()
    try:
        for asset, _, content in rows:
            path = ASSETS / asset
            ensure_parent(path, created)
            write_asset(asset, content, asset in originals)
        for asset in originals:
            if asset not in current:
                asset_path(asset).unlink()
        write_manifest(manifest_after)
        verify(rows, new_data)
    except BaseException:
        restore(originals, added, manifest_before, created)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('toolkit', type=Path)
    parser.add_argument('undici', type=Path)
    parser.add_argument('--write', action='store_true', help='populate new paths only')
    parser.add_argument('--replace', action='store_true', help='with --write: drop the previous import first')
    args = parser.parse_args()
    if args.replace and not args.write:
        parser.error('--replace requires --write')
    rows = sorted(payload(args.toolkit, args.undici))
    seen = set()
    for asset, target, _ in rows:
        if asset in seen or target in seen:
            raise ValueError('SPIG_CONFLICT:' + asset)
        seen.add(asset)
        seen.add(target)
    records = [dict(asset=asset, target=target, executable=False) for asset, target, _ in rows]
    manifest = ASSETS / 'managed-runtime-inputs.json'
    manifest_before = manifest.read_bytes()
    data = json.loads(manifest_before)
    installs = data['installs']
    owned = [index for index, row in enumerate(installs) if owns(row)] if args.replace else []
    if args.write:
        owned_set = set(owned)
        owned_assets = {installs[index]['asset'] for index in owned}
        owned_targets = {installs[index]['target'] for index in owned}
        if len(owned_assets) != len(owned) or len(owned_targets) != len(owned):
            raise ValueError('SPIG_CONFLICT: duplicate managed manifest row')
        if not args.replace:
            for row in installs:
                target = row.get('target') if isinstance(row, dict) else None
                if isinstance(target, str) and (target == GUEST or target.startswith(GUEST + '/')):
                    raise ValueError('SPIG_CONFLICT: --write requires --replace')
        others = [row for index, row in enumerate(installs) if index not in owned_set]
        occupied_assets = {row['asset'] for row in others
                           if isinstance(row, dict) and isinstance(row.get('asset'), str)}
        occupied_targets = {row['target'] for row in others
                            if isinstance(row, dict) and isinstance(row.get('target'), str)}
        shared = owned_assets & occupied_assets
        if shared:
            raise ValueError('SPIG_CONFLICT:' + sorted(shared)[0])
        for asset, target, _ in rows:
            if asset in occupied_assets or target in occupied_targets:
                raise ValueError('SPIG_CONFLICT:' + asset)
        # 先完整校验旧受管文件并读取备份，确认清单仍由本导入管理。
        originals = {}
        for index in owned:
            asset = installs[index]['asset']
            path = asset_path(asset)
            if not path.is_file():
                raise ValueError('SPIG_REPLACE_OWNERSHIP:' + asset)
            originals[asset] = path.read_bytes()
        # 再校验新目标：只允许覆盖本次替换的旧受管文件，其他已存在内容视为冲突。
        for asset, _, _ in rows:
            path = asset_path(asset)
            if asset in originals:
                if not path.is_file():
                    raise ValueError('SPIG_REPLACE_OWNERSHIP:' + asset)
            elif path.exists() or path.is_symlink():
                raise ValueError('SPIG_DESTINATION:' + asset)
        position = owned[0] if owned else len(installs)
        new_data = dict(data)
        new_data['installs'] = [row for index, row in enumerate(installs) if index not in owned_set]
        new_data['installs'][position:position] = records
        publish(rows, new_data, originals, manifest_before)
        data = new_data
    else:
        verify(rows, data)
    print('Verified', len(rows), 'managed files against both pinned npm archives')


if __name__ == '__main__':
    main()
