# DSH Mobile — 协议事实（PROTOCOL）

> 收录三份 wire 事实来源（2026-12-05）：DESIGN-v0.4 附录 A（经网关 API 速查）、PLAN-05 线格式补充、原生对标差异。原始文件见 docs/plans/ 与 docs/archive/。

## 一、经网关的 API 速查（DESIGN-v0.4 附录 A）

## 附录 A：经网关的 API 速查

```
POST https://<your-gateway-host>/api/<ns>/<method>
  Cookie: dg_token=<令牌>     Content-Type: application/json
  {"type":"client-request","rpcId":"<uuid>","method":"<ns>/<method>","payload":{"args":{...}}}
← 200 {"type":"server-response","rpcId":"<uuid>","result":{"ok":true,"value":...}}
← 200 {...,"result":{"ok":false,"error":{"code","message","details"}}}
← 401 text/html  （网关令牌无效）

★ args 按 typert 描述符以参数名包装（0.2.2-rc.5 实测，缺名即报 args 字段不匹配）：
  session/list                                          → {"_request":{…}}
  create/prompt/follow/page/cancel/state/selectModel    → {"request":{…}}
  userQuestions/answer                                  → {"agent":…,"callId":…,"answer":…}
  session/modelCatalog                                  → {}（无参）
  commands/list（agent 域）                              → {"agentId":"<sessionId>"}（lookup 参数按 wire 名直传）
  commands/execute（agent 域）                           → {"agentId":"<sessionId>","line":"/compact","submittedAttachments":[]}
    · ok:true 无 value = 未知/畸形命令（admission miss，客户端可降级为普通 prompt）
    · value.result.kind: success|error（+ text）；/compact 在空白会话返回 "No compactable history yet."
  session/selectModel → {"request":{"sessionId","provider","model","reasoningEffort?"}}
    → value.selected；目录来自 session/modelCatalog：{default,routableProviders,groups:[{id,name,models:[{id,name,reasoning:{efforts:[{id,name}],defaultEffort}}]}],failures}

WSS wss://<your-gateway-host>/api/remote.mux   Cookie: dg_token=…
  ↑ {"type":"open","streamId":"s1","endpoint":"session/follow","payload":{"args":{"address":{"kind":"session","sessionId":"…"},"assistantStream":true,"maxMessages":50}}}
  ↓ {"type":"item","streamId":"s1","value":{"type":"snapshot","cursor":123,"records":[…],"hasMore":true,"projections":{…},"header":{…}}}
  ↓ {"type":"item","streamId":"s1","value":{"type":"assistant-stream","frame":{"type":"chunk","attemptId":"…","revision":1,"index":0,"time":…,"chunk":"…"}}}
  ↓ {"type":"item","streamId":"s1","value":{"type":"event","event":{"type":"assistant/message","seq":124,"time":…,"data":{…}}}}
  ↓ {"type":"error","streamId":"s1","error":{"code","message","details"}}   /   {"type":"end","streamId":"s1"}
```


## 二、线格式补充（PLAN-05）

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
- 追问提交 payload（已核实，原生 `dsh-client-ui-user-questions/src/client/QuestionComposer.tsx:384-394`，类型 `QuestionAnswer`）：
  `{ answers: [{ id, selected: string[], custom?: string }] }`；跳过 = `{ id, selected: [] }`（不带 custom）；单选题填自定义文本时 `selected` 置空、仅传 `custom`；多选题 `custom` 不传。
UI 规格：修改计划-v2 §14.1-14.2（审批卡在 composer 区上方一次一张；追问卡多问题逐个答）。

## prompt 图片内联（发送）
content 数组元素：{"type":"image","mediaType":"image/png|jpeg","data":"<base64>","name":"可选"}；文件：{"type":"file","receiptId":"…"}

## 版本策略
0.5.0（versionCode 5）。视觉/动效规格：修改计划-v2 §6.2 §7.2（12 条动效清单）§6.1（A 方案：DSH 结构 + DeepSeek 皮肤；不得使用 DeepSeek logo/名称）。

## 三、原生对标差异（20261205）

# 原生 DSH Web 客户端对标差异清单（2026-12-05）

对照源码：`@deepseek-ai/dsh@0.2.2-rc.5` node_modules 内的
`dsh-client-ui-workspace`（会话浏览器）、`dsh-client-ui-chat`（对话流）、
`dsh-client-ui-subagent`（子智能体）、`dsh-api-session-controller` /
`dsh-api-workspace-controller`（wire 契约）。安卓端现状：v0.5.1。

