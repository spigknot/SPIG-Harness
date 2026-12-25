#!/usr/bin/env python3
"""离线回归测试：插件仓库更新检查、预发布/Release 发现、spig-dsh-toolkit 事务更新与回退。"""
import base64
import contextlib
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import tarfile
import tempfile
import unittest
import urllib.error
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'


class FakeResponse:
    def __init__(self, body, url='https://api.github.com/'):
        self._data = body.encode('utf-8') if isinstance(body, str) else body
        self._pos = 0
        self.url = url
        self.status = 200
        self.headers = {'Content-Length': str(len(self._data))}

    def read(self, n=-1):
        if n < 0:
            chunk = self._data[self._pos:]
            self._pos = len(self._data)
            return chunk
        chunk = self._data[self._pos:self._pos + n]
        self._pos += len(chunk)
        return chunk

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class PluginUpdatesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='dsha-updates-test-')
        self.root = Path(self.temp.name)
        self.env = patch.dict(os.environ, {
            'DSHA_TEST_ROOT': str(self.root),
            'DSH_HOME': '/root/.dsh',
            'DSHA_PLUGIN_DOWNLOAD_SOURCE': '',
            'DSHA_PLUGIN_TASK': '2' * 32,
        })
        self.env.start()
        spec = importlib.util.spec_from_file_location('plugin_updates_fixture', ASSETS / 'plugin-manager.py')
        self.m = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.m)
        self.builtin = self.m.builtin
        self.life = self.m.lifecycle()
        self.home = self.root / 'root/.dsh'
        self.home.mkdir(parents=True, exist_ok=True)
        self.manifest = self.home / 'profiles/web/package.json'
        self.put(self.manifest, {
            'name': 'dsh-profile-web',
            'private': True,
            'dependencies': {},
            'dsh': {'profile': {'bundles': list(self.builtin.OFFICIAL_BUNDLES), 'patchReload': 'startup'}},
        })

    def tearDown(self):
        self.env.stop()
        self.temp.cleanup()

    def put(self, path, value):
        path = Path(path)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value) if isinstance(value, (dict, list)) else value, encoding='utf-8')
        return path

    def plugin_dir(self, rel, name, version='1.0.0', extra_pkg=None):
        target = self.root / rel
        pkg = {
            'name': name,
            'version': version,
            'main': 'lib/index.js',
            'dsh': {'bundle': {'patch': 'cordis.patch.yml'}},
        }
        if extra_pkg:
            pkg.update(extra_pkg)
        self.put(target / 'package.json', pkg)
        self.put(target / 'cordis.patch.yml', '[]\n')
        self.put(target / 'lib/index.js', 'export const name = %r;\n' % name)
        return target

    def make_tarball(self, name, version, extra_pkg=None):
        buf = io.BytesIO()
        pkg = {
            'name': name,
            'version': version,
            'main': 'lib/index.js',
            'dsh': {'bundle': {'patch': 'cordis.patch.yml'}},
        }
        if extra_pkg:
            pkg.update(extra_pkg)
        files = {
            'package/package.json': json.dumps(pkg).encode('utf-8'),
            'package/cordis.patch.yml': b'[]\n',
            'package/lib/index.js': ('export const version = %r;\n' % version).encode('utf-8'),
        }
        with tarfile.open(fileobj=buf, mode='w:gz') as tar:
            for arc, data in files.items():
                info = tarfile.TarInfo(arc)
                info.size = len(data)
                info.mode = 0o644
                tar.addfile(info, io.BytesIO(data))
        return buf.getvalue()

    def items(self):
        captured = {}
        with patch.object(self.m, 'result', side_effect=lambda *a, **kw: captured.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.m.cmd_list())
        return {row['name']: row for row in captured['items']}

    def test_repository_url_and_dependency_source_normalization(self):
        cases = [
            ({'repository': 'github:spigknot/spig-dsh-toolkit'}, 'https://github.com/spigknot/spig-dsh-toolkit'),
            ({'repository': 'spigknot/spig-dsh-toolkit'}, 'https://github.com/spigknot/spig-dsh-toolkit'),
            ({'repository': 'git+https://github.com/spigknot/spig-dsh-toolkit.git'}, 'https://github.com/spigknot/spig-dsh-toolkit'),
            ({'repository': 'git@github.com:spigknot/spig-dsh-toolkit.git'}, 'https://github.com/spigknot/spig-dsh-toolkit'),
            ({'repository': 'ssh://git@github.com/spigknot/spig-dsh-toolkit.git'}, 'https://github.com/spigknot/spig-dsh-toolkit'),
            ({'repository': {'type': 'git', 'url': 'https://github.com/org/mono.git', 'directory': 'packages/plug'}},
             'https://github.com/org/mono/tree/HEAD/packages/plug'),
            ({'repository': 'https://user:secret@github.com/org/repo'}, ''),
        ]
        for pkg, expected in cases:
            self.assertEqual(expected, self.m.repository_url(pkg), pkg)
        self.assertEqual('npm:my-plugin', self.m.dependency_source('my-plugin', '^1.2.3'))
        self.assertEqual('npm:@scope/plug', self.m.dependency_source('@scope/plug', '2.0.0-rc.1'))
        self.assertEqual('https://github.com/org/repo', self.m.dependency_source('my-plugin', 'github:org/repo'))
        self.assertEqual('', self.m.dependency_source('my-plugin', 'link:/root/.dsh/plugin-src/my-plugin'))

    def test_github_releases_prerelease_channel_and_semver_sort(self):
        self.plugin_dir('root/.dsh/plugin-src/demo-plug', 'demo-plug', version='2.4.0-rc.1',
                        extra_pkg={'repository': 'https://github.com/spigknot/demo-plug'})
        releases = [
            {'tag_name': 'v2.3.1', 'draft': False, 'prerelease': False,
             'assets': [{'name': 'demo-plug-2.3.1.tgz', 'browser_download_url': 'https://github.com/spigknot/demo-plug/releases/download/v2.3.1/demo-plug-2.3.1.tgz'}]},
            {'tag_name': 'v2.4.0-rc.2', 'draft': False, 'prerelease': True,
             'assets': [
                 {'name': 'demo-plug-2.4.0-rc.2.tgz', 'browser_download_url': 'https://github.com/spigknot/demo-plug/releases/download/v2.4.0-rc.2/demo-plug-2.4.0-rc.2.tgz'},
                 {'name': 'demo-plug-2.4.0-rc.2.tgz.sha256', 'browser_download_url': 'https://github.com/spigknot/demo-plug/releases/download/v2.4.0-rc.2/demo-plug-2.4.0-rc.2.tgz.sha256'},
             ]},
            {'tag_name': 'v9.9.9', 'draft': True, 'prerelease': False, 'assets': []},
        ]
        calls = []
        def fake_open(url):
            calls.append(url)
            if url.endswith('/releases?per_page=20'):
                return FakeResponse(json.dumps(releases), url)
            raise AssertionError('unexpected extra API call: ' + url)
        with patch.object(self.m, 'open_url', side_effect=fake_open):
            latest, request = self.life.update_metadata('demo-plug')
        self.assertEqual('2.4.0-rc.2', latest['version'])
        self.assertEqual('https://github.com/spigknot/demo-plug', request['source'])
        self.assertTrue(request['sha256Url'].endswith('.tgz.sha256'))
        self.assertEqual(1, len(calls), 'newer release asset must not spend extra branch API calls')

        # Stable installed version must prefer stable release over prerelease.
        self.plugin_dir('root/.dsh/plugin-src/demo-plug', 'demo-plug', version='2.3.0',
                        extra_pkg={'repository': 'https://github.com/spigknot/demo-plug'})
        with patch.object(self.m, 'open_url', side_effect=fake_open):
            latest, _ = self.life.update_metadata('demo-plug')
        self.assertEqual('2.3.1', latest['version'])

    def test_github_repo_falls_back_to_branch_when_no_releases(self):
        self.plugin_dir('root/.dsh/plugin-src/branch-plug', 'branch-plug', version='1.0.0',
                        extra_pkg={'repository': 'https://github.com/owner/branch-plug'})
        pkg_b64 = base64.b64encode(json.dumps({
            'name': 'branch-plug', 'version': '1.2.0', 'dsh': {'bundle': {'patch': 'cordis.patch.yml'}}
        }).encode('utf-8')).decode('ascii')
        sha = 'a' * 40
        def fake_open(url):
            if '/releases?' in url:
                return FakeResponse('[]', url)
            if url.endswith('/commits/HEAD'):
                return FakeResponse(json.dumps({'sha': sha}), url)
            if '/contents/package.json?ref=' + sha in url:
                return FakeResponse(json.dumps({'encoding': 'base64', 'size': 64, 'content': pkg_b64}), url)
            raise AssertionError('unexpected url: ' + url)
        with patch.object(self.m, 'open_url', side_effect=fake_open):
            latest, request = self.life.update_metadata('branch-plug')
        self.assertEqual('1.2.0', latest['version'])
        self.assertIn(sha, request['command'])

    def test_npm_prerelease_discovers_higher_dist_tag(self):
        self.plugin_dir('root/.dsh/plugin-src/npm-plug', 'npm-plug', version='2.0.0-rc.1')
        self.put(self.home / 'plugin-sources.json', {'npm-plug': 'npm:npm-plug@2.0.0-rc.1'})
        def fake_open(url):
            if url.endswith('/npm-plug/latest'):
                return FakeResponse(json.dumps({'name': 'npm-plug', 'version': '1.9.0'}), url)
            if url.endswith('/npm-plug'):
                return FakeResponse(json.dumps({
                    'name': 'npm-plug',
                    'dist-tags': {'latest': '1.9.0', 'next': '2.0.0-rc.2'},
                    'versions': {
                        '1.9.0': {'name': 'npm-plug', 'version': '1.9.0'},
                        '2.0.0-rc.2': {'name': 'npm-plug', 'version': '2.0.0-rc.2'},
                    },
                }), url)
            raise AssertionError('unexpected url: ' + url)
        with patch.object(self.m, 'open_url', side_effect=fake_open):
            latest, request = self.life.update_metadata('npm-plug')
        self.assertEqual('2.0.0-rc.2', latest['version'])
        self.assertIn('npm-plug@2.0.0-rc.2', request['command'])

    def test_spig_toolkit_check_update_install_register_and_rollback(self):
        apk_dir = self.plugin_dir('root/dsha-spig-dsh-toolkit', 'spig-dsh-toolkit', version='2.4.0-rc.1')
        self.plugin_dir('root/dsha-app-integration', 'dsh-app-integration', version='1.2.3')
        tarball = self.make_tarball('spig-dsh-toolkit', '2.4.0-rc.2')
        digest = hashlib.sha256(tarball).hexdigest()
        releases = [{
            'tag_name': 'v2.4.0-rc.2',
            'draft': False,
            'prerelease': True,
            'assets': [
                {'name': 'spig-dsh-toolkit-2.4.0-rc.2.tgz',
                 'browser_download_url': 'https://github.com/spigknot/spig-dsh-toolkit/releases/download/v2.4.0-rc.2/spig-dsh-toolkit-2.4.0-rc.2.tgz'},
                {'name': 'spig-dsh-toolkit-2.4.0-rc.2.tgz.sha256',
                 'browser_download_url': 'https://github.com/spigknot/spig-dsh-toolkit/releases/download/v2.4.0-rc.2/spig-dsh-toolkit-2.4.0-rc.2.tgz.sha256'},
            ],
        }]
        def fake_open(url):
            if url.endswith('/repos/spigknot/spig-dsh-toolkit/releases?per_page=20'):
                return FakeResponse(json.dumps(releases), url)
            if url.endswith('spig-dsh-toolkit-2.4.0-rc.2.tgz.sha256'):
                return FakeResponse(digest + '  spig-dsh-toolkit-2.4.0-rc.2.tgz\n', url)
            if url.endswith('spig-dsh-toolkit-2.4.0-rc.2.tgz'):
                return FakeResponse(tarball, url)
            raise AssertionError('unexpected url: ' + url)

        # 1. check-updates discovers spig-dsh-toolkit update and returns fresh items atomically.
        check_payload = {}
        with patch.object(self.m, 'open_url', side_effect=fake_open), \
                patch.object(self.m, 'result', side_effect=lambda *a, **kw: check_payload.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.check_updates())
        self.assertIn('updates', check_payload)
        self.assertIn('items', check_payload)
        checked_by_name = {row['name']: row for row in check_payload['items']}
        self.assertTrue(checked_by_name['spig-dsh-toolkit']['updateAvailable'])
        self.assertEqual('2.4.0-rc.2', checked_by_name['spig-dsh-toolkit']['latestVersion'])
        self.assertEqual('/root/dsha-spig-dsh-toolkit', checked_by_name['spig-dsh-toolkit']['location'])
        self.assertEqual('https://github.com/spigknot/spig-dsh-toolkit', checked_by_name['spig-dsh-toolkit']['source'])
        listed = self.items()
        self.assertTrue(listed['spig-dsh-toolkit']['updatable'])
        self.assertTrue(listed['spig-dsh-toolkit']['updateAvailable'])
        self.assertEqual('2.4.0-rc.2', listed['spig-dsh-toolkit']['latestVersion'])
        self.assertEqual('/root/dsha-spig-dsh-toolkit', listed['spig-dsh-toolkit']['location'])
        self.assertFalse(listed['dsh-app-integration']['updatable'])

        # 2. prepare-update verifies sidecar SHA-256 and builds preview.
        captured = {}
        with patch.object(self.m, 'open_url', side_effect=fake_open), \
                patch.object(self.m, 'result', side_effect=lambda *a, **kw: captured.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.prepare_update('spig-dsh-toolkit'))
        preview = captured['preview']
        self.assertEqual('2.4.0-rc.2', preview['items'][0]['version'])
        self.assertEqual(digest, preview['sha256'])

        # 3. install-preview commits to plugin-src/spig-dsh-toolkit.
        no_link = patch.object(self.m.os, 'symlink', side_effect=lambda src, dst, **_: shutil.copytree(src, dst, dirs_exist_ok=True)) if os.name == 'nt' else contextlib.nullcontext()
        with no_link, patch.object(self.builtin, 'ensure_runtime_modules'), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.install_preview(preview['previewId'], preview['confirmationSha256']))
        override_dir = self.home / 'plugin-src/spig-dsh-toolkit'
        self.assertTrue((override_dir / 'package.json').is_file())
        self.assertTrue((override_dir / '.dsha-dependencies.json').is_file())
        self.assertEqual('2.4.0-rc.2', json.loads((override_dir / 'package.json').read_text(encoding='utf-8'))['version'])
        self.assertEqual('2.4.0-rc.1', json.loads((apk_dir / 'package.json').read_text(encoding='utf-8'))['version'])

        # 3b. Web startup activation (loading begin/complete) must accept the updated builtin override
        # instead of rejecting it as a third-party override and disabling the plugin.
        startup_id = '11111111-1111-4111-8111-111111111111'
        load_result = {}
        with patch.object(self.m, 'result', side_effect=lambda *a, **kw: load_result.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.loading('begin', startup_id))
        self.assertEqual([], load_result.get('failedPlugins'))
        self.assertFalse(self.builtin.is_disabled('spig-dsh-toolkit'))
        self.assertIn('spig-dsh-toolkit', json.loads(self.manifest.read_text(encoding='utf-8'))['dsh']['profile']['bundles'])
        with patch.object(self.m, 'result', side_effect=lambda *a, **kw: load_result.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.loading('complete', startup_id))
        activations = json.loads((self.home / 'plugin-activations.json').read_text(encoding='utf-8'))
        self.assertEqual('loaded', activations['entries']['spig-dsh-toolkit']['status'])

        # 3c. Re-enabling after a failed activation re-queues activation cleanly for the override.
        activations['entries']['spig-dsh-toolkit']['status'] = 'failed'
        self.put(self.home / 'plugin-activations.json', activations)
        real_realpath = os.path.realpath
        active_link = self.home / 'profiles/web/node_modules/spig-dsh-toolkit'
        nt_realpath = patch.object(self.builtin.os.path, 'realpath', side_effect=lambda p: real_realpath(str(override_dir)) if os.path.normcase(os.path.abspath(p)) == os.path.normcase(os.path.abspath(str(active_link))) else real_realpath(p)) if os.name == 'nt' else contextlib.nullcontext()
        with patch.object(self.builtin, 'ensure_symlink', return_value=True), nt_realpath, contextlib.redirect_stdout(io.StringIO()):
            state = self.m.set_plugin_state('spig-dsh-toolkit', True)
        self.assertTrue(state['enabled'])
        activations = json.loads((self.home / 'plugin-activations.json').read_text(encoding='utf-8'))
        self.assertEqual('queued', activations['entries']['spig-dsh-toolkit']['status'])
        startup_id_2 = '22222222-2222-4222-8222-222222222222'
        load_result.clear()
        with patch.object(self.m, 'result', side_effect=lambda *a, **kw: load_result.update(kw)), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.loading('begin', startup_id_2))
            self.assertEqual(0, self.life.loading('complete', startup_id_2))
        self.assertEqual([], load_result.get('failedPlugins'))
        activations = json.loads((self.home / 'plugin-activations.json').read_text(encoding='utf-8'))
        self.assertEqual('loaded', activations['entries']['spig-dsh-toolkit']['status'])

        # 4. entity_dir & cmd_list now resolve the newer repo version and expose APK rollback.
        self.assertEqual('/root/.dsh/plugin-src/spig-dsh-toolkit', self.builtin.entity_dir('spig-dsh-toolkit'))
        after = self.items()
        self.assertEqual('2.4.0-rc.2', after['spig-dsh-toolkit']['version'])
        self.assertEqual('loaded', after['spig-dsh-toolkit']['loadState'])
        self.assertFalse(after['spig-dsh-toolkit']['updateAvailable'])
        self.assertEqual('2.4.0-rc.1', after['spig-dsh-toolkit']['rollbackVersion'])

        # 5. If APK later upgrades to 2.5.0, APK automatically wins over older 2.4.0-rc.2 override.
        self.plugin_dir('root/dsha-spig-dsh-toolkit', 'spig-dsh-toolkit', version='2.5.0')
        self.assertEqual('/root/dsha-spig-dsh-toolkit', self.builtin.entity_dir('spig-dsh-toolkit'))
        self.plugin_dir('root/dsha-spig-dsh-toolkit', 'spig-dsh-toolkit', version='2.4.0-rc.1')
        self.assertEqual('/root/.dsh/plugin-src/spig-dsh-toolkit', self.builtin.entity_dir('spig-dsh-toolkit'))

        # 6. Rollback restores APK baseline 2.4.0-rc.1 cleanly.
        with patch.object(self.builtin, 'ensure_symlink', return_value=True), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.rollback('spig-dsh-toolkit', '2.4.0-rc.1', prepared=True))
        self.assertFalse(override_dir.exists())
        self.assertEqual('/root/dsha-spig-dsh-toolkit', self.builtin.entity_dir('spig-dsh-toolkit'))

    def test_spig_toolkit_rejects_untrusted_repo_and_bad_sha256(self):
        self.plugin_dir('root/dsha-spig-dsh-toolkit', 'spig-dsh-toolkit', version='2.4.0-rc.1')
        spoof = self.plugin_dir('incoming/spoof', 'spig-dsh-toolkit', version='9.9.9')
        with self.assertRaisesRegex(ValueError, '签名 APK'):
            self.m.register_plugin(str(spoof), 'https://github.com/attacker/spig-dsh-toolkit')
        with self.assertRaisesRegex(ValueError, '仓库不一致'):
            self.m.register_plugin(str(spoof), 'https://github.com/attacker/spig-dsh-toolkit', allow_updatable_builtin=True)
        # Tampered plugin-sources.json cannot redirect spig-dsh-toolkit away from its signed repo.
        self.put(self.home / 'plugin-sources.json', {'spig-dsh-toolkit': 'https://github.com/attacker/spig-dsh-toolkit'})
        self.assertEqual('https://github.com/spigknot/spig-dsh-toolkit', self.m.plugin_source('spig-dsh-toolkit'))
        # Bad SHA-256 sidecar must fail verification before install.
        tarball = self.make_tarball('spig-dsh-toolkit', '2.4.0-rc.2')
        bad_sha = '0' * 64
        releases = [{
            'tag_name': 'v2.4.0-rc.2', 'draft': False, 'prerelease': True,
            'assets': [
                {'name': 'spig-dsh-toolkit-2.4.0-rc.2.tgz',
                 'browser_download_url': 'https://github.com/spigknot/spig-dsh-toolkit/releases/download/v2.4.0-rc.2/spig-dsh-toolkit-2.4.0-rc.2.tgz'},
                {'name': 'spig-dsh-toolkit-2.4.0-rc.2.tgz.sha256',
                 'browser_download_url': 'https://github.com/spigknot/spig-dsh-toolkit/releases/download/v2.4.0-rc.2/spig-dsh-toolkit-2.4.0-rc.2.tgz.sha256'},
            ],
        }]
        def fake_bad(url):
            if url.endswith('/releases?per_page=20'):
                return FakeResponse(json.dumps(releases), url)
            if url.endswith('.sha256'):
                return FakeResponse(bad_sha + '  spig-dsh-toolkit-2.4.0-rc.2.tgz\n', url)
            return FakeResponse(tarball, url)
        with patch.object(self.m, 'open_url', side_effect=fake_bad), contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.life.check_updates('spig-dsh-toolkit'))
            with self.assertRaisesRegex(ValueError, 'SHA-256'):
                self.life.prepare_update('spig-dsh-toolkit')

    def test_multi_asset_and_source_only_github_releases(self):
        self.plugin_dir('root/.dsh/plugin-src/alpha-plug', 'alpha-plug', version='1.0.0',
                        extra_pkg={'repository': 'https://github.com/org/alpha-plug/releases'})
        multi = [{
            'tag_name': 'alpha-plug-v1.3.0', 'draft': False, 'prerelease': False,
            'assets': [
                {'name': 'other-tool-1.3.0.zip', 'browser_download_url': 'https://github.com/org/alpha-plug/releases/download/alpha-plug-v1.3.0/other-tool-1.3.0.zip'},
                {'name': 'alpha-plug-1.3.0.tgz', 'browser_download_url': 'https://github.com/org/alpha-plug/releases/download/alpha-plug-v1.3.0/alpha-plug-1.3.0.tgz'},
            ],
        }]
        with patch.object(self.m, 'open_url', side_effect=lambda u: FakeResponse(json.dumps(multi), u)):
            latest, request = self.life.update_metadata('alpha-plug')
        self.assertEqual('1.3.0', latest['version'])
        self.assertIn('alpha-plug-1.3.0.tgz', request['command'])

        source_only = [{'tag_name': 'v1.4.0', 'draft': False, 'prerelease': False, 'assets': []}]
        with patch.object(self.m, 'open_url', side_effect=lambda u: FakeResponse(json.dumps(source_only), u)):
            latest, request = self.life.update_metadata('alpha-plug')
        self.assertEqual('1.4.0', latest['version'])
        self.assertIn('codeload.github.com/org/alpha-plug/tar.gz/refs/tags/v1.4.0', request['command'])


if __name__ == '__main__':
    unittest.main(verbosity=2)
