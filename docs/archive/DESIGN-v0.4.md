> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

# DSH Mobile — 安卓客户端技术设计 v0.4

**状态**: 设计稿 v0.4（替代 v0.3；事实依据见 `DESIGN-REVIEW.md`、本文 §1）
**方向（用户拍板）**: **原生界面继承 DSH 的设计语言**（同一套 token、同一套组件形态，只做手机尺寸适配）；轻量；**只调用现有 DSH API**；重点解决渲染流畅度与插件渲染；**基于已有的 `<your-gateway-host>` 转发（`~/dsh-remote-gate`）**
**技术栈**: Kotlin + Jetpack Compose（Material 3 仅作骨架，token 全部换成 DSH 的）；OkHttp + kotlinx.serialization；WebView 仅用于 UI 插件面板
**对接**: `https://<your-gateway-host>`（nginx → SSH 反向隧道 → `dsh-remote-gate` :3088 → `dsh web` 127.0.0.1:3080，DSH 0.2.2-rc.5）
**日期**: 2026-12-04
**本轮范围**: 仅设计。不安装 SDK、不建工程、不改 DSH profile、不改网关；待拍板后动手。

---

## 0. 一句话架构

**一个原生 Compose App，看起来就是 DSH（黑/白反色主按钮、deepseek 蓝强调、14px/24px 正文、28px 圆角 composer、右对齐淡蓝用户气泡、平铺助手消息、24px 工具折叠行），用 `dg_token` 经你的网关直接调用 DSH 现有 `session/*` API 与 mux 流；UI 插件面板用 WebView 渲染。**

与 v0.2 的区别：不要伴随插件、不碰 `/connect`、不要 `mobile/*`；与 v0.3 的区别：不是 WebView 壳。

---

## 1. 已核实的基础

路径：`NM` = `/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/`；`TH` = `NM/dsh-client-ui-theme/src`；★ 为主线亲自核对。

### 1.1 网关（`~/dsh-remote-gate`，不改）

| 事实 | 证据 |
|---|---|
| `GET /?t=<token>` → 302 `/` + `Set-Cookie: dg_token=<token>; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000[; Secure]`。**Cookie 值就是令牌本身** | `gateway.mjs:729-743` ★ |
| 无效/缺失 `dg_token` → 401 页；令牌错误全局 30 次/分钟限流（不按 IP） | `gateway.mjs:731-732, 748` ★；AGENTS.md 约束 1 |
| 网关自持 DSH 的 `dsh-auth-*`（启动 token 由 `start.mjs` 抓取落 `.dsh-web-token`，网关自己换、缓存 10 min、401 时重放）；**客户端永不接触** | AGENTS.md 约束 12 |
| `/api/*` 与 WS `/api/remote.mux`（裸 TCP 管道）经网关转发，Host/Origin 重写为 `127.0.0.1:3080`；`/api` 的 401 原样回给客户端 | `gateway.mjs:756-777`；AGENTS.md 约束 12③ |
| 远端实测：`/` 401、`/connect` 401、WS Upgrade 探测 **403**（Upgrade 已被转发）；nginx **无 HSTS**；HTTP/2；Let's Encrypt；隧道吞吐 ~160 KB/s | d1 探测 |
| `$events` 转发白名单：`api-session/status`、`goal/activation-changed`、`schedule/changed`；完成事件名 `turn/end`（`reason.kind`）已查明但不转发给浏览器 | AGENTS.md v2 待办 |

### 1.2 DSH 协议真源（经网关后手机需要实现的全部）

