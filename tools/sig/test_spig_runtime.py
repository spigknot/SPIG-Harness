"""Offline checks for the Android lab generation; no guest process or sockets."""
import json
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'
VERSION = '0.3.0-rc.5'


def load(path):
    return json.loads(path.read_bytes())


class SpigRuntime(unittest.TestCase):
    def test_optional_bundles_and_toolkit_http_client(self):
        registry = load(ASSETS / 'builtin-plugins.json')
        signed = [row['name'] for row in registry['plugins']]
        self.assertEqual(['spig-dsh-toolkit', '@qoder-ai/better-harness', 'dsh-app-integration'], signed)
        self.assertEqual(['spig-dsh-toolkit', '@qoder-ai/better-harness'],
                         [row['name'] for row in registry['plugins'] if not row['internal']])
        self.assertEqual(['spig-dsh-toolkit'],
                         [row['name'] for row in registry['plugins'] if not row['internal'] and not row.get('optIn')])
        self.assertEqual(['@qoder-ai/better-harness'],
                         [row['name'] for row in registry['plugins'] if row.get('optIn')])
        self.assertEqual(10, len(set(registry['retired'])))
        self.assertFalse(set(signed).intersection(registry['retired']))
        deployed = load(ROOT / 'tools/asset-deployment.json')['packagedTrees']
        self.assertEqual(['builtin-plugins/spig-dsh-toolkit', 'builtin-plugins/@qoder-ai/better-harness'],
                         [x for x in deployed if x.startswith('builtin-plugins')])
        rows = load(ASSETS / 'managed-runtime-inputs.json')['installs']
        targets = {row['target']: ASSETS / row['asset'] for row in rows}
        base = registry['plugins'][0]['guestDirectory'].lstrip('/') + '/'
        pkg = load(targets[base + 'package.json'])
        self.assertEqual(VERSION, pkg['engines']['dsh'])
        for name in pkg['dsh']['bundle']['patch'] + [pkg['exports']['./subagent-routing']]:
            self.assertTrue(targets[base + name.removeprefix('./')].is_file())
        self.assertEqual('7.30.2', load(targets[base + 'node_modules/undici/package.json'])['version'])
        bh_base = registry['plugins'][1]['guestDirectory'].lstrip('/') + '/'
        bh_pkg = load(targets[bh_base + 'package.json'])
        self.assertEqual('@qoder-ai/better-harness', bh_pkg['name'])
        patch_rel = bh_pkg['dsh']['bundle']['patch'].removeprefix('./')
        self.assertTrue(targets[bh_base + patch_rel].is_file())
        self.assertTrue(targets[bh_base + registry['plugins'][1]['entrypoint']].is_file())
        for recipe, prefix in [('plugin-manager-policy', 'const dshaSignedPluginNames'),
                               ('auto-review-native-disabled', 'const signedWrappers')]:
            code = '\n'.join(p['after'] for p in load(ASSETS / (recipe + '-patch.json'))['patches'])
            assignment = code.split(prefix, 1)[1].split(';', 1)[0]
            for name in signed:
                self.assertIn(name, assignment)
            for name in registry['retired']:
                self.assertNotIn('"' + name + '"', assignment)

    def test_node_overlay_and_space_budgets(self):
        lock = load(ROOT / 'tools/node-runtime/lock.json')
        self.assertEqual('24.24.0', lock['version'])
        self.assertEqual('b6f6681e3560e4d61ffbcd6686e25640624276f4b6b28015647bbeee0fb9a5a8', lock['sourceSha256'])
        self.assertIn("process.versions.node!=='" + lock['version'] + "'", (ASSETS / 'runtime-trial-entry.js').read_text('utf-8'))
        java = ROOT / 'app/src/main/java/com/deepseekharness/app'
        self.assertIn('MaintenanceSpaceRequirement.MANAGED_UPDATE', (java / 'core/EnvironmentMaintenance.java').read_text('utf-8'))
        self.assertIn('MaintenanceSpaceRequirement.COLD_TOOLS', (java / 'runtime/RuntimeInstallationState.java').read_text('utf-8'))
        mappings = load(ROOT / 'tools/asset-deployment.json')['sourceTransforms']
        runtime = (java / 'runtime/RuntimeTools.java').read_text('utf-8')
        for item in load(ASSETS / 'managed-runtime-inputs.json')['installs']:
            if 'extract' in item:
                name = item['asset']
                self.assertIn('"' + name + '", "' + mappings[name] + '"', runtime)

    def test_native_contracts_cover_current_dsh(self):
        self.assertEqual(VERSION, load(ASSETS / 'pdf-compat-patch.json')['dshVersion'])
        mirror = load(ASSETS / 'lan-settings-upstream-contract.json')['rc5Mirror']
        # 0.3.0-rc.5 ships the same settings client bytes and maps to the rc.5 contract.
        self.assertEqual('0.2.2-rc.5', mirror['dshVersion'])
        source = (ROOT / 'app/src/main/java/com/deepseekharness/app/runtime/RuntimeTools.java').read_text('utf-8')
        self.assertIn('"' + VERSION + '", "0.2.2-rc.5"', source)
        self.assertEqual(4, len(mirror['requiredAnchors']))
        self.assertEqual(2, len(mirror['forbiddenAnchors']))

    def test_runtime_generation_and_workspace_patches(self):
        lock = load(ROOT / 'tools/dsh-runtime/package-lock.json')['packages']
        self.assertEqual(VERSION, lock['node_modules/@deepseek-ai/dsh']['version'])
        registry = load(ASSETS / 'runtime-patches.json')
        self.assertEqual(VERSION, registry['dshVersion'])
        recipes = {row['asset'] for row in registry['active']}
        self.assertTrue({'workspace-default-projects-patch.json',
                         'directory-picker-default-root-patch.json'} <= recipes)
        for name in recipes:
            self.assertEqual(VERSION, load(ASSETS / name)['dshVersion'], name)
        self.assertEqual('0.2.2-rc.1', load(ROOT / 'tools/recovery-runtime/lock.json')['dshVersion'])
        self.assertIn('-dsh' + VERSION + '"', (ROOT / 'app/build.gradle').read_text('utf-8'))


if __name__ == '__main__':
    unittest.main()
