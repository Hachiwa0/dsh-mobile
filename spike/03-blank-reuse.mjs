// 03-blank-reuse.mjs — V3：空白会话复用语义（不调用模型）
// create{cwd} → A（空白）；create{cwd, sessionId:A} → 应返回 A；create{cwd} 再来一次 → 另一个空白 B
import { LOCAL, SPIKE_CWD, loadToken, rpc } from './lib.mjs';

const token = loadToken();
const create = (args) => rpc(LOCAL, token, 'session/create', { request: args });
const a = await create({ cwd: SPIKE_CWD });
if (!a.result?.ok) { console.error('create A failed', JSON.stringify(a)); process.exit(1); }
const idA = a.result.value.sessionId;
const again = await create({ cwd: SPIKE_CWD, sessionId: idA });
const idAgain = again.result?.value?.sessionId;
const b = await create({ cwd: SPIKE_CWD });
const idB = b.result?.value?.sessionId;
console.log(`A=${idA}`);
console.log(`create(sessionId=A) -> ${idAgain} ${idAgain === idA ? '(reused ✓)' : '(minted another ✗)'}`);
console.log(`create() again -> ${idB} ${idB !== idA && idB !== idAgain ? '(new blank ✓)' : '(unexpected same id!)'}`);
// 冲突：对 A 指定另一个 cwd → 预期 session/conflict（A 仍空白，但 cwd 不同）
const other = await create({ cwd: '/tmp', sessionId: idA });
console.log(`create(sessionId=A, cwd=/tmp) -> ${JSON.stringify(other.result).slice(0, 220)}`);
// 列表里 spike cwd 的空白会话数
const list = await rpc(LOCAL, token, 'session/list', { _request: {} });
const blanks = (list.result?.value?.items || []).filter((i) => i.blank && i.cwd === SPIKE_CWD);
console.log(`blank sessions in spike cwd now: ${blanks.length}`);
