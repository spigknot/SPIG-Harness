"""导入器的离线文件系统测试；只在临时合成树内读写，不打开套接字。"""
import hashlib
import importlib.util
import io
import json
import os
import sys
import tarfile
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parent / 'import-toolkit.py'
_SPEC = importlib.util.spec_from_file_location('import_toolkit', SCRIPT)
import_toolkit = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(import_toolkit)

PLUGIN = 'builtin-plugins/spig-dsh-toolkit'
GUEST = 'root/dsha-spig-dsh-toolkit'

TOOLKIT_FILES = {
    'package.json': b'{"name":"spig-dsh-toolkit","version":"2.5.0-rc.1"}\n',
    'src/a.js': b'export const a = 1;\n',
    'README.md': b'# toolkit\n',
}
UNDICI_FILES = {
    'package.json': b'{"name":"undici","version":"7.30.2"}\n',
    'lib/client.js': b'export const client = 1;\n',
    'README.md': b'ignored\n',
    'lib/.gitkeep': b'',
}
OLD_TOOLKIT = {name: b'old:' + data for name, data in TOOLKIT_FILES.items()}
OLD_UNDICI = {name: b'old:' + data for name, data in UNDICI_FILES.items()}


def record(asset, target):
    return {'asset': asset, 'target': target, 'executable': False}


def rows_for(toolkit_files, undici_files):
    rows = [(PLUGIN + '/' + name, GUEST + '/' + name, data) for name, data in toolkit_files.items()]
    for name, data in undici_files.items():
        if name in ('package.json', 'index.js', 'index-fetch.js', 'LICENSE') or (
                name.startswith('lib/') and not name.endswith('.gitkeep')):
            rows.append(('spig-deps/undici/' + name, GUEST + '/node_modules/undici/' + name, data))
    return sorted(rows)


def make_archive(path, entries):
    with tarfile.open(path, 'w:gz') as tar:
        for name, data in entries:
            info = tarfile.TarInfo('package/' + name)
            info.size = len(data)
            info.mode = 0o644
            info.mtime = 0
            tar.addfile(info, io.BytesIO(data))