本文是"安卓端 ↔ 原生 Web"的差距总账。P0 = 本轮必做，P1 = 本轮尽量，
P2 = 记录在案、明确不做/暂缓。

---

## 0. wire 事实（本轮新确认，实现依赖）

| 事实 | 内容 | 出处 |
|---|---|---|
| `session/list` 条目 | `{agentAvailable, formatStatus?, sessionId, updatedAt, running, blank, parentSessionId?, origin?('subagent'), cwd?, projections?}` | dsh-api-session-controller/src/types.ts:154 |
| subagent 会话 | host 列表**本来就下发**（origin='subagent'，带 parentSessionId）；Web 端在浏览器里隐藏，标题从父会话 `subagentCatalog` 投影取 | service.ts projectList |
| `session/projections` | args `{sessionId}` → `{kind:'sequenced', values:{…, subagentCatalog:[{id,createdAt,mode:'one-shot'\|'continuable'\|'unknown'\|'external', label?, name?}], …}, asOfSeq}`；external 跳过 | manager.ts:351, dsh-subagent/catalog.ts |
| `session/search` | args `{query}` → `{items:[{sessionId, snippet≤240cp}], hasMore}`，上限 20 | manager.ts:472, types.ts:170 |
| `session/rename` | args `{sessionId, title}` → `{title, seq}` | session.ts:398 |
| `session/create` | args `{workspaceId?\|cwd?, sessionId?(复用 blank), agentPreset?}` → `{sessionId}` | ISessions.create |
| `session/fork` | args `{sessionId, atSeq?, increaseTitle?}` → 子会话 id | ISessions.fork |
| `workspace/follow` | mux 流：baseline `{items:WorkspaceView[], archivedSessionIds, pinnedSessionIds}`，增量 `{type: upsert{workspace}\|remove{workspaceId}\|order{workspaceIds}\|archived{ids}\|pinned{ids}\|replace{value}}` | workspace-controller types.ts:153 |
| `WorkspaceView` | `{workspaceId, path, title, sessionIds(手动序), createdAt, updatedAt}` | types.ts:14 |
| pin/archive | `workspace/pinSession {sessionId}` / `unpinSession` → `{pinnedSessionIds}`；`workspace/archiveSession {sessionId, stopActivity?}` / `unarchiveSession` | model.ts:196-236 |
| `tool/call` 事件 | `{turn, step, callId, name, arguments}` —— **带 turn 归属** | dsh-session/types.ts:369 |
| `command/run` | `{commandId, name, args?(rawInput), source}`（log-only，无 turn 包裹） | dsh-commands/types.ts:105 |
| `command/done` | `{commandId, kind:'success'\|'error', text?, sourceEventSeq?}` | 同上 |
| `compaction/summary` | `{compactionId, sourceCommandId?, summary:ContentBlock[], shadowedRange{start,end}, shadowedSeqs, shadowedTokenCount, provider}`（log-only） | dsh-compaction/types.ts:34 |
| 压缩检查点 | 紧随 summary 的 `user/message`，其 `source.kind == 'compact-checkpoint'` 且带 `compactionId`/`sourceCommandId` —— **不是普通用户消息** | dsh-compaction/checkpoint.ts:26 |
| trigger 行来源 | 非用户 `user/message`（source.kind ∈ goal/schedule/agent-message/team-message/subagent(+reason)/job/retry…）→ "收到执行请求/自动化任务/子任务状态更新…" | chat turn-trigger.ts |
| 活动分类 | 工具名→类别：read/read_image/glob/grep/*_inspect→search/write→write/edit|apply_patch→edit/bash|pwsh|exec_command|write_stdin|terminal_*→commands/run_code→code/web_search→webSearch/web_fetch→webFetch/subagent*→subagents/todo_write|*goal*→plan/ask_user_question|request_user_input→questions/其余→tools；无运行工具时取**最后一段 reasoning**→"正在分析请求" | chat process-activity.ts |
| 活动行文案 | 运行中"正在xxx"+` · `+detail（参数按 title/description/objective/task/task_name/name/question/questions/prompt/message/command/cmd/queries/query/pattern/url/uri/file_path/path/target/action/status 顺序取第一个非空，160 字符截断）；准备中"准备xxx"；完成后折叠标题"已xxx并执行了命令"式 top-3 组合 | locale.ts:8-58 |
| 防闪烁 | 每条活动标题最短显示 150ms（PROCESS_TITLE_MINIMUM_MS） | ChatGroupSeat.tsx:28 |
| 回合完成行 | turn closed → "已完成，用时 Xs"（aborted→"已停止"，error→"处理失败"），可折叠收起本回合过程 | TurnProcessNodeView.tsx |
| 压缩 UI | 运行中命令行 `compact · 正在压缩…`；落地后标记行"上下文已压缩"+ 展开摘要"已压缩 N 条历史记录（约 X tokens）" | CompactionItem.tsx, locale.ts:155 |
| 行状态优先级 | pendingInteraction(审批/计划评审/提问, warning) > running(ongoing) > 子智能体运行数 > completed 绿点 > idle | workspace Rows.tsx:380 |
| 列表过滤 | `origin=='subagent'` 隐藏；blank 只显示当前选中的那一条；归档按 filter（默认隐藏） | workspace tree.ts:229 |

---

## 1. 会话列表 / 管理

| # | 差异 | 级别 | 现状 → 目标 |
|---|---|---|---|
| A1 | **subagent 会话混在列表里** | P0 | 安卓不解析 origin，子会话当普通行显示 → 解析 origin/parentSessionId，过滤隐藏 |
| A2 | **空白会话一堆** | P0 | 不解析 blank 语义（解析了但没用）→ 只显示当前选中的 blank（作为"新会话"占位），其余隐藏 |
| A3 | **无会话分组** | P0 | 平铺列表 → `workspace/follow` mux 流取 WorkspaceView[]，按组分区；组头 title+count+展开/折叠+当前组高亮；无组会话落"未分组"桶（cwd basename 兜底标签） |
| A4 | **自定义命名看不见**（title 来自投影，匿名全部"未命名会话"） | P0 | displayTitle 规则：投影 title → cwd basename → sessionId 前缀；列表直读 entry.projections.values.title（已有）+ cwd |
| A5 | **无搜索** | P0 | 顶栏搜索按钮 → 搜索框：本地 title/cwd/id 子串 + `session/search` 内容搜索（防抖 300ms），结果行带 workspace 标签 + snippet，点开跳会话 |
| A6 | **无重命名/置顶/归档** | P0 | 长按行弹菜单：置顶/取消置顶、重命名（对话框 → session/rename）、归档/取消归档、复制会话 ID；置顶行带图钉且组内置顶区领先 |
| A7 | **行状态贫乏**（只有运行点） | P0 | 状态点分四态色（idle 灰/running 蓝/completed 绿/pending 橙）+ 文案；pendingInteraction：我们已有 InteractionCenter，把"等待审批/等待回答"映射到对应会话行 |
| A8 | **无子智能体运行计数** | P1 | 行尾"N 个子智能体运行中"：parent 的 subagent 行 running 计数（session/list 已含子行，直接数） |
| A9 | **新会话不复用 blank** | P0 | session/create 传当前 blank 的 sessionId（同 workspace 复用），否则新建 |
| A10 | **无 completed 绿点** | P1 | VM 跟踪非当前会话 running→stopped，落"已完成"绿点，打开该会话即清除 |
| A11 | 无归档过滤视图（仅看归档） | P2 | 不做；归档行默认隐藏 + 搜索可达（搜索命中归档行给"取消归档"入口） |
| A12 | workspace 创建/重命名/排序 | P2 | 不做（桌面能力；归档/置顶已覆盖管理诉求） |

## 2. 对话过程指示（"图标 思考/运行命令/编辑/正在压缩"）

| # | 差异 | 级别 | 现状 → 目标 |
|---|---|---|---|
| B1 | **无活动状态行**：原生流式时显示"[图标] 正在运行命令 · detail"，安卓只显示裸工具名行 | P0 | 新增 LiveProcessRail：从 draft（运行中 tool 累积器 + reasoning 尾段）推导 activity+detail，图标+中文文案+shimmer |
| B2 | **无防闪烁**：活动快速切换时标题抖动 | P0 | 150ms 最短显示（同原生 PROCESS_TITLE_MINIMUM_MS） |
| B3 | **无回合折叠**：原生回合结束后过程折叠为"已完成，用时 Xs"一行 | P0 | reducer 记录 tool/call 的 turn 归属；turn/end 后该回合工具行折叠进 ProcessGroup。**折叠行文案 = 原生 TurnProcessNodeView 的「已完成 / 已完成，用时 X秒」（aborted→"已停止"，error→"处理失败"）；活动摘要（top-3 类别组合"已读取文件并执行了命令"）是展开后的组头，分属两层**。推理段是组成员（process-groups.ts:158），回复段留在组外 |
| B4 | **/compact 无反馈**：命令 run/done 事件被丢弃；压缩检查点被当普通用户消息渲染成巨型指令气泡 | P0 | 新增事件：`command/run`→命令行"compact · 正在压缩…"（Running）；`command/done`→结算（success→收起为完成态，error→错误文案）；`source.kind=='compact-checkpoint'` 的 user/message → CompactionMarker 行"上下文已压缩 · 已压缩 N 条（约 X tokens）"，点开看 summary（配对 compaction/summary 的 shadowedSeqs.size/shadowedTokenCount/summary blocks） |
| B5 | **无 trigger 行**：goal/计划/定时/subagent 唤醒的回合开头原生有"自动化任务"等来源行，安卓静默丢弃 | P1 | `user/message` 且 source.kind 非 user/runtime-context 时按 kind 映射小行（goal→"继续执行目标"、schedule→"自动化任务"、subagent(+reason)→"子任务状态更新/已完成任务"、job→"后台任务状态更新"、agent-message→"收到任务消息"、retry+空 content→不显示） |
| B6 | 流式尾无用时（原生"深度求索中，用时 X ···"+鲸尾） | P1 | StreamingTail 加运行计时（turn/start 起算），保留呼吸光标 |
| B7 | reasoning 行"思考中…"文案已对齐 | — | 有依据：`domain/ChatModels.kt` 文案表与原生 locale 词典逐条核对（见审计报告 §3.6 对该表的正面评价）；不动 |
| B8 | 逐回合 usage 面板、消息级 fork/反馈 | P2 | 不做 |

