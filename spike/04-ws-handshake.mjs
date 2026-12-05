// 04-ws-handshake.mjs — 零副作用：只完成 WS 握手，读取协商出的扩展与响应头，然后关闭
// 用法：node 04-ws-handshake.mjs [local|public]
import { createRequire } from 'node:module';
import { LOCAL, PUBLIC, loadToken } from './lib.mjs';
const require = createRequire('/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/package.json');
const WebSocket = require('ws');
const base = process.argv[2] === 'public' ? PUBLIC : LOCAL;
const ws = new WebSocket(base.replace(/^http/, 'ws') + '/api/remote.mux', {
  headers: { cookie: 'dg_token=' + loadToken() },
  perMessageDeflate: { threshold: 0 },
  handshakeTimeout: 15000,
});
ws.on('upgrade', (res) => {
  console.log(`[${process.argv[2] ?? 'local'}] 101=${res.statusCode} sec-websocket-extensions=${JSON.stringify(res.headers['sec-websocket-extensions'] ?? null)} sec-websocket-accept=${res.headers['sec-websocket-accept'] ? 'present' : 'MISSING'} server=${JSON.stringify(res.headers.server ?? null)} via=${JSON.stringify(res.headers.via ?? null)}`);
});
ws.on('open', () => { console.log('socket.extensions =', JSON.stringify(ws.socket.extensions)); ws.close(); });
ws.on('unexpected-response', (_r, res) => { console.log('unexpected response', res.statusCode); });
ws.on('error', (e) => { console.log('error', e.message); });
