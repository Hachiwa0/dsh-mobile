// inspect-golden.mjs — 枚举 golden 文件里的 chunk 类型、事件 source/surfaceOp（只读分析）
import { readFileSync } from 'node:fs';
const file = process.argv[2] || 'golden/local-follow.jsonl';
const L = readFileSync(file, 'utf8').trim().split('\n').map((l) => JSON.parse(l));
const ct = {};
for (const r of L) {
  if (r.kind === 'assistant-stream' && r.frame.type === 'chunk') {
    const k = r.frame.chunk.type;
    ct[k] = (ct[k] || 0) + 1;
    if (ct[k] === 1) console.log('chunk', k, '=>', JSON.stringify(r.frame.chunk).slice(0, 240));
  }
}
console.log('chunk type counts:', JSON.stringify(ct));
const seen = new Set();
for (const r of L) {
  if (r.kind !== 'event') continue;
  const e = r.event;
  const k = e.type + ' src=' + (e.data?.source?.kind ?? '-') + ' op=' + (e.surfaceOp ?? '-');
  if (!seen.has(k)) {
    seen.add(k);
    console.log('event', k, '| data keys:', Object.keys(e.data || {}).join(','), '| source:', JSON.stringify(e.data?.source ?? null).slice(0, 140));
  }
}
console.log('snapshot.assistantStream =', L.find((r) => r.kind === 'snapshot')?.assistantStream);
console.log('end frame:', JSON.stringify(L.find((r) => r.kind === 'assistant-stream' && r.frame.type === 'end')?.frame));
const as = L.filter((r) => r.kind === 'assistant-stream' && r.frame.type === 'chunk' && r.frame.chunk.type === 'text-delta');
console.log('text-delta concatenation:', JSON.stringify(as.map((r) => r.frame.chunk.text).join('')));