## 3. 子智能体可见性

| # | 差异 | 级别 | 现状 → 目标 |
|---|---|---|---|
| C1 | **完全看不到会话的 subagent** | P0/P1 | 父会话顶栏加"子智能体"chip（数量=运行中数/总数）→ 底部弹层 SubagentSheet：`session/projections {sessionId}` 取 subagentCatalog（跳过 external），行=label/name+mode+createdAt+运行点；点行 → 只读查看 |
| C2 | 子会话只读查看 | P1 | 只读会话视图：session/page 拉 200 条 + follow 只读（无 composer、无交互应答），标题 lineage"父title › 子label"；返回父会话不丢状态 |
| C3 | 直接打开 subagent 会话（list 点不进，sheet 才能进） | P0 | 过滤后列表点不到子会话 = 原生行为一致 |
| C4 | 子会话 header lineage 链（多级父链） | P2 | 只做一级（父›子）；多级链不做 |
| C5 | 只读 composer 提示（"该子智能体暂为只读"） | P2 | 不做 |

## 4. 其他确认过无需改的

- ~~会话页主列表结构（user 气泡/助手平铺/工具行展开）形态已对标~~（**2026-12-06 审计撤回**：工具行无真实输出，见审计 §3.1）；
- ~~模型选择 sheet、审批/问题卡、附件、用量条 —— 已达标~~（**2026-12-06 审计撤回**：见 `docs/plans/原生对齐审计与重构方案-20261206.md` §3.1/§3.2——审批归属前提错误、工具行无真实输出；模型选择/附件/用量条未带证据，按未验证处理）
- `session/list` 的 `projections.values` sequenced 包装解析两种形态已正确；
- clientId 代际重投递设计正确（不动）。

## 5. 实现切分

- **fix-session**（A1-A9 + C1）：SessionSummary 扩展、过滤/分组纯函数（`domain/SessionDirectory.kt`）、VM workspace follow 流、SessionListScreen 重写（组头/搜索/菜单/徽标）、rename/pin/archive RPC、blank 复用、SubagentSheet。
- **fix-chat**（B1-B6 + C2）：SessionReducer 新事件（command/*、compaction/*、checkpoint、trigger、turn 归属）、ChatItem 新类型（ProcessGroup/CommandRow/CompactionMarker/TriggerRow）、LiveProcessRail + 折叠组 UI、只读会话视图。
