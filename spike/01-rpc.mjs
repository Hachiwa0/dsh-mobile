// 01-rpc.mjs — 配对校验：用 dg_token 调 session/list，本机网关与公网各一次
import { loadToken, rpc, LOCAL, PUBLIC } from './lib.mjs';

const token = loadToken();
for (const [label, base] of [['local', LOCAL], ['public', PUBLIC]]) {
  const t = Date.now();
  const r = await rpc(base, token, 'session/list', { _request: {} });
  const ms = Date.now() - t;
  if (r.result?.ok) {
    const items = r.result.value.items || [];
    const blanks = items.filter((i) => i.blank).length;
    console.log(`[${label}] http=${r.http} envelope=${r.envelope} ok sessions=${items.length} blank=${blanks} ${ms}ms`);
    console.log(`[${label}] item keys:`, Object.keys(items[0] || {}).join(','));
  } else {
    console.log(`[${label}] http=${r.http} envelope=${r.envelope} nonJson=${r.nonJson ?? ''} result=${JSON.stringify(r.result)} ${ms}ms`);
  }
}
// 错误令牌：预期 401（HTML 页），且不计入网关限流（只有错 ?t= 才计数）
const bad = await rpc(LOCAL, 'x'.repeat(24), 'session/list');
console.log(`[bad-token] http=${bad.http} nonJson=${bad.nonJson ?? ''}`);