| 项 | 值 | 证据 |
|---|---|---|
| unary | `POST /api/<ns>/<m>`，body `{type:'client-request', rpcId, method, payload:{args}}` → `{type:'server-response', rpcId, result}`；业务错误 HTTP 200 + `result.ok=false` | `NM/dsh-client-connection/src/client/rpc.ts:40-57` ★ |
| mux 帧 | 上行 `open{type,streamId,endpoint,payload}` / `item{…,value?}` / `end` / `cancel`；下行 `item{…,value}` / `error{…,error}` / `end` | `NM/dsh-api-gateway/src/stream-protocol.ts:234-257` |
| 限制 | inbox 262144 B；Ping 2000 ms，miss≥2 断；deflate level 1，≥1024 字符才压 | `dsh-api-gateway/src/index.ts:149-150`；`stream-server.ts:42, 328-330` |
| `session/create` | `{workspaceId?\|cwd?, sessionId?, agentPreset?}` → `{sessionId, agentPreset?}`；reusable = 无 `turn/start`；传 id 但非空白 → **静默另建**；cwd 冲突 → `session/conflict` | `NM/dsh-api-session-controller/lib/typert.host.js:302-312`；`lib/index.js:322-371` |
| `session/prompt` | `{requestId, sessionId, mode:'queue'\|'steer', content:[{type:'text',text}\|{type:'image',…}\|{type:'file',receiptId}], clientTimeZone?}` → `{accepted:true}` | `typert.host.js:2417` |
| `session/follow`（stream） | `{address:{kind:'session',sessionId}, assistantStream:true, maxMessages?, turnWindow?}` → 首帧 `{type:'snapshot', header, cursor, records, hasMore, projections}` → `{type:'event', event}` / `{type:'assistant-stream', frame}`。**无游标重入** | `typert.host.js:349-367, 369-677`；`index.js:2578-2631` |
| assistant-stream 帧 | `frame:{type:'chunk', attemptId, revision, index, time, chunk}`；`end` 带 `outcome:{kind:'committed', eventType, seq}` | `typert.host.js:648-677` |
| 事件行 | `{type, seq, time, data}`；type：`user/message`、`assistant/message`（`data.stream: AssistantStreamRecord[]`，字段 `texts/args/chunk`）、`tool/call{callId,name,arguments}`、`tool/result{message,error?,meta?}`、`step/start|end`、`turn/start|end`、`session/title`… | 会话日志样本 + `typert.host.js:3663` |
| `session/page` | 同 follow 参数 + `throughSeq`/`beforeSeq`，**只向后翻**，默认 50 条 | `typert.host.js:1007-1042`；`index.js:1286-1316, 2093-2100` |
| `session/state` | `{cursor, active, running, queue, pendingInput:['approval'\|'question'\|'other']}` | `typert.host.js:985-996` |
| `userQuestions/answer` | `{agent, callId, answer:{answers:[{id, selected:string[], custom?}]}}` → boolean（在 `dsh-user-questions` 包） | `NM/dsh-user-questions/lib/typert.host.js:48-118` |
| Web 端空白复用 | `createInWorkspace`：找 `blank && cwd===workspace.path` 的会话以该 id 调 create；返回 id≠请求 id 则刷新 | `NM/dsh-client-ui-workspace/src/client/navigation.ts:226-254` |
| 构建标识 | `window.__DSH_BOOT__.rev`（客户端 bundle 修订号，HTML 内） | `NM/dsh-client-modules/src/client/manifest.ts:94`；`src/index.ts:635` |
| 无版本端点 | `$events.ready` 只有 `host.home` | `stream-protocol.ts:28-39` ★ |

### 1.3 DSH 设计语言（e1 提取，供 §3 继承）

调色板：`TH/styles/design-platform.css`（`body` = light，`body[data-ds-dark-theme]` = dark；行号 light / dark）。

