# 0.5.0 实施补充（协议线格式，已全部实测 2026-12-05）

## session/page（历史向上分页）
args: {"request":{"address":{"kind":"session","sessionId":SID},"maxMessages":N,"turnWindow":{"minMessages":1,"minTurns":1},"beforeSeq":可选}}
→ value: {"cursor":n,"records":[{"type":"event","event":{type,seq,time,data}}],"hasMore":bool}
records 结构与 follow snapshot.records 相同（可复用 reducer 的 onEvent 折叠逻辑，注意 seq 去重已内置）。

## session/attachment（读回图片）
args: {"request":{"sessionId":SID,"attachment":{"attachmentId":"…","mediaType":"image/png|jpeg|webp|gif","bytes":N,"width":W,"height":H,"name"?:"…"}}}
→ value 待实测（预计含 base64 data）。mediaType 枚举：image/png/jpeg/webp/gif。

## fileUploads/upload（上传）
args: {"agentId":SID,"request":{"data":"<base64>","name":"可选"}} → value: {"receiptId","file"}

## $events（审批/追问，独立于 follow 的第二条 mux 流）
mux open {endpoint:"$events", payload:{args:{}}} → item: {type:"ready",clientId,host} | {type:"emit",event,args} | {type:"waterfall",event,eventId,agentId,request} | {type:"cancel",eventId}
事件名："approval/request"（request={toolName,callId?,reason?,displayReason?}）、"user-questions/request"（request 含问题组：多问题、multiSelect、选项、custom、intent 如 plan-review）
应答（unary）：POST /api/$events/result  args={"clientId","eventId","outcome":...}
- 审批：outcome={"kind":"result","value":"allowed-once"} 或 {"kind":"result","value":"rejected"}
- 追问：outcome={"kind":"result","value":{...答案 JSON...}}（参考 Web：{"answers":[{"id":"q1","selected":["A"],"custom":"…"}]}，以 Web 端 dsh-client-ui-user-questions 为准，答不上就传与 Web 完全相同的 JSON 结构）
UI 规格：修改计划-v2 §14.1-14.2（审批卡在 composer 区上方一次一张；追问卡多问题逐个答）。

## prompt 图片内联（发送）
content 数组元素：{"type":"image","mediaType":"image/png|jpeg","data":"<base64>","name":"可选"}；文件：{"type":"file","receiptId":"…"}

## 版本策略
0.5.0（versionCode 5）。视觉/动效规格：修改计划-v2 §6.2 §7.2（12 条动效清单）§6.1（A 方案：DSH 结构 + DeepSeek 皮肤；不得使用 DeepSeek logo/名称）。
