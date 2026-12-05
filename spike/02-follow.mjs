// 02-follow.mjs — M0 门禁：list → create（空白复用）→ follow(assistantStream) → prompt → 抓全部帧存 golden
// 用法：node 02-follow.mjs [local|public] [--deflate]
import { randomUUID } from 'node:crypto';
import { appendFileSync, mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { GOLDEN_DIR, LOCAL, PUBLIC, SPIKE_CWD, loadToken, openStream, rpc } from './lib.mjs';

const label = process.argv[2] === 'public' ? 'public' : 'local';
const deflate = process.argv.includes('--deflate');
const withTool = process.argv.includes('--tool');
const PROMPT = withTool ? '请用 bash 工具执行 `ls -la` 查看当前目录，然后只回复两个字：完成' : '请只回复一个字：好';
const base = label === 'public' ? PUBLIC : LOCAL;
const token = loadToken();
mkdirSync(SPIKE_CWD, { recursive: true });
mkdirSync(GOLDEN_DIR, { recursive: true });
const out = path.join(GOLDEN_DIR, `${label}${deflate ? '-deflate' : ''}${withTool ? '-tool' : ''}-follow.jsonl`);
writeFileSync(out, '');
const t0 = Date.now();
const log = (kind, obj) => appendFileSync(out, JSON.stringify({ t: Date.now() - t0, kind, ...obj }) + '\n');

// 1. list → 找本 cwd 的空白会话
const list = await rpc(base, token, 'session/list', { _request: {} });
if (!list.result?.ok) { console.error('list failed:', JSON.stringify(list)); process.exit(1); }
const items = list.result.value.items || [];
const blank = items.find((i) => i.blank && i.cwd === SPIKE_CWD);
console.log(`[${label}] sessions=${items.length} blank-in-spike-cwd=${blank ? blank.sessionId : 'none'}`);
log('list', { count: items.length, blank: blank?.sessionId ?? null });

// 2. create（有空白则带 sessionId 复用）
const created = await rpc(base, token, 'session/create', { request: blank ? { cwd: SPIKE_CWD, sessionId: blank.sessionId } : { cwd: SPIKE_CWD } });
if (!created.result?.ok) { console.error('create failed:', JSON.stringify(created)); process.exit(1); }
const sessionId = created.result.value.sessionId;
console.log(`[${label}] session=${sessionId} ${blank ? (sessionId === blank.sessionId ? '(reused ✓)' : '(server minted another!)') : '(new)'}`);
log('create', { requested: blank?.sessionId ?? null, returned: sessionId });

// 3. follow 流
const stream = openStream(base, token, 'session/follow', { request: {
  address: { kind: 'session', sessionId }, assistantStream: true, maxMessages: 20,
} }, { deflate });
let prompted = false;
const frameCounts = {};
const evTypes = {};
let lastSeq = 0;
const draftText = new Map(); // attemptId -> text（按出现顺序拼接，仅作 sanity）
let committedText = '';
let timedOut = false;
const timer = setTimeout(async () => {
  timedOut = true;
  const st = await rpc(base, token, 'session/state', { request: { sessionId } });
  console.log(`[${label}] timeout; session/state -> ${JSON.stringify(st.result?.value ?? st.result).slice(0, 400)}`);
  await rpc(base, token, 'session/cancel', { request: { sessionId } });
  stream.cancelStream();
}, 75_000);

for await (const frame of stream) {
  if (frame.kind !== 'item') { log('stream', frame); console.log(`[${label}] stream ${frame.kind}:`, JSON.stringify(frame).slice(0, 300)); break; }
  const v = frame.value;
  if (v.type === 'snapshot') {
    log('snapshot', { keys: Object.keys(v), cursor: v.cursor, records: v.records?.length, hasMore: v.hasMore, projections: Object.keys(v.projections || {}), headerKeys: Object.keys(v.header || {}) });
    console.log(`[${label}] snapshot cursor=${v.cursor} records=${v.records?.length} hasMore=${v.hasMore} extensions=${stream.extensions || 'none'}`);
    if (!prompted) {
      prompted = true;
      const r = await rpc(base, token, 'session/prompt', { request: {
        requestId: randomUUID(), sessionId, mode: 'queue',
        content: [{ type: 'text', text: PROMPT }], clientTimeZone: 'Asia/Shanghai',
      } });
      log('prompt', r);
      console.log(`[${label}] prompt -> ${JSON.stringify(r.result)}`);
    }
    continue;
  }
  if (v.type === 'assistant-stream') {
    const f = v.frame;
    frameCounts['as:' + f.type] = (frameCounts['as:' + f.type] || 0) + 1;
    log('assistant-stream', { frame: f });
    if (f.type === 'chunk') {
      const c = typeof f.chunk === 'string' ? f.chunk : (f.chunk?.text ?? JSON.stringify(f.chunk));
      draftText.set(f.attemptId, (draftText.get(f.attemptId) || '') + `[${f.index}/${f.revision}]${c}`);
    }
    if (f.type === 'end') console.log(`[${label}] assistant-stream end outcome=${JSON.stringify(f.outcome)}`);
    continue;
  }
  if (v.type === 'event') {
    const e = v.event;
    evTypes[e.type] = (evTypes[e.type] || 0) + 1;
    if (typeof e.seq === 'number') lastSeq = Math.max(lastSeq, e.seq);
    log('event', { event: e });
    if (e.type === 'assistant/message') {
      const content = e.data?.message?.content ?? e.data?.content ?? [];
      const txt = (Array.isArray(content) ? content : []).filter((c) => c.type === 'text').map((c) => c.text).join('');
      if (txt) { committedText = txt; console.log(`[${label}] committed assistant text=${JSON.stringify(txt)} seq=${e.seq}`); }
      console.log(`[${label}] assistant/message data keys=${Object.keys(e.data || {}).join(',')} content types=${(Array.isArray(content) ? content : []).map((c) => c.type).join(',')}`);
    }
    if (e.type === 'turn/end') { console.log(`[${label}] turn/end data=${JSON.stringify(e.data).slice(0, 240)}`); break; }
  }
}
clearTimeout(timer);
await stream.cancelStream();
console.log(`[${label}] frames=${JSON.stringify(frameCounts)} events=${JSON.stringify(evTypes)} lastSeq=${lastSeq}`);
console.log(`[${label}] draft tails:`, [...draftText.entries()].map(([k, v]) => `${k.slice(0, 8)}…len=${v.length} tail=${JSON.stringify(v.slice(-24))}`).join(' | ') || 'none');
console.log(`[${label}] committed=${JSON.stringify(committedText)} golden=${path.relative(process.cwd(), out)}`);