| token | light | dark | 行 |
|---|---|---|---|
| `bg-base` | `#FFFFFF` | `rgb(21,21,23)` | 177 / 329 |
| `bg-layer-1/2/3` | `#FFF` | bluish-875/850/800 | 181-183 / 333-335 |
| `label-primary` | `rgb(15,17,21)` | `rgb(249,250,251)` | 259 / 411 |
| `label-secondary` | `rgb(97,102,107)` | `rgb(207,211,214)` | 260 / 412 |
| `label-tertiary` | `rgb(129,133,140)` | `rgb(173,178,184)` | 262 / 414 |
| `label-caption` | `rgb(173,178,184)` | `rgb(129,133,140)` | 250 / 402 |
| **`brand-primary`（主按钮）** | `rgb(15,17,21)` 近黑 | `rgb(249,250,251)` 近白 | 203 / 355 |
| **`brand-primary-new`（强调蓝）** | `rgb(65,118,230)` | `rgb(86,134,254)` | 202 / 354 |
| `link` / `state-business-primary` | `rgb(65,118,230)` | `rgb(122,170,255)` | 264, 277 / 416, 429 |
| `border-l1/l2/l3/l4` | `rgba(0,0,0,.04/.1/.12/.16)` | `rgba(255,255,255,.06/.12/.16/.2)` | 195-199 / 347-351 |
| `specific-bubble`（用户气泡） | `rgb(237,243,254)` | `rgb(44,44,46)` | 309 / 461 |
| `markdown-code-block` / `inline-code` | `rgb(249,250,251)` / `rgb(250,250,250)` | `rgb(27,27,28)` / `rgb(44,44,46)` | 267-270 / 419-422 |
| `specific-input-major`（composer） | `#FFF` | `rgb(44,44,46)` | 314 / 465 |
| `specific-sidebar-fill` / `nav-item-active` | `rgb(249,250,251)` / `rgb(235,238,242)` | `rgb(27,27,28)` / `rgb(53,54,56)` | 320-322 / ~472 |
| `menu-surface-fill` | `rgba(252,253,254,.7)` | `rgba(48,49,54,.64)` | 316 / 467 |
| `state-error / success / warn / done` | `rgb(236,19,19)` / `rgb(34,197,94)` / amber-500 / violet-600 | 同 / 同 / 同 / violet-400 | 287-295 / 439 |

字体与形状：正文系统栈（非 Inter），品牌字 Montserrat（`TH/styles/montserrat-*.woff2`，OFL），代码 `SF Mono / JetBrains Mono / Fira Code / Consolas`（`TH/styles/base.css:6-23`）；正文 **14px / 行高 24px**，次级 13px，代码 11px（`TH/theme-settings.ts:57-60`；`MessageItem.module.css:24`；`AssistantMarkdown.module.css:13`）；圆角 **xs 4 / sm 8 / md 12 / lg 16 / xl 20 / panel 28**；动效 `cubic-bezier(.4,0,.2,1)`，100/200/300 ms（`base.css:14-23`）；DPR 感知 0.5px 细线（`TH/client/styles.ts:39-42`）。

组件形态（e1 §2）：
- **会话侧栏**：纵向栈，`padding 6px 8px`，行 12px 内边距，头部控件 28×28 radius-sm（`NM/dsh-client-ui-sidebar/src/client/SidebarRoot.module.css:10-29`）。
- **用户消息**：右对齐**气泡**，宽 `min(70.2% 内容宽, 82%)`，无头像（`NM/dsh-client-ui-chat/src/client/chat/MessageItem.module.css:3-21`）。
- **助手消息**：**平铺无气泡**；reasoning 折叠为 24px 单行，正文缩进 22px，流式时右侧 48px 渐隐（`ReasoningRow.module.css:6-22, 59-61`）。
- **Composer**：28px 圆角卡片，`input-major` 填充，软阴影 + 0.5px border-l2，顶部文字区 + 底部按钮 dock（gap 12px），移动端字号 ≥16px（`NM/dsh-client-ui-conversation/src/client/skeleton/InputBar.module.css:13-92`）。
- **模型 chip**：28px 高，radius-sm，padding `0 4px 0 8px`，菜单毛玻璃（`NM/dsh-client-ui-model-selection/src/client/ModelSelect.module.css:7-29`）。
- **工具行**：24px 单行 `[16px leading] title 13px/24 [2×2 圆点] 摘要截断`，错误用 4px 圆点徽标（`NM/dsh-client-ui-tool/src/client/tool/components/ToolRow.module.css:1-20, 64-69`）。
- **审批卡**：宽 = 内容宽，radius-xl(20)，padding `10px 16px`（`NM/dsh-client-ui-approval/src/client/ApprovalPanel.module.css:10-24`）；追问卡 max-height 360、radius-lg。
- 品牌资产：`NM/dsh-web-frontend/dist/favicon.svg`、`icon-192.png`、`icon-512.png`、`icon-maskable-512.png`（MIT 仓库）。

