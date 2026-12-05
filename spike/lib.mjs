// dsh-android/spike/lib.mjs — 经 dsh-remote-gate 调用现有 DSH API 的最小客户端（M0 门禁用）
// 令牌只从 ~/dsh-remote-gate/config.json 读入内存，任何路径都不打印它。
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { randomUUID } from 'node:crypto';
import { homedir } from 'node:os';
import path from 'node:path';

// 复用 DSH 自带的 ws（避免 npm install；也用于验证 permessage-deflate）
const require = createRequire('/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/package.json');
const WebSocket = require('ws');

export const LOCAL = 'http://127.0.0.1:3088';
export const PUBLIC = 'https://dsh.chii.cloud';
export const SPIKE_CWD = path.resolve(new URL('..', import.meta.url).pathname, 'spike-ws');
export const GOLDEN_DIR = path.resolve(new URL('.', import.meta.url).pathname, 'golden');

export function loadToken() {
  return JSON.parse(readFileSync(path.join(homedir(), 'dsh-remote-gate', 'config.json'), 'utf8')).token;
}

export async function rpc(base, token, method, args = {}) {
  const res = await fetch(base + '/api/' + method, {
    method: 'POST',
    headers: { 'content-type': 'application/json', cookie: 'dg_token=' + token },
    body: JSON.stringify({ type: 'client-request', rpcId: randomUUID(), method, payload: { args } }),
    redirect: 'manual',
  });
  const ctype = res.headers.get('content-type') || '';
  if (!ctype.includes('json')) return { http: res.status, nonJson: ctype };
  const body = await res.json();
  return { http: res.status, envelope: body.type, result: body.result };
}

// 打开一条 mux 逻辑流；返回 async iterable（kind: item | end | closed | socket-error）
export function openStream(base, token, endpoint, args, { deflate = false } = {}) {
  const url = base.replace(/^http/, 'ws') + '/api/remote.mux';
  const ws = new WebSocket(url, {
    headers: { cookie: 'dg_token=' + token },
    perMessageDeflate: deflate ? { threshold: 0 } : false,
    handshakeTimeout: 20000,
  });
  const streamId = 's-' + randomUUID().slice(0, 8);
  const queue = [];
  let wake = null;
  let done = false;
  const push = (v) => { if (wake) { const w = wake; wake = null; w(v); } else queue.push(v); };
  const finish = (v) => { if (!done) { done = true; push(v); } };
  ws.on('message', (data) => {
    const m = JSON.parse(data.toString());
    if (m.streamId !== streamId) return;
    if (m.type === 'item') push({ kind: 'item', value: m.value });
    else if (m.type === 'error') finish({ kind: 'stream-error', error: m.error });
    else if (m.type === 'end') finish({ kind: 'end' });
  });
  ws.on('close', (code, reason) => finish({ kind: 'closed', code, reason: reason.toString() }));
  ws.on('error', (e) => finish({ kind: 'socket-error', message: e.message }));
  ws.on('open', () => {
    ws.send(JSON.stringify({ type: 'open', streamId, endpoint, payload: { args } }));
  });
  const it = {
    async next() {
      if (queue.length) return { value: queue.shift(), done: false };
      if (done) return { value: undefined, done: true };
      return new Promise((resolve) => { wake = (v) => resolve({ value: v, done: false }); });
    },
    async cancelStream() {
      try { ws.send(JSON.stringify({ type: 'cancel', streamId })); } catch { /* ignore */ }
      ws.close();
    },
    get extensions() { return ws.socket?.extensions || null; },
    get upgraded() { return ws.socket !== null; },
  };
  it[Symbol.asyncIterator] = () => it;
  return it;
}
