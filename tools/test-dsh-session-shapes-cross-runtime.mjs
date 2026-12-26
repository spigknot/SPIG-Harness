#!/usr/bin/env node
// Session shapes that the generic cross-runtime test leaves out: Team mode, a compacted
// surface, a fork, a session without a preset and a moved working directory. Synthetic data
// in a private temporary tree; every phase is a fresh process. No sockets, device or model.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { createRequire } from 'node:module';
import { spawnSync } from 'node:child_process';
import { mkdtemp, readFile, writeFile, rm, readdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const script = fileURLToPath(import.meta.url);
const cwd = '/root/work', moved = '/root/other';
const text = value => [{ type: 'text', text: value }];
const message = (id, value) => ({ id, role: 'user', source: { kind: 'user' }, content: text(value) });

function log() {
  const events = [];
  const add = (type, data, extra = {}) => { events.push({ type, seq: events.length, time: 100 + events.length, data, ...extra }); return events.length - 1; };
  const turn = (number, value) => {
    add('turn/start', { turn: number });
    const seq = add('user/message', message('user-' + number, value), { surfaceOp: 'append' });
    add('step/start', { turn: number, step: 1 }); add('step/end', { turn: number, step: 1 });
    add('turn/end', { turn: number, reason: { kind: 'completed' } });
    return seq;
  };
  return { events, add, turn };
}

function shapes() {
  const plain = log(); plain.turn(1, 'sem preset gravado');
  const team = log(); team.add('agent-preset/selected', { agentPreset: 'standard' }); team.add('team/mode', { enabled: true });
  team.turn(1, 'equipe ligada'); team.add('team/mode', { enabled: false }); team.turn(2, 'equipe desligada');
  const compact = log(); const first = compact.turn(1, 'mensagem antiga'), last = compact.turn(2, 'segunda antiga');
  const start = compact.add('compaction/start', { compactionId: 'compact-1', turn: null });
  const summary = compact.add('compaction/summary', { compactionId: 'compact-1', summary: text('resumo'), shadowedRange: { start: first, end: last },
    shadowedSeqs: [first, last], shadowedTokenCount: 12, provider: 'fixture', model: 'fixture' });
  compact.add('user/message', { ...message('checkpoint', 'resumo'), source: { kind: 'compaction', compactionId: 'compact-1' } },
    { surfaceOp: { op: 'replace', startSeq: first, endSeq: last }, sourceEventSeqs: [start, summary, first, last] });
  compact.add('compaction/end', { compactionId: 'compact-1', turn: null }); compact.turn(3, 'depois do resumo');
  const directory = log(); directory.add('working-directory/change', { cwd: moved }); directory.turn(1, 'pasta trocada');
  return { plain: plain.events, team: team.events, compact: compact.events, directory: directory.events };
}

async function worker(runtime, root, phase) {
  const require = createRequire(join(runtime, 'package.json'));
  const imported = name => import(pathToFileURL(require.resolve(name)).href);
  const { Context } = await imported('@deepseek-ai/cordis');
  const Jsonl = await imported('@deepseek-ai/dsh-session-persistence-jsonl');
  const shared = await imported('@deepseek-ai/dsh-session');
  // 0.3.0 moved the live Session class and the surface fold out of dsh-session.
  const { Session, foldSurface } = shared.Session ? shared : await imported('@deepseek-ai/dsh-session-store');
  const old = phase === 'old-write' || phase === 'old-read-new';
  assert.equal(require('@deepseek-ai/dsh/package.json').version, old ? '0.2.2-rc.5' : '0.3.0-rc.5');
  const dataProvider = old ? null : (await imported('@deepseek-ai/dsh-session-data-persisted')).default;
  const expected = shapes(), result = {};
  const surface = stored => {
    const bySeq = new Map(stored.map(event => [Number(event.seq), event])), folded = foldSurface(stored);
    const seqs = (Array.isArray(folded) ? folded : folded.nodes ?? folded.seqs).map(node => Number(node.seq ?? node.event?.seq ?? node));
    assert(seqs.length && seqs.every(seq => bySeq.has(seq)), 'surface sequence shape');
    return seqs.map(seq => { const item = shared.deriveEventMessage(bySeq.get(seq)); return [seq, item.role, item.content]; });
  };
  for (const compression of ['none', 'zstd']) {
    const ctx = new Context();
    try {
      await ctx.plugin(Jsonl, { root: join(root, compression), compression });
      if (dataProvider) await ctx.plugin(dataProvider);
      const persistence = ctx.sessionPersistence;
      const check = async (id, events, inherited = 0) => {
        const handle = await persistence.open(id, 'read'); const stored = (await handle.read()).events;
        assert.deepEqual(stored, events, id); assert.equal(Number(handle.inheritedEventCount), inherited, id + ' inherited');
        const visible = surface(stored); await handle.close();
        if (dataProvider) {
          const data = await ctx.sessionData.open(id, { mode: 'read' });
          try {
            assert.equal(data.header.id, id);
            assert.equal(data.persistedEventCount, stored.length);
            assert.equal(data.inheritedEventCount, inherited);
            assert.deepEqual(await data.readEvents(0, stored.length), stored);
          } finally { await data.close(); }
        }
        const key = compression + ':' + id;
        result[key] = createHash('sha256').update(JSON.stringify(visible)).digest('hex');
        return visible;
      };
      if (phase === 'old-write') {
        for (const [id, events] of Object.entries(expected)) {
          const handle = await persistence.create({ version: 4, id, createdAt: 1, isSeeded: false, cwd });
          await handle.append(events); await handle.close();
        }
        const boundary = 4, seed = shared.buildForkSeed(expected.team.slice(0, 7), boundary);
        const forked = Session.create('fork', seed, { version: 4, id: 'fork', createdAt: 2, isSeeded: true, cwd }, boundary + 1);
        const stored = JSON.parse(JSON.stringify(forked.snapshotEvents()));
        const handle = await persistence.create({ version: 4, id: 'fork', createdAt: 2, isSeeded: true, cwd }, { inheritedEventCount: boundary + 1 });
        await handle.append(stored); await handle.close();
        await writeFile(join(root, 'fork-' + compression + '.json'), JSON.stringify({ stored, inherited: boundary + 1 }));
      }
      const fork = JSON.parse(await readFile(join(root, 'fork-' + compression + '.json'), 'utf8'));
      for (const [id, events] of Object.entries(expected)) {
        const visible = await check(id, events);
        if (id === 'compact') { assert(!JSON.stringify(visible).includes('antiga'), 'compacted messages stay hidden'); assert(JSON.stringify(visible).includes('resumo')); }
      }
      await check('fork', fork.stored, fork.inherited);
      if (phase === 'new-write') {
        const handle = await persistence.create({ version: 4, id: 'forward-only', createdAt: 3, isSeeded: false, cwd });
        await handle.append([{ type: 'workspace-root/change', seq: 0, time: 1, data: { cwd } }]); await handle.close();
      }
      if (phase === 'old-read-new') {
        // 必须由旧格式读取器明确拒绝新事件，缺文件、锁失败等不得算通过。
        await assert.rejects(async () => {
          const handle = await persistence.open('forward-only', 'read');
          try { await handle.read(); } finally { await handle.close(); }
        }, error => {
          const causes = [];
          for (let e = error; e && causes.length < 8; e = e.cause) causes.push(String(e.message));
          assert.match(causes.join(' | '), /event type "workspace-root\/change" \(seq 0\) unknown to this harness and not marked ignorable/i);
          return true;
        });
        result[compression + ':old-refuses-0.3-event'] = true;
      }
    } finally { await ctx.fiber.dispose(); }
  }
  console.log('RESULT ' + JSON.stringify(result));
}

if (process.argv[2] === '--worker') await worker(resolve(process.argv[3]), process.argv[4], process.argv[5]);
else {
  const args = Object.fromEntries(Array.from({ length: (process.argv.length - 2) / 2 }, (_, i) => [process.argv[2 + i * 2], process.argv[3 + i * 2]]));
  assert(args['--old'] && args['--new'], 'usage: --old RUNTIME --new RUNTIME');
  const root = await mkdtemp(join(tmpdir(), 'dsha-session-shapes-')), results = {};
  try {
    for (const [phase, runtime] of [['old-write', args['--old']], ['new-read', args['--new']], ['new-write', args['--new']], ['new-reopen', args['--new']], ['old-read-new', args['--old']]]) {
      const run = spawnSync(process.execPath, [script, '--worker', resolve(runtime), root, phase], { encoding: 'utf8', windowsHide: true, timeout: 120000, env: { ...process.env, DSH_HOME: join(root, 'home') } });
      assert.equal(run.status, 0, phase + ': ' + run.stdout + '\n' + run.stderr);
      results[phase] = JSON.parse(run.stdout.split('RESULT ')[1]);
    }
    for (const phase of ['new-read', 'new-write', 'new-reopen']) assert.deepEqual(results[phase], results['old-write'], phase + ' derives different visible messages');
    const refusal = Object.fromEntries(Object.entries(results['old-read-new']).filter(([key]) => key.includes('refuses')));
    assert.deepEqual(refusal, { 'none:old-refuses-0.3-event': true, 'zstd:old-refuses-0.3-event': true });
    console.log(JSON.stringify({ status: 'PASS', shapes: [...Object.keys(shapes()), 'fork'], compression: ['none', 'zstd'], files: (await readdir(root)).length, ...refusal }));
  } finally { await rm(root, { recursive: true, force: true }); }
}