### 1.4 WebView 边界（仅插件面板相关）

File System Access / Web Share / Notifications 在 WebView 不可用；`window.open` 默认静默失败；`<input type=file>` 需 `onShowFileChooser`；ESM/WebGL2/deflate/现代 CSS 可用（d2）。

---

## 2. 架构与模块图

```
┌────────────────────────── Android app（Kotlin + Compose，单 Activity）──────────────────────────┐
│ design/        DshTheme（§3 token → Compose）、DshTypography、DshShapes、Motion、hairline         │
│ feature/sessions  ModalNavigationDrawer（左缘侧滑）+ 会话列表（blank 折叠、cwd 分组）               │
│ feature/chat      LazyColumn：UserBubble / AssistantBlock / ReasoningDisclosure / ToolRow /        │
│                   ApprovalCard / AskQuestionCard / ComposerCard（模型 chip、推理档位、附件、停止）   │
│ feature/pairing   扫码 / 粘贴 ?t= 链接 → 校验 → 存令牌                                            │
│ feature/plugins   WebView 面板（全屏 sheet；仅 UI 插件与长尾页）                                 │
│ feature/notify    可选前台服务：$events + session/state → 本地通知                               │
│ core/protocol     GatewayAuth（dg_token）· RpcClient（信封）· MuxSocket（7 帧）· 重连状态机        │
│ core/session      SessionApi（list/create/follow/page/state/prompt/cancel/answer/model）           │
│                   DraftAssembler（assistant-stream 重组与 committed 对账）· BlankReuse             │
│ core/data         ServerProfile（Keystore AES-GCM + DataStore）· HistoryCache（Room）· Settings     │
└──────────────────────────────┬───────────────────────────────────────────────────────────────────┘
                 HTTPS/WSS  │ Cookie: dg_token=…（OkHttp CookieJar；WebView 面板用 CookieManager 注入）
┌─────────────────────────────▼──────────── dsh-remote-gate（现有，不改）────────────────────────────┐
│ 令牌认证 · 自持 dsh-auth-* · Host/Origin 重写 · WS 裸管道 · 限流                                 │
└─────────────────────────────┬────────────────────────────────────────────────────────────────────┘
                              ▼ 127.0.0.1:3080
                         dsh web（--profile web）—— /api/session/* · /api/remote.mux · /plugins/*（UI 插件）
```

---

## 3. UI 继承：token → Compose

```kotlin
// design/DshTheme.kt（值来自 §1.3）
data class DshColors(bgBase, bgLayer, labelPrimary, labelSecondary, labelTertiary, caption,
                     brandPrimary /*黑/白反色主按钮*/, accentBlue, link, borderL2,
                     userBubble, codeBlockBg, inlineCodeBg, inputMajor, sidebarFill, sidebarActive,
                     menuSurface, error, success, warn, done)
val Light = DshColors(bgBase=0xFFFFFFFF, labelPrimary=0xFF0F1115, labelSecondary=0xFF61666B, labelTertiary=0xFF81858C,
  caption=0xFFADB2B8, brandPrimary=0xFF0F1115, accentBlue=0xFF4176E6, link=0xFF4176E6, borderL2=0x1A000000,
  userBubble=0xFFEDF3FE, codeBlockBg=0xFFF9FAFB, inlineCodeBg=0xFFFAFAFA, inputMajor=0xFFFFFFFF,
  sidebarFill=0xFFF9FAFB, sidebarActive=0xFFEBEEF2, menuSurface=0xB3FCFDFE, error=0xFFEC1313, success=0xFF22C55E,
  warn=0xFFF59E0B, done=0xFF7C3AED)
val Dark  = DshColors(bgBase=0xFF151517, labelPrimary=0xFFF9FAFB, labelSecondary=0xFFCFD3D6, labelTertiary=0xFFADB2B8,
  caption=0xFF81858C, brandPrimary=0xFFF9FAFB, accentBlue=0xFF5686FE, link=0xFF7AAAFF, borderL2=0x1FFFFFFF,
  userBubble=0xFF2C2C2E, codeBlockBg=0xFF1B1B1C, inlineCodeBg=0xFF2C2C2E, inputMajor=0xFF2C2C2E,
  sidebarFill=0xFF1B1B1C, sidebarActive=0xFF353638, menuSurface=0xA3303136, error=0xFFEC1313, success=0xFF22C55E,
  warn=0xFFF59E0B, done=0xFFA78BFA)
// Typography：bodyLarge 14sp/24sp；bodyMedium 13sp/20sp；code 11sp（JetBrains Mono 回退 monospace）；标题 Montserrat（OFL，可选）
// Shapes：small 8 · medium 12 · large 16 · extraLarge 20 · composer 28
// Motion：CubicBezierEasing(0.4f,0f,0.2f,1f)，100/200/300 ms；跟随系统"移除动画"置 0
// Material3 映射：primary = brandPrimary（黑/白），tertiary/secondaryContainer = accentBlue；不要把 primary 设成蓝
```

