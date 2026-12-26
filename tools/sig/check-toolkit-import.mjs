// Offline module probe. Supply a synthetic, staged guest directory, never a personal profile.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = resolve(process.argv[2]);
const toolkit = resolve(root, 'root/dsha-spig-dsh-toolkit');
const moduleUrl = name => pathToFileURL(resolve(toolkit, name));
const { computeBuildIdentity } = await import(moduleUrl('src/core/build-identity.js'));
const { buildId, fileCount } = computeBuildIdentity(toolkit);
assert.equal(buildId, 'df3a79abf3416d26', 'Toolkit sources or dependency placement changed');
assert.ok(readFileSync(moduleUrl('lib/client.js'), 'utf8').includes(buildId));
const requirePlugin = createRequire(moduleUrl('components/subscriptions/lib/index.js'));
assert.equal(requirePlugin('undici/package.json').version, '7.30.2');
const { DEFAULT_COMPONENTS } = await import(moduleUrl('src/components/index.js'));
assert.equal(DEFAULT_COMPONENTS.length, 9);
for (const item of DEFAULT_COMPONENTS) {
  if (item.description.includes('unavailable (failed to load)')) await import(moduleUrl(`src/components/${item.id}.js`));
  assert.equal(typeof item.hostPlugin.apply, 'function', item.id);
}
const mobile = DEFAULT_COMPONENTS.find(item => item.id === 'mobile');
assert.ok(mobile.defaultEnabled && mobile.inventoryRequired);
assert.ok(mobile.legacyPluginNames.includes('dsh-web-mobile'));
for (const entry of ['lib/index.js', 'src/core/subagent-routing-bridge.js']) {
  assert.equal(typeof (await import(moduleUrl(entry))).apply, 'function', entry);
}
console.log({ buildId, fileCount, imports: DEFAULT_COMPONENTS.map(item => item.id) });
