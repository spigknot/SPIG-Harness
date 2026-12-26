// Stage only the actual signed install recipe, then perform the same entry imports as RuntimeTrial.
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, copyFile, mkdir, mkdtemp, rm, symlink } from 'node:fs/promises'
import { resolve, join, dirname, sep } from 'node:path'
import { pathToFileURL } from 'node:url'
import { testRuntime } from './test-runtime-fixture.mjs'

const runtime = testRuntime('raw')
const assets = resolve('app/src/main/assets')
const manifest = JSON.parse(await readFile(join(assets, 'managed-runtime-inputs.json'), 'utf8'))
const registry = JSON.parse(await readFile(join(assets, 'builtin-plugins.json'), 'utf8'))
const helperRows = ['builtin-plugins/spig-dsh-toolkit/src/core/registry.js',
  'builtin-plugins/spig-dsh-toolkit/src/core/lifecycle.js']
const builtinRows = manifest.installs.filter(row => /^(builtin-plugins|app-integration|spig-deps)\//.test(row.asset))

async function staged(omit, run) {
  const owned = await mkdtemp(resolve('app/build/builtin-installed-import-'))
  assert.ok(owned.startsWith(resolve('app/build') + sep))
  try {
    for (const row of builtinRows) {
      if (row.asset === omit) continue
      const target = join(owned, row.target)
      await mkdir(dirname(target), { recursive: true })
      await copyFile(join(assets,row.asset), target)
    }
    for (const plugin of registry.plugins) {
      const directory = join(owned,plugin.guestDirectory.slice(1))
      const peers = plugin.name === 'spig-dsh-toolkit' ? ['@deepseek-ai', 'yaml'] : ['']
      for (const peer of peers) {
        await symlink(join(runtime, 'node_modules', peer), join(directory, 'node_modules', peer),
          process.platform === 'win32' ? 'junction' : 'dir')
      }
    }
    await run(owned)
  } finally { await rm(owned, { recursive: true, force: true }) }
}

test('all actual signed entities import from installed guest recipe without a source-tree fallback', () => staged(null, async root => {
  for (const asset of helperRows) {
    const row = builtinRows.find(row => row.asset === asset)
    assert.ok(row, 'helper must have a signed guest install row: ' + asset)
    assert.deepEqual(await readFile(join(root,row.target)), await readFile(join(assets,asset)))
  }
  const toolkit = join(root, 'root/dsha-spig-dsh-toolkit')
  const { DEFAULT_COMPONENTS } = await import(pathToFileURL(join(toolkit, 'src/components/index.js')))
  assert.equal(DEFAULT_COMPONENTS.length, 9)
  for (const component of DEFAULT_COMPONENTS) assert.doesNotMatch(component.description, /unavailable \(failed to load\)/)
  const { computeBuildIdentity } = await import(pathToFileURL(join(toolkit, 'src/core/build-identity.js')))
  assert.equal(computeBuildIdentity(toolkit).buildId, 'df3a79abf3416d26')
  for (const plugin of registry.plugins) {
    const entry = join(root,plugin.guestDirectory.slice(1),plugin.entrypoint)
    const loaded = await import(pathToFileURL(entry))
    assert.ok(typeof loaded.apply === 'function' || typeof loaded.default === 'function' || loaded.default?.apply,
      plugin.name + ' must retain its actual plugin export')
  }
}))

test('真实 0.3 Peer 和 Device Hub：只有浏览器登录可以访问移动端接口', () => staged(null, async root => {
  const load = name => import(pathToFileURL(join(runtime, 'node_modules/@deepseek-ai', name, 'lib/index.js')))
  const { Context } = await load('cordis')
  const { ConnectionAuthentication, HostConnectionService } = await load('dsh-client-connection')
  const { default: DeviceHub } = await load('dsh-device-hub')
  const { admittedBrowserOwner, isBrowserOwner } = await import(pathToFileURL(join(root, 'root/dsha-spig-dsh-toolkit/src/core/browser-owner.js')))
  const ctx = new Context()
  try {
    // 不装载 WebServer；只构造 Request 和登录记录。
    const auth = new ConnectionAuthentication(ctx)
    const connection = new HostConnectionService(ctx, [])
    await ctx.plugin(DeviceHub, {})
    const login = connection.createPeer({ principal: { kind: 'owner' } })
    const api = connection.createPeer({ principal: { kind: 'owner' } })
    const request = new Request('http://127.0.0.1/api/check', { headers: { host: '127.0.0.1' } })
    let current = login
    auth.register({ authenticate: () => current })
    assert.equal(admittedBrowserOwner(connection, request), false)
    ctx.deviceHub.bindLogin(login, { id: '00000000-0000-4000-8000-000000000001', kind: 'phone', secure: false, loginAt: Date.now() })
    assert.equal(admittedBrowserOwner(connection, request), true)
    assert.equal(isBrowserOwner(connection, connection.browserPeer), true)
    current = api
    assert.equal(connection.admit(request).peer, api)
    assert.equal(admittedBrowserOwner(connection, request), false)
    assert.equal(isBrowserOwner(connection, { principal: {kind: 'owner'}, signal: api.signal,
      ctx: { get: () => ({ lookup() { throw Error('unavailable') } }) } }), false)
    current = login
    await login.dispose()
    assert.equal(admittedBrowserOwner(connection, request), false)
  } finally { await ctx.fiber.dispose() }
}))

test('omitting either new helper reproduces the real trial module-not-found failure', async () => {
  for (const asset of helperRows) await staged(asset, async root => {
    const name = asset.split('/')[1], plugin = registry.plugins.find(plugin => plugin.name === name)
    await assert.rejects(import(pathToFileURL(join(root,plugin.guestDirectory.slice(1),plugin.entrypoint))),
      error => error.code === 'ERR_MODULE_NOT_FOUND' && error.message.includes(asset.split('/').at(-1)))
  })
})