**手机尺寸适配（只改尺寸，不改形态）**：
| DSH 桌面 | 手机 |
|---|---|
| 内容宽 `clamp(680px, 64%, 920px)` | 全宽 − 16dp×2 边距 |
| 侧栏常驻 | `ModalNavigationDrawer`，左缘右滑拉出；顶部左上角入口兜底 |
| 用户气泡 `min(70.2%, 82%)` | 同比例，max 82% 屏宽 |
| Composer 28px 圆角卡 + 按钮 dock | 同形态；`imePadding()` 避让；按钮触控区 ≥48dp（视觉保持 24–28dp） |
| 24px 工具行 / reasoning 行 | 同高，整行可点，触控区纵向扩展到 40dp |
| 设置/文件树等页面 | **不重写**：WebView 面板（§5） |
| 0.5px 细线 | `Modifier.border(0.5.dp)`（Compose 支持）或 1dp + border token alpha |

Markdown：mikepenz/multiplatform-markdown-renderer 的 Streaming 状态（只重解析不稳定尾部）+ 自定义颜色（代码块 `codeBlockBg`、行内代码 `inlineCodeBg`、链接 `link`）、`-code` 模块用 Highlights 做代码高亮。

---

## 4. 协议层设计（全部为现有 DSH API）

### 4.1 配对与凭据
1. 桌面网关面板（127.0.0.1:3089）二维码 = `https://<your-gateway-host>/?t=<token>`；手机扫码 / 粘贴 / 手输（域名校验 https，允许 lan 模式 http）。
2. 校验：`GET {base}/api/session/modelCatalog`（或任一轻量 unary）带 `Cookie: dg_token=<token>` → 信封 `ok=true` 即配对成功；**401 HTML 页 = 令牌无效**（勿重试，网关 30 次/分钟限流）。
3. 存储：令牌 Keystore AES-256-GCM + DataStore（`EncryptedSharedPreferences` 已弃用）；`allowBackup=false`。OkHttp `CookieJar` 按服务器注入；WebView 面板用 `CookieManager.setCookie(base, "dg_token=…; Path=/; Secure; HttpOnly; SameSite=Lax")` + `flush()`。
4. 吊销 = 面板轮换令牌（全设备）；App 收 401 → 重新配对遮罩。

### 4.2 传输
- `RpcClient.call(ns, method, args)`：POST 信封，`rpcId=UUID`；HTTP 200 + `ok:false` → `DshError(code, message, details)`；HTTP 401 → `GatewayUnauthorized`；其他非 200 → 传输错误。
- `MuxSocket`：单条 WSS；`open(endpoint, args)` → `Flow<MuxFrame>`；`cancel(streamId)`；按 `streamId` 路由；单帧 ≤256 KB；OkHttp 默认协商 `permessage-deflate`（端到端经网关裸管道生效，V2 验证）。
- 重连：指数退避 500 ms→10 s + 抖动；网络不可用挂起；重连后重开 follow。

