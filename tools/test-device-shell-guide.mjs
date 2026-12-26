// Prompt real do DSH travado, montado só com os arquivos que o APK instala no guest.
// Sem sockets, modelo, aparelho ou perfil do usuário.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';
import { pathToFileURL } from 'node:url';
import { testRuntime } from './test-runtime-fixture.mjs';

const root = path.resolve(import.meta.dirname, '..');
const assets = path.join(root, 'app/src/main/assets');
const json = name => JSON.parse(fs.readFileSync(path.join(assets, name), 'utf8'));
const runtime = testRuntime('raw');
const load = name => import(pathToFileURL(createRequire(path.join(runtime, 'package.json')).resolve(name)).href);
const { Context } = await load('@deepseek-ai/cordis');
const { default: SystemPrompt } = await load('@deepseek-ai/dsh-system-prompt');

const plugin = json('builtin-plugins.json').plugins.find(row => row.name === 'dsh-app-integration');
const prefix = plugin.guestDirectory.slice(1) + '/';
const guest = fs.mkdtempSync(path.join(os.tmpdir(), 'spig-device-guide-'));
const savedGeneration = process.env.DSHA_WEB_GENERATION;
let ctx;
try {
  // Reproduz a pasta do guest a partir do manifesto: arquivo não instalado quebra o import.
  for (const row of json('managed-runtime-inputs.json').installs.filter(item => item.target.startsWith(prefix))) {
    const target = path.join(guest, row.target.slice(prefix.length));
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.copyFileSync(path.join(assets, row.asset), target);
  }
  // Sem geração Web, a integração não inicia o amostrador que grava em /root.
  delete process.env.DSHA_WEB_GENERATION;
  const integration = await import(pathToFileURL(path.join(guest, plugin.entrypoint)).href);
  ctx = new Context();
  // O serviço de prompt chega depois do plugin; a instrução não pode depender da ordem.
  const mounted = await ctx.plugin({ apply: integration.apply });
  // 0.3 guarda a admissão das seções em uma projeção de sessão.
  for (const name of ['session-data-persisted', 'session-store', 'session-projection'])
    await ctx.plugin((await load('@deepseek-ai/dsh-' + name)).default);
  await ctx.plugin(SystemPrompt, {});
  await new Promise(setImmediate);
  const guides = async () => (await ctx.systemPrompt.assemble()).sections
    .filter(section => section.name === 'spig:device-shell');

  const [guide, ...extra] = await guides();
  assert(guide, 'o prompt do agente precisa ensinar o canal nativo');
  assert.equal(extra.length, 0, 'a instrução aparece uma única vez');
  assert.match(guide.text, /adb-shell --su '<command>'/);
  assert.match(guide.text, /uid=0 here is simulated/);
  assert(guide.text.length <= 2200, `instrução cresceu para ${guide.text.length} caracteres`);
  assert.equal((await guides())[0].text, guide.text, 'texto estável preserva o cache de prefixo');
  // As ferramentas aposentadas não podem ser anunciadas ao agente.
  assert.doesNotMatch(guide.text, /mcp__|android_control|vscreen/);

  await mounted.dispose();
  assert.equal((await guides()).length, 0, 'desligar o plugin retira a instrução');
  console.log(`PASS native device channel is taught by shipped files (${guide.text.length} chars)`);
} finally {
  await ctx?.fiber.dispose();
  if (savedGeneration !== undefined) process.env.DSHA_WEB_GENERATION = savedGeneration;
  fs.rmSync(guest, { recursive: true, force: true });
}