class ImportToolkitTest(unittest.TestCase):
    def setUp(self):
        self._saved = {name: getattr(import_toolkit, name) for name in ('ASSETS', 'TOOLKIT', 'UNDICI')}
        self.addCleanup(self._restore)
        self.temp = tempfile.TemporaryDirectory(prefix='spig-import-toolkit-')
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.assets = self.root / 'assets'
        self.assets.mkdir()
        self.manifest = self.assets / 'managed-runtime-inputs.json'
        self.toolkit = self.root / 'toolkit.tgz'
        self.undici = self.root / 'undici.tgz'
        import_toolkit.ASSETS = self.assets
        self.build_archives()

    def _restore(self):
        for name, value in self._saved.items():
            setattr(import_toolkit, name, value)

    def build_archives(self, toolkit=None, undici=None, toolkit_entries=None, undici_entries=None):
        toolkit = TOOLKIT_FILES if toolkit is None else toolkit
        undici = UNDICI_FILES if undici is None else undici
        make_archive(self.toolkit, sorted(toolkit.items()) if toolkit_entries is None else toolkit_entries)
        make_archive(self.undici, sorted(undici.items()) if undici_entries is None else undici_entries)
        import_toolkit.TOOLKIT = hashlib.sha256(self.toolkit.read_bytes()).hexdigest()
        import_toolkit.UNDICI = hashlib.sha256(self.undici.read_bytes()).hexdigest()

    def run_import(self, *flags):
        out, err = io.StringIO(), io.StringIO()
        argv = ['import-toolkit.py', str(self.toolkit), str(self.undici), *flags]
        with mock.patch.object(sys, 'argv', argv), redirect_stdout(out), redirect_stderr(err):
            import_toolkit.main()
        return out.getvalue()

    def write_file(self, asset, data):
        path = self.assets / asset
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def write_manifest(self, installs, **extra):
        data = {'purpose': 'synthetic', 'installs': installs, **extra}
        self.manifest.write_bytes((json.dumps(data, ensure_ascii=False, indent=2) + '\n').encode())

    def seed_rows(self, rows):
        for asset, _, content in rows:
            self.write_file(asset, content)

    def project_state(self):
        """记录 assets 下的普通文件与符号链接，供前后逐字节比较。"""
        state = {}
        for path in sorted(self.assets.rglob('*')):
            rel = path.relative_to(self.assets).as_posix()
            if path.is_symlink():
                state[rel] = ('link', os.readlink(path))
            elif path.is_file():
                state[rel] = ('file', path.read_bytes())
        return state

    def test_replace_publishes_new_files_and_preserves_order(self):
        old_rows = sorted(rows_for(OLD_TOOLKIT, OLD_UNDICI) + [
            (PLUGIN + '/src/stale.js', GUEST + '/src/stale.js', b'stale')])
        before = [record('other/before.txt', 'root/other/before.txt')]
        after = [record('other/after.txt', 'root/other/after.txt')]
        self.write_manifest(before + [record(a, t) for a, t, _ in old_rows] + after)
        self.seed_rows(old_rows)
        self.write_file('other/before.txt', b'before')
        self.write_file('other/after.txt', b'after')
        new_rows = rows_for(TOOLKIT_FILES, UNDICI_FILES)
        output = self.run_import('--write', '--replace')
        self.assertIn('Verified 5 managed files', output)
        for asset, _, content in new_rows:
            self.assertEqual(content, (self.assets / asset).read_bytes())
        self.assertFalse((self.assets / (PLUGIN + '/src/stale.js')).exists())
        expected = before + [record(a, t) for a, t, _ in new_rows] + after
        data = json.loads(self.manifest.read_bytes())
        self.assertEqual(expected, data['installs'])
        self.assertEqual('synthetic', data['purpose'])
        self.assertEqual(b'before', (self.assets / 'other/before.txt').read_bytes())
        self.assertEqual(b'after', (self.assets / 'other/after.txt').read_bytes())
        self.assertEqual([], list(self.assets.rglob('.spig-*')))

    def test_replace_requires_write(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaises(SystemExit) as caught:
            self.run_import('--replace')
        self.assertNotEqual(0, caught.exception.code)
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_manifest_target_traversal_is_rejected_before_any_delete(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        escape = PLUGIN + '/escape.txt'
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(escape, GUEST + '/../escape.txt')])
        self.seed_rows(old_rows)
        self.write_file(escape, b'escape')
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_asset_traversal_does_not_delete_outside_file(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        outside = self.root / 'outside.txt'
        outside.write_bytes(b'outside')
        escaped = PLUGIN + '/../../../outside.txt'
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(escaped, GUEST + '/../../../outside.txt')])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(b'outside', outside.read_bytes())
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_target_outside_exact_mapping_is_rejected(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        misplaced = PLUGIN + '/misplaced.txt'
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(misplaced, GUEST + '/node_modules/undici/misplaced.txt')])
        self.seed_rows(old_rows)
        self.write_file(misplaced, b'misplaced')
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_target_equal_to_guest_root_is_rejected(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(PLUGIN + '/root.txt', GUEST)])
        self.seed_rows(old_rows)
        self.write_file(PLUGIN + '/root.txt', b'root')
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_plugin_node_modules_alias_is_rejected(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        forged = PLUGIN + '/node_modules/undici/forged.js'
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(forged, GUEST + '/node_modules/undici/forged.js')])
        self.seed_rows(old_rows)
        self.write_file(forged, b'forged')
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_prefix_lookalike_rows_are_not_owned_or_deleted(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        lookalike = record(PLUGIN + '-other/README.md', GUEST + '-other/README.md')
        self.write_manifest([lookalike] + [record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        self.write_file(PLUGIN + '-other/README.md', b'lookalike')
        output = self.run_import('--write', '--replace')
        self.assertIn('Verified 5 managed files', output)
        expected = [lookalike] + [record(a, t) for a, t, _ in rows_for(TOOLKIT_FILES, UNDICI_FILES)]
        self.assertEqual(expected, json.loads(self.manifest.read_bytes())['installs'])
        self.assertEqual(b'lookalike', (self.assets / (PLUGIN + '-other/README.md')).read_bytes())

    def test_unmanaged_manifest_asset_overlap_is_rejected(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        overlap = record(PLUGIN + '/README.md', 'root/other/README.md')
        self.write_manifest([overlap] + [record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_CONFLICT'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_unmanaged_destination_blocks_replace_without_deleting_originals(self):
        old_rows = [row for row in rows_for(OLD_TOOLKIT, OLD_UNDICI) if row[0] != PLUGIN + '/README.md']
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        self.write_file(PLUGIN + '/README.md', b'user material')
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_DESTINATION'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_symlink_at_owned_destination_is_rejected_without_unlink(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        readme = self.assets / (PLUGIN + '/README.md')
        outside = self.root / 'outside-readme.txt'
        outside.write_bytes(b'outside')
        readme.unlink()
        readme.symlink_to(outside)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_LINK'):
            self.run_import('--write', '--replace')
        self.assertTrue(readme.is_symlink())
        self.assertEqual(b'outside', outside.read_bytes())
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_symlinked_parent_never_deletes_outside_original(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        outside_dir = self.root / 'outside'
        outside_dir.mkdir()
        victim = outside_dir / 'victim.txt'
        victim.write_bytes(b'victim')
        self.write_manifest([record(a, t) for a, t, _ in old_rows] + [
            record(PLUGIN + '/linked/victim.txt', GUEST + '/linked/victim.txt')])
        self.seed_rows(old_rows)
        link = self.assets / (PLUGIN + '/linked')
        link.symlink_to(outside_dir, target_is_directory=True)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_LINK'):
            self.run_import('--write', '--replace')
        self.assertEqual(b'victim', victim.read_bytes())
        self.assertTrue(link.is_symlink())
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_missing_owned_original_aborts_before_deleting_any_file(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        (self.assets / (PLUGIN + '/src/a.js')).unlink()
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_REPLACE_OWNERSHIP'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_duplicate_archive_member_is_rejected_before_changes(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        self.build_archives(toolkit_entries=sorted(TOOLKIT_FILES.items()) + [('src/a.js', b'duplicate')])
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_CONFLICT'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_wrong_archive_digest_changes_nothing(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        import_toolkit.TOOLKIT = '0' * 64
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'NPM_ARCHIVE_DIGEST'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_archive_member_traversal_changes_nothing(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        self.build_archives(toolkit_entries=sorted(TOOLKIT_FILES.items()) + [('../escape.js', b'bad')])
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'NPM_ARCHIVE_MEMBER'):
            self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_write_without_replace_populates_empty_manifest(self):
        self.write_manifest([])
        rows = rows_for(TOOLKIT_FILES, UNDICI_FILES)
        output = self.run_import('--write')
        self.assertIn('Verified 5 managed files', output)
        for asset, _, content in rows:
            self.assertEqual(content, (self.assets / asset).read_bytes())
        self.assertEqual([record(a, t) for a, t, _ in rows],
                         json.loads(self.manifest.read_bytes())['installs'])

    def test_write_without_replace_refuses_existing_managed_rows(self):
        old_rows = rows_for(OLD_TOOLKIT, OLD_UNDICI)
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'SPIG_CONFLICT'):
            self.run_import('--write')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())

    def test_write_failure_rolls_back_files_and_manifest(self):
        old_rows = sorted([row for row in rows_for(OLD_TOOLKIT, OLD_UNDICI)
                           if row[0] != PLUGIN + '/README.md'] + [
            (PLUGIN + '/src/stale.js', GUEST + '/src/stale.js', b'stale')])
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        real_write = import_toolkit.write_asset
        calls = []

        def flaky(asset, content, previous):
            calls.append(asset)
            if len(calls) == 2:
                raise OSError('disk full')
            return real_write(asset, content, previous)

        with mock.patch.object(import_toolkit, 'write_asset', side_effect=flaky):
            with self.assertRaises(OSError):
                self.run_import('--write', '--replace')
        self.assertEqual(2, len(calls))
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())
        self.assertEqual([], list(self.assets.rglob('.spig-*')))

    def test_manifest_failure_rolls_back_files_and_manifest(self):
        old_rows = sorted([row for row in rows_for(OLD_TOOLKIT, OLD_UNDICI)
                           if row[0] != PLUGIN + '/README.md'] + [
            (PLUGIN + '/src/stale.js', GUEST + '/src/stale.js', b'stale')])
        self.write_manifest([record(a, t) for a, t, _ in old_rows])
        self.seed_rows(old_rows)
        state, manifest = self.project_state(), self.manifest.read_bytes()
        with mock.patch.object(import_toolkit, 'write_manifest', side_effect=OSError('manifest locked')):
            with self.assertRaises(OSError):
                self.run_import('--write', '--replace')
        self.assertEqual(state, self.project_state())
        self.assertEqual(manifest, self.manifest.read_bytes())
        self.assertEqual([], list(self.assets.rglob('.spig-*')))

    def test_read_only_verifies_and_reports_tampering(self):
        rows = rows_for(TOOLKIT_FILES, UNDICI_FILES)
        self.write_manifest([record(a, t) for a, t, _ in rows])
        self.seed_rows(rows)
        manifest = self.manifest.read_bytes()
        output = self.run_import()
        self.assertIn('Verified 5 managed files against both pinned npm archives', output)
        self.assertEqual(manifest, self.manifest.read_bytes())
        asset = self.assets / rows[0][0]
        original = asset.read_bytes()
        asset.write_bytes(b'tampered')
        with self.assertRaisesRegex(ValueError, 'SPIG_CONTENT'):
            self.run_import()
        asset.write_bytes(original)
        data = json.loads(manifest)
        data['installs'][0]['executable'] = True
        self.write_manifest(data['installs'])
        with self.assertRaisesRegex(ValueError, 'SPIG_INSTALL_RECORDS'):
            self.run_import()


if __name__ == '__main__':
    unittest.main()