### 4.3 会话语义（`core/session`）
- **空白复用**：`open(cwd)`：`session/list` → 找 `blank && cwd==目标` → `session/create{sessionId, cwd}`；返回 id≠请求 → 刷新列表（镜像 `createInWorkspace`）。
- **follow**：`session/follow{address, assistantStream:true, maxMessages:50}` → 首帧 snapshot 写入 Room（按 seq）→ 后续 `event` 追加；`assistant-stream` 帧进 `DraftAssembler`。
- **DraftAssembler**：键 `attemptId`；按 `revision` 覆盖、按 `index` 拼接 `chunk`（文本/推理/工具参数分别缓冲）；`end.outcome.committed` → 等待对应 `seq` 的 `assistant/message` 事件到达后用其正文整段替换草稿；`end` 非 committed（中断/放弃）→ 丢弃草稿。真源 `typert.host.js:648-677`；**M0 用抓到的真实帧做 golden 测试**。
- **向上翻历史**：`session/page{beforeSeq}`；**重连**：重新 follow → snapshot.cursor 与本地最后 seq 对账（缺补、多截）。
- **状态**：`session/observeState`（stream）或 `session/state` 轮询 → `running` 驱动停止按钮；`pendingInput` 驱动审批/追问卡。
- **发送**：`session/prompt{requestId=UUID, sessionId, mode:'queue', content:[{type:'text',text}], clientTimeZone}`；附件：`session/attachment` 上传得 `receiptId`（bytes codec，V9）。
- **审批/追问**：`userQuestions/answer{agent=sessionId, callId, answer}`。
- **模型**：`session/modelCatalog` → chip；`session/selectModel`。

### 4.4 版本感知（无版本端点的替代）
- 配对/启动时 `GET {base}/`（带 dg_token）解析 HTML 中的 `__DSH_BOOT__` 取 `rev`（`NM/dsh-client-modules/src/client/manifest.ts:94`）：首次记录为"已验证基线"；之后 `rev` 变化 → 设置页显示"DSH 已更新（未验证）"，不阻断。
- M0 契约测试固定对 rc.5 抓取的帧；升级指南（`docs/upgrade-guide/README.md`）出现 session/remote 相关条目时重跑。

---

## 5. 插件渲染（WebView 面板，范围最小化）

- **原生**：会话列表、对话、composer、工具/审批/追问卡、模型切换、配对、设置的服务器/外观页。
- **WebView 面板**：UI 插件（React client 模块，经 `/plugins/??<pkg>/client.js` 加载）、文件浏览、DrawIO/终端、凭据/账户页、插件详情。
- 面板实现（androidx.webkit 1.17.1）：全屏 sheet；`CookieManager` 注入 `dg_token`；`setSupportMultipleWindows(true)` + `onCreateWindow`；`onShowFileChooser`；`DownloadListener`（显式带 Cookie）；`onShowCustomView`；`addDocumentStartJavaScript` 注入 `Notification`/`navigator.share` 垫片 → bridge；`setAlgorithmicDarkeningAllowed(false)`；原生 insets 处理状态栏/IME。
- 可选：Host 装 `dsh-web-mobile`（MIT）让面板内也获得窄屏布局（用户暂不装，面板先按桌面布局显示）。
- 深链到具体插件路由：未验证 DSH 前端是否支持 URL 直达某面板（V8）。

---

## 6. 流畅度

| 项 | 措施 |
|---|---|
| 流式渲染 | `LazyColumn` 稳定 key（seq/attemptId）；mikepenz Streaming 只重解析尾块；每帧只更新最后一条消息的 state（`derivedStateOf` 隔离）；大代码块折叠 |
| 重组隔离 | 事件 → 不可变领域模型 → `StateFlow`；工具行/气泡为 `@Stable` |
| 返回/手势 | 抽屉手势（`ModalNavigationDrawer` 的 `gesturesEnabled`）；预测性返回用 Compose `PredictiveBackHandler` |
| 键盘 | `imePadding()` + `windowSoftInputMode=adjustResize` |
| 字号 | 跟随系统字号（DSH Web 端有字号设置，App 同样提供三档） |
| 启动 | 冷启动先渲染本地 Room 缓存，再对账；无 SW 依赖 |
| 构建 | R8 全模式 + Baseline Profile |

