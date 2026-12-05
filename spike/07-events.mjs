// 07-events.mjs — 验证「转发事件通道」是否可达（权限/追问功能的前提）。
// 只读：打开 $events 流看首帧；不发任何应答。令牌不打印。
import { LOCAL, loadToken, openStream, rpc } from './lib.mjs';

const token = loadToken();
const stream = openStream(LOCAL, token, '$events', {});
const timer = setTimeout(async () => {
  console.log('TIMEOUT: 3.5s 内没有收到任何帧');
  await stream.cancelStream();
  process.exit(0);
}, 3500);

for await (const ev of stream) {
  if (ev.kind === 'item') {
    const v = ev.value;
    console.log('ITEM type=', v?.type, 'event=', v?.event, 'error=', v?.error);
    if (v?.type === 'ready') {
      console.log('READY clientId?', typeof v.clientId, 'host keys:', Object.keys(v.host ?? {}));
      break;
    }
    if (v?.type === 'stream-error' || v?.error) break;
  } else {
    console.log('FRAME', JSON.stringify(ev).slice(0, 300));
    break;
  }
}
clearTimeout(timer);
await stream.cancelStream();

// 顺带看 $events/result 是否存在（不带 eventId，预期是参数错误而非 404）
const probe = await rpc(LOCAL, token, '$events/result', {});
console.log('RESULT-ENDPOINT http=', probe.http, 'envelope=', probe.envelope,
  'ok=', probe.result?.ok, 'code=', probe.result?.error?.code, 'msg=', (probe.result?.error?.message ?? '').slice(0, 120));
