// dsh-android/spike/06-commands.mjs — 探明 commands/list・commands/execute・session/modelCatalog 的线格式
// 只读为主；execute 仅作用于本探针新建的空白 scratch 会话。
import { rpc, openStream, loadToken, LOCAL } from './lib.mjs';

const token = loadToken();
const base = LOCAL;
const log = (label, v) => console.log('##', label, JSON.stringify(v, null, 1).slice(0, 1200));

// 1) 空白 scratch 会话
const created = await rpc(base, token, 'session/create', { request: {} });
const sid = created.result?.value?.sessionId;
console.log('scratch sid =', sid, 'ok =', created.result?.ok !== false);

// 2) commands/list 的 agentId 线格式（只读）
log('list agentId', await rpc(base, token, 'commands/list', { agentId: sid }));
log('list agent', await rpc(base, token, 'commands/list', { agent: sid }));
log('list empty', await rpc(base, token, 'commands/list', {}));

// 3) session/modelCatalog（模型选择器数据源）
log('modelCatalog {}', await rpc(base, token, 'session/modelCatalog', {}));

// 4) commands/execute：空白会话上跑 /compact（无历史，预期快速成功或 no-op 错误）
log('execute /compact', await rpc(base, token, 'commands/execute',
  { agentId: sid, line: '/compact', submittedAttachments: [] }));
// 未知命令的 admission miss 形态（undefined value？还是 error？）
log('execute /nope', await rpc(base, token, 'commands/execute',
  { agentId: sid, line: '/nope', submittedAttachments: [] }));