---

## 7. 安全

| 项 | 设计 |
|---|---|
| 凭据 | 仅 `dg_token`（1 年 HttpOnly/Secure，由网关签发）；DSH 启动 token 与 `dsh-auth-*` 不下发；Keystore AES-GCM + DataStore；`allowBackup=false`；可选 BiometricPrompt 应用锁 |
| 吊销 | 面板轮换（全设备）；App "清除本机数据" |
| TLS | 系统信任 + Let's Encrypt；**不做 pinning**（LE 证书 60–90 天轮换，SPKI pin 会周期性失效）；建议 VPS nginx 加 HSTS |
| 明文 | 仅 lan 模式（`http://IP:3088`）且 host 为私网字面量时允许；公网强制 https |
| WebView | 关 file/content 访问；bridge 仅网关 origin；`setSafeBrowsingEnabled(true)`；外链 Custom Tabs |
| 日志 | 令牌、Cookie、对话正文一律脱敏；不记录 `?t=` URL |
| 权限 | 相机（扫码）、通知、前台服务（可选）、网络状态 |

---

## 8. 原生增强

- **分享到 DSH**：`ACTION_SEND`（text/plain、text/x-uri）→ 选目标会话 → `open()`/`session/prompt`。
- **通知（可选）**：前台服务 `open('$events')` → `api-session/status` → `session/state` → `running` true→false 发"完成"、`pendingInput` 非空发"待审批"。需网关持有的 dsh Cookie 为 `interactions=answer`（未验证，V10）；无 GMS 推送；省电限制在各厂商设置页引导。
- **多服务器**：`ServerProfile` 多条（不同机器的网关）；同一机器 lan/公网两个入口为两条（`dg_token` 按 authority 绑定）。
- **离线缓存**：Room 存已拉取事件；离线只读，发送禁用。

---

## 9. 构建

JDK 21（本机 `/usr/lib/jvm/java-21-openjdk-amd64`）；SDK platform-35/build-tools 35/cmdline-tools（`~/Android/Sdk`）；Gradle 8.9（`~/.local/gradle-8.9`，腾讯镜像 zip）；AGP 8.7.3；Kotlin 2.0.21。**WSL2 网络怪癖（实测，详见 ENV-BASELINE.md §4）**：① 本内核上 Java IPv4 回环监听会被 RST，Gradle 守护进程只有绑 `[::1]` 才能握手 → `org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8 -Djava.net.preferIPv6Addresses=true`（3.8 GiB 机器给 2g 会被 OOM kill）；客户端侧再带同款 `JDK_JAVA_OPTIONS`。② preferIPv6Addresses 使 JVM 对真 AAAA 域名（Cloudflare/Fastly 的 repo.maven.apache.org、plugins.gradle.org、腾讯镜像）连接报"网络不可达"且不回退 → 仓库必须用 v4-mapped 解析的域名：`dl.google.com/dl/android/maven2` + `maven.aliyun.com/repository/{public,gradle-plugin}`（见 settings.gradle.kts）。依赖（均 Apache-2.0）：OkHttp、kotlinx.serialization、Compose/M3/Navigation、mikepenz markdown-renderer(-code)、Coil3、androidx.webkit、androidx.browser、zxing-core + CameraX、DataStore、Room。预计 APK 8–12 MB（Compose 运行时为主；比 WebView 壳重，换原生手势/通知/流式体验）。

---

## 10. 里程碑

| 阶段 | 内容 | 完成标志 |
|---|---|---|
| **M0 门禁（1 天）** | a. 协议 spike（Kotlin 或 Node）：`?t=` 配对 → `session/list` → `open` 复用 → `follow(assistantStream)` → `prompt` → 抓全部帧存 golden；经网关验证 WS/deflate；b. `DshTheme` + 静态 ComposerCard/UserBubble/AssistantBlock/ToolRow 预览，与 Web GUI 并排比对 | a. 脚本完成一轮流式对话并产出 golden 文件；b. 四个组件视觉与 DSH 一致（仅尺寸不同） |
| M1 聊天核心 | 抽屉 + 列表；对话页流式；DraftAssembler；停止；重连对账；审批/追问卡；模型 chip | 真机完成一轮含工具调用的对话，断网重连无重复/缺失 |
| M2 插件与增强 | WebView 面板；分享到 DSH；通知（可选）；附件；Room 缓存 | 插件面板可用；分享/通知可达 |
| M3 收尾 | 设置页（服务器/外观/字号）、a11y/i18n、平板/横屏、R8 + Baseline Profile | 无 P1 缺陷 |

