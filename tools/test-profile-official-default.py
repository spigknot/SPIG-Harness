#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Registered SPIG profile, reversible official mode, migration and user-owned data.
  - `--use-official`: desabilita o bulk via disable_plugin (reversível).
  - `--use-dsha`: reabilita o bulk via enable_plugin (reversível).
  - Alias auto-review: wrapper nunca troca com o experimental oficial.
  - Usuário (terceiros, deps, cordis.patch.yml) e outros perfis intocados.
  - Recovery/trial usam outros diretórios; o script só abre profiles/web.

Host, fake root, sem Web/DSH/aparelho. Exige symlinks reais; setUpClass sonda
a capacidade num diretório temporário e pula só se OSError/NotImplementedError.
"""
import contextlib
import importlib.util
import io
import json
import os
import shutil
import sys
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

ASSETS = Path(__file__).resolve().parents[1] / 'app/src/main/assets'
OFFICIAL = ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app']
EXPERIMENTAL = '@deepseek-ai/dsh-experimental-auto-review'
WRAPPER = 'dsh-auto-review'


class ProfileOfficialDefaultTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        probe = tempfile.mkdtemp(prefix='dsha-symlink-probe-')
        try:
            target = os.path.join(probe, 'target')
            os.mkdir(target)
            link = os.path.join(probe, 'link')
            try:
                os.symlink(target, link, target_is_directory=True)
            finally:
                try:
                    os.unlink(link)
                except OSError:
                    pass
        except (OSError, NotImplementedError) as error:
            raise unittest.SkipTest('symlinks indisponíveis: %s' % error)
        finally:
            shutil.rmtree(probe, ignore_errors=True)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix='dsha-profile-official-')
        self.root = Path(self.temp.name)
        self.environment = patch.dict(
            os.environ, {'DSHA_TEST_ROOT': str(self.root), 'DSH_HOME': '/root/.dsh'})
        self.environment.start()
        spec = importlib.util.spec_from_file_location(
            'profile_official', ASSETS / 'register-builtin-plugins.py')
        self.builtin = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.builtin)
        self.profile = self.root / 'root/.dsh/profiles/web'
        self.manifest_path = self.profile / 'package.json'
        self.patch_path = self.profile / 'cordis.patch.yml'
        self.modules = self.profile / 'node_modules'
        for name in self.builtin.builtin_names():
            directory = self.root / self.builtin.BUILTIN_DIRECTORIES[name].lstrip('/')
            directory.mkdir(parents=True, exist_ok=True)
            (directory / 'package.json').write_text(json.dumps({
                'name': name, 'version': '1.0.0',
                'dsh': {'bundle': {'patch': 'cordis.patch.yml'}}},
                ensure_ascii=False), encoding='utf-8')
            (directory / 'cordis.patch.yml').write_text('[]\n', encoding='utf-8')
        self.bulk = [n for n in self.builtin.builtin_names()]

    def tearDown(self):
        self.environment.stop()
        self.temp.cleanup()

    # ---------- helpers ----------

    def doc(self):
        return json.loads(self.manifest_path.read_text(encoding='utf-8'))

    def bundles(self):
        return self.doc()['dsh']['profile']['bundles']

    def dependencies(self):
        return self.doc().get('dependencies', {})

    def marker(self, name):
        return self.modules / (name + '.disabled')

    def link(self, name):
        return self.modules / name

    def register(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = self.builtin.register()
        self.assertEqual(0, code, output.getvalue())
        self.assertIn('BUILTIN_REGISTER_OK', output.getvalue())
        return output.getvalue()

    def run_flag(self, flag):
        output = io.StringIO()
        with contextlib.redirect_stdout(output), patch.object(sys, 'argv', ['register', flag]):
            code = self.builtin.main()
        self.assertEqual(0, code, output.getvalue())
        return output.getvalue()

    def write_manifest(self, bundles, dependencies=None, patch='[]\n'):
        self.profile.mkdir(parents=True, exist_ok=True)
        self.modules.mkdir(parents=True, exist_ok=True)
        self.manifest_path.write_text(json.dumps({
            'name': 'dsh-profile-web', 'private': True,
            'dependencies': dependencies or {},
            'dsh': {'profile': {'bundles': bundles, 'patchReload': 'startup'}}},
            ensure_ascii=False), encoding='utf-8')
        self.patch_path.write_text(patch, encoding='utf-8')

    def write_other_profile(self):
        other = self.root / 'root/.dsh/profiles/other'
        other.mkdir(parents=True, exist_ok=True)
        (other / 'package.json').write_text('{"name":"unrelated"}\n', encoding='utf-8')
        return other / 'package.json'

    def write_recovery_sibling(self):
        #  mimics NativeSafeProfile：隔离应急 profile（official-only），bulk 绝不能碰。
        sibling = self.root / 'root/.dsh/profiles/dsha-recovery-0123456789abcdef'
        sibling.mkdir(parents=True, exist_ok=True)
        (sibling / 'package.json').write_text(json.dumps({
            'name': 'dsha-recovery-0123456789abcdef', 'private': True,
            'dependencies': {},
            'dsh': {'profile': {'bundles': list(OFFICIAL), 'patchReload': 'startup'}}},
            ensure_ascii=False), encoding='utf-8')
        (sibling / 'cordis.patch.yml').write_text('[]\n', encoding='utf-8')
        return sibling / 'package.json'

    def profile_state(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = self.builtin.profile_state()
        text = output.getvalue()
        bundles, disabled, ok = None, None, 'PROFILE_STATE_OK' in text
        for line in text.splitlines():
            if line.startswith('PROFILE_STATE_BUNDLES:'):
                bundles = line.split(':', 1)[1].split()
            elif line.startswith('PROFILE_STATE_DISABLED:'):
                disabled = line.split(':', 1)[1].split()
        return code, bundles, disabled, ok

    # ---------- casos ----------

    def test_clean_install_enables_toolkit_and_android_integration(self):
        self.register()
        self.assertEqual(OFFICIAL + ['spig-dsh-toolkit', 'dsh-app-integration'], self.bundles())
        for name in ('spig-dsh-toolkit', 'dsh-app-integration'):
            self.assertFalse(self.marker(name).exists())
            self.assertTrue(self.link(name).is_symlink())
        bh = '@qoder-ai/better-harness'
        self.assertNotIn(bh, self.bundles())
        self.assertEqual(self.builtin.WEB_BUILTIN_DISABLED_MARKER,
                         self.marker(bh).read_text(encoding='utf-8'))
        self.assertTrue(self.link(bh).is_symlink())
        self.assertEqual('link:/root/dsha-better-harness', self.dependencies()[bh])
        before = self.manifest_path.read_bytes()
        self.register()
        self.assertEqual(before, self.manifest_path.read_bytes())

    def test_opt_in_better_harness_starts_off_and_preserves_user_enable_across_register(self):
        bh = '@qoder-ai/better-harness'
        self.register()
        self.assertNotIn(bh, self.bundles())
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = self.builtin.enable_plugin(bh)
        self.assertEqual(0, code, output.getvalue())
        self.assertIn(bh, self.bundles())
        self.assertFalse(self.marker(bh).exists())
        # Future register() / APK upgrade keeps user's opt-in enabled.
        self.register()
        self.assertIn(bh, self.bundles())
        self.assertFalse(self.marker(bh).exists())
        # Disabling afterwards persists across register().
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = self.builtin.disable_plugin(bh)
        self.assertEqual(0, code, output.getvalue())
        self.register()
        self.assertNotIn(bh, self.bundles())
        self.assertTrue(self.marker(bh).is_file())

    def test_retire_signed_alias_only_and_respect_user_mobile(self):
        old, user = 'dsh-web-mobile', 'dsh-fs-read-hint'
        self.write_manifest(OFFICIAL + [old, user], {old: 'link:/root/dsha-web-mobile', user: '2.0.0'})
        target = self.root / 'root/dsha-web-mobile'
        target.mkdir(exist_ok=True)
        (target / 'package.json').write_text('{}')
        self.modules.mkdir(exist_ok=True)
        self.link(old).symlink_to(target, target_is_directory=True)
        self.register()
        self.assertIn(user, self.bundles())
        self.assertEqual('2.0.0', self.dependencies()[user])
        self.assertNotIn(old, self.bundles())
        self.assertNotIn(old, self.dependencies())
        self.assertFalse(self.link(old).is_symlink())
        self.assertTrue((target / 'package.json').exists())
        self.assertIn('spig-dsh-toolkit', self.bundles())

    def test_external_mobile_is_not_removed_or_enabled_alongside_toolkit(self):
        self.write_manifest(OFFICIAL + ['dsh-web-mobile'], {'dsh-web-mobile': '3.3.5'})
        self.register()
        self.assertEqual('3.3.5', self.dependencies()['dsh-web-mobile'])
        self.assertIn('dsh-web-mobile', self.bundles())
        self.assertNotIn('spig-dsh-toolkit', self.bundles())
        self.assertTrue(self.marker('spig-dsh-toolkit').is_file())

    def test_new_install_can_opt_in_afterwards(self):
        self.register()
        self.run_flag('--use-official')
        self.register()
        self.assertEqual(OFFICIAL, self.bundles())
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = self.builtin.enable_plugin('spig-dsh-toolkit')
        self.assertEqual(0, code, output.getvalue())
        self.assertIn('spig-dsh-toolkit', self.bundles())
        self.assertFalse(self.marker('spig-dsh-toolkit').exists())
        self.assertTrue(os.path.islink(self.link('spig-dsh-toolkit')))
        # Oficial continua lá; terceiros continuam possíveis.
        for official in OFFICIAL:
            self.assertIn(official, self.bundles())

    def test_existing_dsha_install_is_preserved(self):
        user = {'user-thirds': 'link:/root/user-thirds'}
        self.write_manifest(OFFICIAL + self.bulk + ['user-thirds'], dict(user, **{
            n: 'link:' + self.builtin.BUILTIN_DIRECTORIES[n] for n in self.bulk}),
            patch='# keep me\n[]\n')
        other = self.write_other_profile()
        before_other = other.read_bytes()
        self.register()
        for name in self.bulk + ['user-thirds']:
            self.assertIn(name, self.bundles(), name)
        self.assertEqual(user['user-thirds'], self.dependencies()['user-thirds'])
        self.assertEqual('# keep me\n[]\n', self.patch_path.read_text(encoding='utf-8'))
        self.assertEqual(before_other, other.read_bytes())

    def test_use_official_strips_bulk_preserves_user(self):
        self.write_manifest(
            OFFICIAL + self.bulk + ['user-thirds'],
            {'user-thirds': 'link:/root/user-thirds'},
            patch='# keep me\n[]\n')
        # Entidade real de terceiro em node_modules não pode ser tocada.
        user_dir = self.modules / 'user-thirds'
        user_dir.mkdir(parents=True, exist_ok=True)
        (user_dir / 'package.json').write_text('{"name":"user-thirds"}', encoding='utf-8')
        other = self.write_other_profile()
        before_other = other.read_bytes()
        out = self.run_flag('--use-official')
        self.assertIn('PROFILE_MODE_OFFICIAL_OK', out)
        for name in self.bulk:
            if name == WRAPPER:
                continue  # sem experimental aqui o wrapper também sai; ver abaixo
            self.assertNotIn(name, self.bundles(), name)
            self.assertTrue(self.marker(name).is_file(), name)
        self.assertNotIn(WRAPPER, self.bundles())
        self.assertIn('user-thirds', self.bundles())
        self.assertEqual('link:/root/user-thirds', self.dependencies()['user-thirds'])
        self.assertTrue((user_dir / 'package.json').is_file())
        self.assertEqual('# keep me\n[]\n', self.patch_path.read_text(encoding='utf-8'))
        self.assertEqual(before_other, other.read_bytes())
        for official in OFFICIAL:
            self.assertIn(official, self.bundles())
        # Idempotente.
        before = self.manifest_path.read_bytes()
        out = self.run_flag('--use-official')
        self.assertIn('PROFILE_MODE_OFFICIAL_OK', out)
        self.assertEqual(before, self.manifest_path.read_bytes())

    def test_use_official_preserves_official_experimental(self):
        self.write_manifest(OFFICIAL + [EXPERIMENTAL, 'spig-dsh-toolkit'],
                             {EXPERIMENTAL: '1.0.0'})
        out = self.run_flag('--use-official')
        self.assertIn('PROFILE_MODE_OFFICIAL_OK', out)
        self.assertIn(EXPERIMENTAL, self.bundles())
        self.assertNotIn(WRAPPER, self.bundles())
        self.assertFalse(self.marker(WRAPPER).exists())
        self.assertNotIn('spig-dsh-toolkit', self.bundles())

    def test_use_dsha_restores_bulk(self):
        self.register()
        self.run_flag('--use-official')
        out = self.run_flag('--use-dsha')
        self.assertIn('PROFILE_MODE_DSHA_OK', out)
        for name in self.bulk:
            self.assertIn(name, self.bundles(), name)
            self.assertFalse(self.marker(name).exists(), name)
            self.assertTrue(os.path.islink(self.link(name)), name)
        before = self.manifest_path.read_bytes()
        out = self.run_flag('--use-dsha')
        self.assertIn('PROFILE_MODE_DSHA_OK', out)
        self.assertEqual(before, self.manifest_path.read_bytes())

    def test_use_dsha_preserves_experimental_instead_of_wrapper(self):
        self.register()
        self.write_manifest(OFFICIAL + [EXPERIMENTAL], self.dependencies())
        out = self.run_flag('--use-dsha')
        self.assertIn('PROFILE_MODE_DSHA_OK', out)
        self.assertIn(EXPERIMENTAL, self.bundles())
        self.assertNotIn(WRAPPER, self.bundles())
        for name in self.bulk:
            if name == WRAPPER:
                continue
            self.assertIn(name, self.bundles(), name)

    def test_profile_state_reports_real_selection(self):
        self.register()
        self.run_flag('--use-official')
        code, bundles, disabled, ok = self.profile_state()
        self.assertEqual(0, code)
        self.assertTrue(ok)
        self.assertEqual(OFFICIAL, bundles)
        self.assertEqual(sorted(self.bulk), sorted(disabled))
        self.run_flag('--use-dsha')
        code, bundles, disabled, ok = self.profile_state()
        self.assertEqual(0, code)
        self.assertTrue(ok)
        for name in self.bulk + OFFICIAL:
            self.assertIn(name, bundles)
        self.assertEqual([], disabled)

    def test_profile_state_fails_without_touching_anything(self):
        code, bundles, disabled, ok = self.profile_state()
        self.assertEqual(1, code)
        self.assertFalse(ok)
        self.assertIsNone(bundles)
        self.manifest_path.parent.mkdir(parents=True, exist_ok=True)
        self.manifest_path.write_text('{broken', encoding='utf-8')
        code, bundles, disabled, ok = self.profile_state()
        self.assertEqual(1, code)
        self.assertFalse(ok)

    def test_personal_out_of_bundles_stays_out_after_use_dsha(self):
        # 用户主动停用的第三方（已移出 bundles）不能被 bulk 重新加回。
        self.write_manifest(list(OFFICIAL), {})
        user_dir = self.modules / 'user-personal-disabled'
        user_dir.mkdir(parents=True, exist_ok=True)
        (user_dir / 'package.json').write_text(
            '{"name":"user-personal-disabled"}', encoding='utf-8')
        self.register()
        out = self.run_flag('--use-dsha')
        self.assertIn('PROFILE_MODE_DSHA_OK', out)
        self.assertNotIn('user-personal-disabled', self.bundles())
        self.assertTrue((user_dir / 'package.json').is_file())
        for name in self.bulk:
            self.assertIn(name, self.bundles())
        # 反向：官方档也不碰它。
        out = self.run_flag('--use-official')
        self.assertIn('PROFILE_MODE_OFFICIAL_OK', out)
        self.assertNotIn('user-personal-disabled', self.bundles())
        self.assertTrue((user_dir / 'package.json').is_file())

    def test_recovery_sibling_untouched_by_bulk_and_register(self):
        recovery = self.write_recovery_sibling()
        other = self.write_other_profile()
        before_recovery = recovery.read_bytes()
        before_other = other.read_bytes()
        self.register()
        self.run_flag('--use-official')
        self.run_flag('--use-dsha')
        self.register()
        self.assertEqual(before_recovery, recovery.read_bytes())
        self.assertEqual(before_other, other.read_bytes())

    def test_bulk_names_match_java_contract(self):
        for selection in ([], [EXPERIMENTAL]):
            self.assertEqual(['spig-dsh-toolkit', '@qoder-ai/better-harness', 'dsh-app-integration'],
                             self.builtin.dsha_bulk_names(selection))


if __name__ == '__main__':
    unittest.main()
