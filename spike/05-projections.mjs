// 05-projections.mjs — 只读探针：对既有会话 follow（不开新轮次），打印快照里的
// tokenUsage / contextPressure / sessionStats 投影，确认 M1 的用量小部件数据源。
// 用法: node 05-projections.mjs [local|public] [n=3]
import { rpc, openStream, loadToken, LOCAL, PUBLIC } from './lib.mjs';

const base = process.argv[2] === 'public' ? PUBLIC : LOCAL;
const takeN = Number(process.argv[3] || 3);
const token = loadToken();

const list = await rpc(base, token, 'session/list', { _request: {} });
if (!list.result?.ok) { console.error('session/list failed:', JSON.stringify(list)); process.exit(1); }
const items = list.result.value?.items ?? [];
console.log('sessions:', items.length);
console.log('sample session keys:', Object.keys(items[0] ?? {}));

const pick = items.filter(s => !s.running).slice(0, takeN);
for (const s of pick) {
  const sessionId = s.sessionId ?? s.id;
  console.log('\n=== follow', sessionId, '| title:', JSON.stringify(s.projections?.values?.title ?? null), '===');
  const stream = openStream(base, token, 'session/follow', {
    request: { address: { kind: 'session', sessionId }, assistantStream: true, maxMessages: 1 },
  });
  for await (const f of stream) {
    if (f.kind === 'item') {
      const v = f.value;
      if (v.type === 'snapshot') {
        console.log('snapshot keys:', Object.keys(v));
        const proj = v.projections?.values ?? {};
        console.log('projection values keys:', Object.keys(proj));
        for (const k of ['tokenUsage', 'contextPressure', 'contextBreakdown', 'sessionStats', 'title', 'modelSelection']) {
          if (proj[k] !== undefined) console.log(`  ${k}:`, JSON.stringify(proj[k]).slice(0, 400));
        }
        console.log('records:', (v.records ?? []).length, 'header keys:', Object.keys(v.header ?? {}));
        const rec = (v.records ?? [])[0];
        if (rec) console.log('record[0]:', JSON.stringify(rec).slice(0, 500));
      } else {
        console.log('frame:', v.type);
      }
      // 拿到快照就撤：不开新轮次
      await stream.cancelStream();
      break;
    } else {
      console.log('stream end:', f.kind, JSON.stringify(f.error ?? f.code ?? ''));
      break;
    }
  }
}