---

## 11. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| assistant-stream 重组语义在 Kotlin 里出错 | 流式显示错乱 | M0 golden 测试；先只支持文本 chunk，推理/工具参数随后 |
| DSH 升级破坏 `session/*` 语义 | App 失效 | `__DSH_BOOT__.rev` 变化提示；契约测试随升级指南重跑；协议层独立模块 |
| 经网关的 WS/deflate 行为异常 | 流不通 | V2；必要时关闭 deflate 扩展 |
| 网关 dsh Cookie 过期/重放 | 偶发 401 | 网关已处理重放；App 对 401 区分"网关令牌失效"与"上游会话未就绪"（后者重试一次） |
| 隧道吞吐低 | 首屏慢 | follow `maxMessages:50`；Room 缓存先渲染 |
| 通知链路不满足 | 通知不可用 | V10；退化为打开 App 时轮询 `session/state` |
| 插件面板桌面布局 | 体验差 | 可选装 `dsh-web-mobile`；面板仅占少数场景 |
| Compose 体积 | APK 8–12 MB | R8；不引入多余库 |
| 本机 3.8 GiB 内存 + Java 25 | 构建失败 | toolchain 锁 17；限堆；关并行 |

---

## 12. 验证清单

| # | 项 | 方法 | 通过标准 |
|---|---|---|---|
| V1 | `?t=` 配对 | 带 `dg_token` 调 `session/modelCatalog` | 信封 `ok:true`；错误令牌得 401 HTML |
| V2 | 经网关 WS | `open $events` 与 `session/follow`，带/不带 deflate | 收到 `ready`/snapshot；流持续 >2 min 不断 |
| V3 | 空白复用 | 对同 cwd 连续两次 `open` | 第二次返回同一 sessionId |
| V4 | DraftAssembler | 用 M0 golden 帧回放 | 草稿与最终 `assistant/message` 文本一致；中断场景丢弃草稿 |
| V5 | 重连对账 | 流式中断网 10 s 再恢复 | 无重复、无缺失 |
| V6 | 审批/追问 | 触发 approval 与 question | 卡片出现；`userQuestions/answer` 返回 true |
| V7 | `rev` 提取 | 解析 `/` HTML 的 `__DSH_BOOT__` | 得到 `rev` 字符串 |
| V8 | 插件面板 | WebView 注入 `dg_token` 打开 `/` | 免登录；插件页渲染；记录能否 URL 直达 |
| V9 | 附件 | `session/attachment` 上传 | `receiptId` 可用于 `prompt` |
| V10 | 通知链路 | `$events` + `session/state` | 收到 `api-session/status`；`pendingInput` 可读 |
| V11 | 分享进来 | 系统分享到 App | 消息出现在目标会话 |
| V12 | 令牌轮换 | 面板轮换后打开 App | 401 → 重新配对 |
| V13 | 主题比对 | 四个组件截图并排 Web GUI | 颜色/圆角/字号一致 |
| V14 | 本机构建 | `assembleDebug` | 30 分钟内产出，无 OOM |
| V15 | HSTS | `curl -I` | VPS nginx 下发（可选） |

---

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

## 附录 B：与 v0.2/v0.3 的关系
- v0.2 的 `mobile/*` 伴随插件、`/connect` 直连、`session/page` 补拉：**不采用**（改为经网关 + 现有 API + 重新 follow 对账）。
- v0.3 的 WebView 配置清单：**仅保留给插件面板**（§5）。
- v0.2 的 Keystore 存储、构建环境、流式 Markdown 选型：**沿用**。
