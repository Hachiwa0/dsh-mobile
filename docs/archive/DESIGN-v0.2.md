> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

# DSH Mobile — 安卓客户端技术设计 v0.2

> **已过时（superseded）**：用户已拍板"继承 DSH Web UI、基于 `<your-gateway-host>`/`dsh-remote-gate` 的 Web 壳"路线，本文的伴随插件 `mobile/*` 与 Compose 聊天核心不再采用；现行设计见 [DESIGN-v0.3.md](DESIGN-v0.3.md)。§3 协议事实、§6 安全、§10 构建环境仍有效。

**状态**: 设计稿 v0.2（替代 v0.1；事实依据见 `DESIGN-REVIEW.md`）
**目标平台**: Android（Kotlin + Jetpack Compose），minSdk 29 / targetSdk 35
**对接服务端**: DeepSeek Harness (DSH) `--profile web`，首版 pin `0.2.2-rc.5`
**日期**: 2026-12-04
**本轮范围**: 仅设计。不安装 SDK、不创建工程、不改 DSH profile；待拍板后动手。

---

## 0. 相对 v0.1 的变更摘要

| 主题 | v0.1 | v0.2 | 依据 |
|---|---|---|---|
| 复用评估 | "无现成项目，自研" | 先评估 dsh-Go / Whaleness，再决定自研；自研时借鉴其协议实现 | REVIEW Q1 |
| 架构 | 原生直连私有 mux 协议 | **原生 + DSH 侧伴随插件 `dsh-mobile-bridge` 暴露版本化 `mobile/*` API**；WebView 壳当天出包兜底 | REVIEW Q2/Q3 |
| 权限模型 | "App 是 API caller" | 手机持有 **owner 凭据**，安全设计按此重写 | REVIEW Q4 |
| 版本握手 | `$events.ready` 读版本（不可行） | `mobile/hello → {apiVersion, dshVersion, capabilities}`；无插件/不兼容 → 降级 Web 壳 | REVIEW Q4 |
| 断线恢复 | `session/page` 补拉 | 重新 `mobile/watch` 取 snapshot + `cursor` 对账；`page` 仅向后翻历史 | REVIEW Q3 |
| 空白会话复用 | 未提 | **服务端封装**在 `mobile/open`，手机不感知 | REVIEW Q3 |
| Cookie 存储 | EncryptedSharedPreferences（已弃用） | Android Keystore AES-256-GCM + DataStore | REVIEW Q4 |
| 流式 Markdown | 自研增量解析 | mikepenz multiplatform-markdown-renderer Streaming 状态 | REVIEW Q8 |
| 里程碑 | M0 脚本验证 → M1 出 APK | M0 = Web 壳 APK **当天可用** + 插件门禁并行 | REVIEW Q9 |
| 构建环境 | 镜像为主 | 直连可达，镜像备选；toolchain 锁 JDK 17/21 | REVIEW Q5 |

---

## 1. 目标与非目标

### 目标
- 原生聊天核心：会话列表（左缘侧滑抽屉）、流式回复、Markdown/代码块、停止、审批/追问卡片、模型切换。
- 通知：长任务完成、待审批/待追问（前台服务 + 本地通知）。
- 分享到 DSH：系统 `ACTION_SEND` 文本/链接 → 新建或选定会话。
- 多服务器配置；同一服务器 LAN/公网两个 authority 自动切换。
- 已拉取历史的离线缓存（Room），对话本身不离线。
- WebView 壳：兜底一切未原生化的功能（设置、凭据、文件、插件面板），也是 M0 的首个可用版本。
- 局域网直连与公网 TLS（反代）两种连接形态。

### 非目标（首版）
- iOS（KMP 可后续评估）。
- 离线发起对话（DSH Web GUI 亦无 service worker）。
- TWA（无法注入 Cookie、需 assetlinks.json 而 DSH 未提供）。
- 直连私有 mux 协议的原生实现——仅作为**降级研究项**，不进首版。
- 按设备吊销凭据（DSH 现有机制只能全局吊销；见 §6.3）。

---

## 2. 现有生态与复用决策

| 项目 | License | 复用方式 |
|---|---|---|
| [ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go) | AGPL-3.0（`sdk/`、`examples/` MIT） | **仅参考**：`packages/dsh_client/`（Dart，DSH Web API 客户端）可作协议对照；不拷贝代码 |
| [Clarklevis1995/dsh-mobile](https://github.com/Clarklevis1995/dsh-mobile)（Whaleness） | MIT（子代理读 LICENSE） | **fork 候选**：Kotlin/Compose/OkHttp 技术栈一致；但依赖 `dsh-plugin-mobile-gateway`，其协议/维护状态未验证 |
| [WNLUO/dsh-mobile-plugin](https://github.com/WNLUO/dsh-mobile-plugin) | 未验证 | 参考 `/api/mobile/v1` 的 API 设计与出站通知思路 |
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) | AGPL-3.0 | 仅参考交互与 SSE 分层；不拷贝 |
| 官方 `deepseek-ai/deepseek-harness` | MIT | 可取 `dsh-typert-generator` 源码（未随 npm 发布）；升级指南为版本兼容依据 |

**决策门（需用户拍板）**: 若 Whaleness 的网关插件协议稳定且维护活跃，fork 它比自研更快；否则按本文自研。本文后续按"自研 + 伴随插件"撰写。

---

## 3. 服务器侧事实（已核实，替换 v0.1 §3）

路径前缀 `NM` = `/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/`；★ 为主线亲自核对。

| 事实 | 值 | 证据 |
|---|---|---|
| 启动 URL | 根由 `--public-url` 决定，未设时为绑定地址（loopback 默认 `127.0.0.1`）；`?token=` 只在 `GET /` 接受 | `dsh-web-app/README.md:81,83`；`dsh-client-connection/README.md:41` |
| 启动 token | 32 字节随机、进程内 WeakMap、**非一次性**、重启轮换 | `dsh-client-connection/src/browser-auth.ts:61-67, 22` |
| 非页面客户端握手 | `GET /connect?token=…&interactions=answer\|none`（缺省 `none`；重复/非法 → 400）→ **302 `./api/remote.mux` + 直接 `Set-Cookie`** | `browser-auth.ts:320-326, 339-346` |
| Cookie | name `dsh-auth-` + sha256(authority)；`Max-Age; Path=/; Expires; HttpOnly; SameSite=Strict`；HTTPS 监听追加 `Secure`；host-only；默认 **30 天**（`cookieMaxAgeDays`）；值为 HMAC 签名 JSON（v2 含 PeerId） | `browser-auth.ts:36-39, 116-118, 138-139` ★；`src/index.ts:115` |
| 签名密钥 | 持久化于 `$DSH_HOME/.credentials.yaml`（`client-connection/browser-session`）；删除/替换 ⇒ 全部 Cookie 失效 | `dsh-client-connection/README.md:43` |
| Peer 主体 | **`{kind:'owner'}`**，`interactions` 仅决定能否收 `$events` | `src/rpc-host.ts:170` ★ |
| Host 栅栏 | 精确匹配 `host[:port]`；loopback 或绑定 IP 字面量免 trusted-host；有 `Origin` 时须同 authority；`sec-fetch-site: cross-site` 拒绝；失败 403 | `src/api-request-trust.ts:134-150`；`rpc-host.ts:182-183` |
| `--host 0.0.0.0` | 显式拒绝 | `dsh-web-app/src/startup.ts:95-96` |
| `--public-url` | 仅"广告"，不给信任；浏览器可见 authority 仍需 `--trusted-host` | `dsh-web-app/README.md:83` |
| unary 传输 | `POST /api/<ns>/<method>`，body `{type:'client-request', rpcId, method, payload:{args}}` → `{type:'server-response', rpcId, result}`；业务错误 HTTP 200 + `result={ok:false,error:{code,message,details}}` | `src/client/rpc.ts:40-57` ★ |
| mux 帧 | 上行 `open{type,streamId,endpoint,payload}` / `item{type,streamId,value?}` / `end` / `cancel`；下行 `item{…,value}` / `error{…,error}` / `end`；流 id 字段 `streamId`；纯 JSON 文本 | `dsh-api-gateway/src/stream-protocol.ts:234-257` |
| 限制 | inbox 262144 B（`gateway/uplink-overflow`）；Ping 2000 ms，miss ≥2 terminate；deflate level 1，出站 ≥1024 字符才压 | `dsh-api-gateway/src/index.ts:149-150`；`stream-server.ts:42, 328-330` |
| `$events.ready` | `{type:'ready', clientId, host:{home}}`，**无版本号** | `stream-protocol.ts:27-39` ★ |
| Web GUI | 有 `manifest.webmanifest`（standalone），无 service worker，无 assetlinks.json | `dsh-web-frontend/dist/manifest.webmanifest:1-28` |
| 插件扩展 | `class X extends TypertRemoteService { super(ctx,'ns') @Remote('m') }` + `package.json exports["./typert"]` → loader 自动注册 → gateway 分派；owner 直通 | `dsh-host-plugin-inventory/src/index.ts:51-56,70`；`package.json:16-27`；`dsh-api-remote-access/README.md:27` |
| typert 产物 | `/* Generated by @deepseek-ai/dsh-typert-generator from FaceModel */`，纯 zod + `createTypertRemoteInfo` + `export const TYPERT`；generator 未随 npm 发布；39 个包带此文件 | `dsh-host-plugin-inventory/lib/typert.host.js:1,46-83` ★ |

---

## 4. 架构决策

### 4.1 候选架构

- **A 纯原生直连**（v0.1）：Kotlin 直接实现 `/connect`、unary 信封、mux 帧、`session/*` 语义（assistant-stream 重组、snapshot/cursor 对账、空白复用）。
- **B Web 壳 + 渐进原生化**：WebView 承载全部 Web GUI，逐步把高频页换成原生。
- **C′ 原生 + DSH 侧伴随插件 + WebView 兜底**（推荐）：DSH Host 安装 `dsh-mobile-bridge` bundle，暴露稳定、版本化的 `mobile/*`；原生只实现通用传输（信封 + 7 种帧）+ `mobile/*` 语义；其余功能走 WebView。

### 4.2 统一维度对比

| 维度 | A 纯原生直连 | B Web 壳 | C′ 伴随插件（推荐） |
|---|---|---|---|
| 首版成本 | 高（协议逆向 + 全部语义） | 极低（≈1 天） | 中（壳 1 天 + 插件 ≈2–3 天 + 原生核心） |
| 长期成本 | 每次升级追 Kotlin DTO 与语义 | 低，但原生化部分仍要补 | 插件随 Host 升级改 TS（有类型、进程内），APK 稳定 |
| 协议断裂风险 | **高**：无版本握手，断即不可用 | 低 | 低：`mobile/hello` 握手 + `apiVersion` 兼容区间；不兼容自动降级壳 |
| 体验 | 上限高 | 中：无原生手势/通知/分享 | 高：核心原生，长尾走壳 |
| 维护 | 高 | 低 | 中低 |
| 安全面 | 手机直接持有 owner Cookie（与 A/B 相同） | 同 | 同；**插件不扩大权限**（owner 直通），但需审计插件代码 |
| 安装前提 | 无 | 无 | Host 需装 bundle（用户即 Host 主人） |
| 社区先例 | dsh-Go（`dsh_client`） | dsh-pocket / kelai141 | Whaleness、WNLUO、saya-ch、dsh-bridge |

**推荐 C′，并把 B 的壳作为 M0 交付**。理由：(1) 私有协议的语义复杂度（assistant-stream 重组、无游标重入、空白复用静默另建、信封错误结构）落在有类型的 TS 里比落在 Kotlin 里便宜得多；(2) 版本握手只能靠插件提供；(3) 壳当天可用，消除了"协议不通即延期"的风险。

### 4.3 模块图

```
┌──────────────────────── Android app（Kotlin + Compose，单 Activity）────────────────────────┐
│ feature/pairing   扫码/粘贴 → GET /connect → Cookie 入库；校验 URL 不是 127.0.0.1           │
│ feature/sessions  ModalNavigationDrawer + 列表（blank 折叠、归档分组）                        │
│ feature/chat      流式（mikepenz Streaming）、工具卡、审批/追问卡、停止                       │
│ feature/notify    前台服务持 watch 流 → 本地通知（完成 / 待审批）                              │
│ feature/share     ACTION_SEND → mobile/open + mobile/send                                     │
│ feature/webshell  WebView 面板（M0 即完整可用；兜底设置/凭据/文件/插件 UI）                    │
│ core/mobile       MobileApi（typed）+ 归一化领域模型 + 事件 → UI state                        │
│ core/bridge       Cookie(Keystore+DataStore) · unary 信封 · mux 帧编解码 · 重连 · hello 握手 │
│ core/data         ServerProfiles · HistoryCache(Room) · Settings(DataStore)                   │
│ design            Material 3 主题 / 排版 / a11y / i18n                                        │
└──────────────────────────────┬─────────────────────────────────────────────────────────────┘
                 HTTPS/WSS  │ Cookie: dsh-auth-<sha256(authority)>
┌─────────────────────────────▼──────────────────────── DSH Host（--profile web）──────────────┐
│ dsh-api-gateway  POST /api/<ns>/<m> · WS /api/remote.mux · remoteAccess（owner 直通）          │
│ dsh-mobile-bridge（伴随 bundle，TS）                                                         │
│   ├ typert.host.js  手写 zod + createTypertRemoteInfo（或用官方 generator 生成）              │
│   ├ index.js        class MobileBridge extends TypertRemoteService(ctx,'mobile') @Remote(...) │
│   ├ reassembly      订阅 sessionController follow(assistantStream:true) → delta/commit 归一化 │
│   ├ blank-reuse     open 时复用 cwd 下无 turn/start 的空白会话（镜像 Web 端 createInWorkspace）│
│   └ hello           {apiVersion, dshVersion, capabilities}                                   │
│ sessionController / userQuestions / modelCatalog（进程内调用，不经 wire）                       │
└──────────────────────────────────────────────────────────────────────────────────────────────┘
tools/export-schema   Node：import TYPERT → z.toJSONSchema → kotlinx.serialization DTO
tools/contract-test   Node：对本地 dsh 跑 mobile/* 全集（CI 与 M0 门禁复用）
```

---

## 5. 协议层设计

### 5.1 `mobile/*` API（伴随插件，`apiVersion: 1`）

全部经 gateway：unary 走 POST 信封，stream 走 mux 逻辑流。手机只依赖下表。

| 方法 | kind | args → result | 服务端封装的私有细节 |
|---|---|---|---|
| `mobile/hello` | unary | `{}` → `{apiVersion:1, dshVersion, capabilities:string[], interactions}` | 读 CLI 包版本；能力位驱动客户端 feature flag |
| `mobile/sessions` | unary | `{query?}` → `{items:[{sessionId,title,cwd,blank,archived,agentPreset,updatedAt}]}` | `session/list` + `session/search`；owner 不需要权限过滤 |
| `mobile/open` | unary | `{cwd?, agentPreset?, title?}` → `{sessionId, reused:boolean}` | **空白复用**：在该 cwd 找 `blank` 会话并以该 id 调 `session/create`；cwd 冲突映射为 `mobile/conflict` |
| `mobile/history` | unary | `{sessionId, beforeSeq?, maxMessages?=50}` → `{cursor, records:MobileEvent[], hasMore}` | `session/page`（只向后翻）；记录归一化为 MobileEvent |
| `mobile/watch` | **stream** | `{sessionId}` → 首帧 `{type:'snapshot', cursor, records, state:{running,pendingInput}}`；此后 `{type:'delta', attemptId, index, text}` / `{type:'commit', seq, text}` / `{type:'event', seq, time, event:MobileEvent}` / `{type:'state', …}` / `{type:'ping'}` | 订阅 `session/follow(assistantStream:true)`；**在 Host 侧完成 assistant-stream 帧重组与 committed 对账**，并以 `session/observeState` 合并 `state` 帧 |
| `mobile/send` | unary | `{sessionId, requestId, text, attachments?:[{receiptId}], mode?:'queue'\|'steer'}` → `{accepted:true}` | `session/prompt`（`requestId` 客户端铸造；`content` 数组构造） |
| `mobile/cancel` | unary | `{sessionId}` → `{accepted:true}` | `session/cancel` |
| `mobile/answer` | unary | `{sessionId, callId, answers:[{id, selected:string[], custom?}]}` → `boolean` | `userQuestions/answer`（自动补 `agent=sessionId`）；审批类 intent 映射 approve/reject |
| `mobile/models` / `mobile/selectModel` | unary | `{sessionId}` → catalog；`{sessionId, model}` → ok | `session/modelCatalog` / `session/selectModel` |
| `mobile/attachment` | unary | multipart → `{receiptId}` | 复用 gateway 的 bytes codec（实现期核对；`rpc-host.ts:381-391`） |

**MobileEvent**（归一化，手机不认识 `assistant/message.data.stream`）：`{seq, time, kind:'user'\|'assistant'\|'tool-call'\|'tool-result'\|'system'\|'turn-start'\|'turn-end'\|'title', …}`；assistant 的文本已在服务端拼好。

### 5.2 传输层（Kotlin `core/bridge`，与具体业务无关）

- **握手**：`GET {base}/connect?token=…&interactions=answer`，`followRedirects=false`，取 `Set-Cookie` 与 302 Location；禁止重定向到其他 authority。
- **unary**：POST 信封；`rpcId` 用 UUID；解析 `server-response`；`result.ok=false` → `MobileError(code, message, details)`；HTTP 非 200 仅视为传输失败。
- **mux**：单条 WSS；客户端维护 `streamId → channel`；`open` 后收 `item(value)` / `error` / `end`；取消发 `cancel`；上行 `item` 仅附件类需要（首版不用）；单帧 ≤ 256 KB 自检；**不启用**二进制帧。
- **压缩**：OkHttp 默认协商 `permessage-deflate`；若低端机解压卡顿，可按 v0.1 §9 的降级（不带扩展）关闭。
- **重连**：指数退避 500 ms→10 s + 抖动；`ConnectivityManager` 不可用即挂起；重连后重放 `hello`，再重开 `watch`。

### 5.3 版本握手与降级

```
启动/重连 → mobile/hello
 ├─ 404 / 端点不存在           → 无插件：进入「壳模式」，横幅提示安装 dsh-mobile-bridge（附一键复制 dsh plugin 命令）
 ├─ apiVersion 主版本 ≠ 1      → 不兼容：壳模式 + 提示升级插件或 APK
 ├─ apiVersion 主版本 = 1      → 原生模式；capabilities 决定功能开关（如 notify / share / attachments）
 └─ dshVersion 不在已验证区间   → 允许使用，但标记「未验证版本」，设置页可查
```
- APK 内置 `verifiedDshVersions: ["0.2.2-rc.5"]`；升级指南（`docs/upgrade-guide/README.md`）出现新条目时扩充。
- 不做 `$events` 依赖；`interactions=answer` 仅为将来接收转发事件保留。
- **降级矩阵**：无插件 → 壳；插件在但 `mobile/watch` 失败 → 单会话切壳 + 重试；`mobile/open` 冲突 → 提示切换 cwd。

### 5.4 空白会话复用

**结论：复刻，但放在插件里**。`mobile/open` 镜像 `dsh-client-ui-workspace/src/client/navigation.ts:226-254` 的 `createInWorkspace`：优先复用同 cwd 的 `blank` 会话；`session/create` 返回 id ≠ 请求 id 时视为"被拒绝的空白"并刷新列表。手机端只会看到 `reused:true/false`。

### 5.5 断线恢复

- 重连 → `mobile/watch` 新 snapshot（含 `cursor` 与 `records`）→ 与本地 Room 中该会话最后 `seq` 对账：缺的补、多的截断（服务端重算）→ 继续。
- 向上翻历史 → `mobile/history(beforeSeq)`；向下（更新方向）**不做**分页，靠 snapshot。
- UI：重连期间顶部状态条；`state.running` 驱动"停止"按钮显隐。

### 5.6 DTO 生成

- 构建期 Node 脚本 `tools/export-schema`：`import` 各包 `TYPERT`，触发 Zod 工厂，`z.toJSONSchema()` → 汇总为 `schema/mobile.json` → 生成 `core/mobile/dto/*.kt`（`kotlinx.serialization`，`@SerialName`，`oneOf` 手工映射 sealed class）。
- 阻塞点：`session/follow` result 的 JSON Schema 未内联（`typert.host.js:2114` `jsonSchemaError`）——`mobile/*` 自己的 schema 由插件手写，不受影响。
- DTO 入库前走 `strictCodec` 等价的字段校验；未知字段忽略但记日志。

---

## 6. 安全设计

### 6.1 配对与启动 token
- 二维码内容 = 启动 URL（`{base}?token=…`）；桌面端**按需显示**，不常驻；提示勿投屏/截图。
- 手机扫码后立即 `GET /connect`，只持久化 Cookie，**不保存 token**。
- 配对成功后提示"重启 `dsh web` 使启动 token 失效"；Cookie 因签名密钥持久化而继续有效（推论，V4 验证）。
- 校验扫码得到的 host 不是 `127.0.0.1`/`localhost`（未设 `--public-url` 时的默认），允许手改。

### 6.2 Cookie 与数据存储
- Keystore 生成 AES-256-GCM 密钥（`KeyGenParameterSpec`，`PURPOSE_ENCRYPT\|DECRYPT`，强硬件backing 可选），密文 + 随机 IV 存 DataStore（Preferences）；按 authority 隔离，多条并存。
- `android:allowBackup="false"` + `dataExtractionRules` 排除全部 DataStore/Room。
- 可选：应用锁（`BiometricPrompt`），默认关。
- 不使用 `EncryptedSharedPreferences`（已弃用）。

### 6.3 吊销
- 现状：仅能轮换 `.credentials.yaml` 的 grant 记录 ⇒ 全设备失效。
- 首版：设置页提供"撤销本机凭据"（删除本地 Cookie）；文档说明全局吊销方法。
- 后续（插件能力）：`mobile/revokePeer` 按 PeerId 拒绝——需网关级 denylist，列为研究项。

### 6.4 TLS 与 pinning
- 公网：系统信任 + OkHttp `CertificatePinner`（SPKI，含 backup pin）；用户可选"信任自签"（仅 LAN，显式开关，存 fingerprint）。
- WebView 面板 **无法 pin**（androidx.webkit 无此能力）：文档化残余风险；设置项"仅 LAN 下允许面板访问非 pin 站点"。
- HSTS 不依赖；`cleartext` 策略见 6.5。

### 6.5 明文只放行局域网
- NSC：base `cleartextTrafficPermitted="false"`；若 NSC 不支持 IP 字面量 domain-config（未验证），则改为 base `true` 并在应用层强制。
- OkHttp：自定义 `ConnectionSpec` 选择——仅当 host 是 RFC1918/ULA/link-local **字面量**时允许 CLEARTEXT，其余 MODERN_TLS。
- WebView：`WebViewClient.shouldOverrideUrlLoading` / `shouldInterceptRequest` 拦截非允许 scheme/host。
- 与 DSH 一致：非 loopback 明文提示风险（`dsh-web-app/README.md:69`）。

### 6.6 WebView 面板
- `CookieManager.setCookie(authority, "dsh-auth-…=…; Path=/; Secure; HttpOnly; SameSite=Strict")` + `flush()`；面板加载同 authority → first-party，Strict 不受影响。
- 关闭 `file://` 访问、`allowFileAccess=false`、`JavaScriptBridge` 仅暴露最小 API（关闭面板、复制、打开原生页）。
- `WebView` 按需创建、关闭销毁；`setProfile` 隔离（androidx.webkit ≥1.16 需 minSdk 24）。

### 6.7 日志与诊断
- 结构化日志；`token`/`Cookie`/`Authorization`/对话正文一律 redact。
- 诊断包导出前二次确认并显示脱敏预览。

### 6.8 权限最小化
- 相机（仅扫码时）、通知（Android 13+）、前台服务（`dataSync`/`specialUse` 按平台要求声明）、网络状态。不申请位置/存储。

---

## 7. Web 壳（M0 交付）

- 单 Activity + `WebView` 全屏；首次扫码/粘贴 → `/connect` → 注入 Cookie → 加载 `./`。
- 顶部细状态条（重连中 / 壳模式）；左上角原生按钮唤起配对与服务器切换。
- `ACTION_SEND` 首版即可支持：注入 JS 把分享文本填入 composer（Web GUI 的 composer 选择器实现期核对），M2 改走 `mobile/send`。
- 已知限制：无离线（DSH 无 SW）、手势冲突由 WebView 消费、无 pinning。

---

## 8. 产品能力设计

| 能力 | 设计 |
|---|---|
| 通知 | 前台服务持 `mobile/watch`（或 `observeState` 合并流）；`state.running` true→false ⇒ "任务完成"；`pendingInput` 出现 approval/question ⇒ "待审批"；点击深链进会话。厂商省电限制在设置页给出各品牌放行入口（参考 dsh-Go 做法）。无 GMS 推送，明确不做出站推送。 |
| 分享到 DSH | `intent-filter ACTION_SEND`（text/plain、text/x-uri）→ 选择服务器 → `mobile/open` + `mobile/send`；可设"分享到最近会话/新会话"。 |
| 多服务器 | `ServerProfile{ id, name, authorities:[lan?, public?], cookie Each, pinned, verified }`；同一进程两个 authority 各自 `/connect`。自动切换：LAN 短超时（1.5 s）健康探测失败切 public。 |
| 历史离线缓存 | Room 存 MobileEvent（按 sessionId + seq 主键）；仅缓存已拉取内容；离线时只读浏览，发送按钮禁用并提示。 |
| a11y / i18n | Compose semantics 全覆盖；动态字号；默认跟随系统语言（首版 zh/en）；DeepSeek 品牌色与 M3 动态取色并存。 |

---

## 9. 工程实践

- **测试**：① `core/bridge` 单测：7 种帧 golden 编解码、信封错误映射；② 契约测试：`tools/contract-test` 对本地 `dsh --profile web` 跑 `mobile/*` 全集，输出 JSON 报告（M0 门禁与 CI 复用）；③ UI：回放录制的 `watch` 流到 Compose 测试。
- **CI**：GitHub Actions 有条件可行（用户有账号并验证 push）；主路径仍为本机 `assembleDebug` 侧载。
- **版本**：`apiVersion` 主版本强匹配；`dshVersion` 记录于诊断信息。

---

## 10. 构建环境

- JDK：Gradle `javaToolchains` 锁 17（或 21）；不依赖本机 Java 25。
- SDK：`cmdline-tools` + `platform-35` + `build-tools 35.0.x` + `platform-tools`（dl.google.com 直连可达；腾讯镜像 `repository2-3.xml` 备选）。
- Gradle：8.x（services.gradle.org 可达；腾讯镜像备选）。Maven：`google()` + `mavenCentral()` 直连可达；阿里云镜像备选。
- 内存：`org.gradle.jvmargs=-Xmx2g`、`kotlin.daemon.jvmargs=-Xmx1536m`、`org.gradle.parallel=false`；R8 全模式在 M1 之后启用。
- Docker 不可行；无 `gh`。

---

## 11. 里程碑（重排）

| 阶段 | 内容 | 完成标志（可核对） |
|---|---|---|
| **M0 门禁（≤1 天，三线并行）** | a. Web 壳 APK：扫码 → `/connect` → Cookie 注入 → 完整 Web GUI 可用；b. 伴随插件 spike：手写 `typert.host.js` 暴露 `mobile/hello`，Node 经 `/connect` + 信封调通；c. `tools/export-schema` 对 `dsh-host-plugin-inventory` 的 `TYPERT` 导出 JSON Schema 成功 | a. 真机打开壳并用 Web GUI 完成一轮对话；b. 返回 `{apiVersion:1, dshVersion:"0.2.2-rc.5"}`；c. 生成文件通过校验。**b 不通过 ⇒ 暂停原生路线，仅推进壳** |
| M1 原生聊天核心 | `mobile/*` v1 全集；配对页；抽屉 + 列表；聊天页（mikepenz Streaming）；停止；重连对账 | 真机原生完成一轮流式对话，断网重连无重复/缺失 |
| M2 交互完整 | 审批/追问卡；模型切换；通知（前台服务）；分享到 DSH；多服务器 + LAN/公网切换 | 日常可用，通知可达 |
| M3 长尾与质量 | 设置/凭据/文件/插件面板（壳）；Room 历史缓存；a11y/i18n；R8 + Baseline Profile | 功能对齐 Web GUI，无 P1 缺陷 |
| M4 公网形态 | 反代 + pinning + 自签指纹；安全设置页 | 公网与 LAN 均可连，切换自动 |

---

## 12. 风险表（更新）

| 风险 | 影响 | 概率 | 缓解 |
|---|---|---|---|
| 手写 `typert.host.js` 不被 loader 接受 | 伴随插件路线失败 | 中 | M0-b 硬门禁；备选从官方仓库取 generator；再退化为壳 |
| DSH 内部服务（sessionController 等）API 变更 | 插件需跟改 | 高（0.2.x 迭代快） | 插件只依赖少数服务；升级指南纳入 CI 契约测试；APK 不受影响 |
| 手机持有 owner Cookie 被窃 | 完全控制 Host | 低–中 | Keystore 存储、不备份、配对后重启使 token 失效、可选应用锁、文档化全局吊销 |
| WebView 无 pinning | 中间人可见面板流量 | 低 | 面板限 LAN/受信网；原生层 pin |
| 无按设备吊销 | 丢机后需全局轮换 | 中 | 文档化；插件 denylist 研究项 |
| Compose 流式 Markdown 在低端机卡顿 | 体验 | 中 | mikepenz Streaming 只重解析尾部；大代码块折叠；Baseline Profile |
| 本机 3.8 GiB 内存 + Java 25 | 构建失败/慢 | 中 | toolchain 锁 17；限堆；关并行 |
| 本地代理 `[::1]:7890` 不稳定 | 拉依赖失败 | 中 | 直连已可达；镜像备选；依赖锁定版本 |
| 社区项目 license（AGPL） | 法律 | 低 | 仅参考不拷贝；fork 仅限 MIT（Whaleness，需复核其网关插件 license） |
| `interactions`/`$events` 语义误用 | 收不到审批事件 | 低 | 首版不依赖 `$events`，用 `watch` 的 `state` 帧 |
| 同进程双 authority 的 token/Cookie 行为不符预期 | LAN/公网切换失效 | 未知 | V5 验证；不支持则引导分别配对 |

---

## 13. 可复用开源库与许可证

| 用途 | 库 | License | 备注 |
|---|---|---|---|
| 网络 / WS | OkHttp 4.12+（或 5.x） | Apache-2.0 | 原生支持 `permessage-deflate` |
| 序列化 | kotlinx.serialization | Apache-2.0 | DTO 生成目标 |
| UI | Compose / Material 3 / Navigation / DataStore / Room | Apache-2.0 | — |
| WebView | androidx.webkit 1.17.x | Apache-2.0 | minSdk 24 |
| 流式 Markdown | [mikepenz/multiplatform-markdown-renderer](https://github.com/mikepenz/multiplatform-markdown-renderer) + `-code`（Highlights） | Apache-2.0 | Streaming 状态；表格/GitHub alerts；无 LaTeX |
| 备选 Markdown | [adamglin0/compose-markdown](https://github.com/adamglin0/compose-markdown) | MIT | 小众，专为 LLM 分块 |
| 扫码 | [journeyapps/zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded) 4.3.0 | Apache-2.0 | minSdk 19；或 CameraX + `com.google.zxing:core` |
| 图片 | Coil 3 | Apache-2.0 | — |
| Host 侧 | zod 4（DSH 已依赖 4.6.6） | MIT | 手写 schema |
| Node 工具 | `z.toJSONSchema()`、`datamodel-code-generator`（可选） | MIT / MIT | DTO 生成 |
| 参考（不拷贝） | dsh-Go（AGPL-3.0；sdk/examples MIT）、rikkahub（AGPL-3.0）、Whaleness（MIT） | — | 见 §2 |

---

## 14. 验证清单

| # | 待验证项 | 验证方法 | 通过标准 |
|---|---|---|---|
| V1 | 手写 `typert.host.js` 可被 loader 注册并经 gateway 分派 | 最小 bundle（`mobile/hello`）装进本地 profile，Node 脚本经 `/connect` + 信封调用 | 返回 200 信封且 `result.ok=true`；`dsh` 日志无 manifest 校验错误 |
| V2 | Zod → JSON Schema → Kotlin DTO 链路 | `tools/export-schema` 跑 `dsh-host-plugin-inventory` 与 `dsh-mobile-bridge` | 生成 `.kt` 可编译、可反序列化真实响应 |
| V3 | Cookie 按 authority 绑定 | 用 authority A 的 Cookie 请求 authority B | 401 |
| V4 | 重启后 token 失效、Cookie 存活 | 配对后重启 `dsh web`，重放 `/connect` 与业务调用 | `/connect` 401；业务调用 200 |
| V5 | 同进程 LAN + 公网双监听是否共用 token | `--host <LAN IP>` + TLS 监听同时启动，两 authority 各做 `/connect` | 两者均成功或明确只能二选一 |
| V6 | WebView Cookie 注入 + SameSite=Strict | 壳加载 `./` 并打开设置子页 | 免登录；无跨站 Cookie 丢失 |
| V7 | NSC 对 IP 字面量的支持 | 临时工程配置 `<domain>192.168.1.5</domain>` 明文放行 | 明文可达或确认不支持（改应用层强制） |
| V8 | Compose 流式 Markdown 性能 | 回放 20 KB 流式回复到低端机/模拟器 | 最后块重解析；无掉帧（>16 ms 帧占比可接受） |
| V9 | 本机构建 | JDK 17 toolchain + SDK 35 + AGP 8.7.x `assembleDebug` | 30 分钟内产出 APK，无 OOM |
| V10 | Whaleness / dsh-Go 协议细节 | 读 `dsh-mobile` 的 androidApp 与 `dsh-Go/packages/dsh_client` 源码 | 写明其对接方式与 license，决定 fork 与否 |
| V11 | 前台服务保活与通知时机 | 真机锁屏运行长任务 | 完成通知到达；被杀后有恢复提示 |
| V12 | `state` 帧对审批/追问的覆盖 | 制造一次 approval 与一次 question | `pendingInput` 出现且通知触发 |
| V13 | 升级指南版本区间 | 对照 `docs/upgrade-guide/README.md` 标注的破坏性变更逐条检查插件依赖面 | 列出受影响服务与处理 |
| V14 | `mobile/attachment` 的 bytes codec | 用 Node 发 multipart 到自定义 typert 方法 | `receiptId` 可用于 `session/prompt` |
| V15 | 压缩降级 | 关闭 `permessage-deflate` 重连 | 流正常，CPU 占用对比可接受 |

---

## 附录 A：已核实的协议真源速查（供 `core/bridge` 实现）

```
GET  {base}/connect?token=<launch token>&interactions=answer
  ← 302 Location: ./api/remote.mux
  ← Set-Cookie: dsh-auth-<sha256(authority) base64url>=v2.<b64url json>.<hmac>; Max-Age=2592000; Path=/; Expires=...; HttpOnly; SameSite=Strict[; Secure]
  失败：401（token 无效）；Host/Origin 不受信：403

POST {base}/api/<ns>/<method>   Content-Type: application/json   Cookie: ...
  → {"type":"client-request","rpcId":"<uuid>","method":"<ns>/<method>","payload":{"args":{...}}}
  ← 200 {"type":"server-response","rpcId":"<uuid>","result":{"ok":true,"value":...}}
  ← 200 {"type":"server-response","rpcId":"<uuid>","result":{"ok":false,"error":{"code":"...","message":"...","details":{}}}}
  带 attachments 的成功结果为 multipart（首版不依赖）

WSS  {base}/api/remote.mux   Cookie: ...   （纯文本 JSON 帧；二进制帧 → close 1003）
  ↑ {"type":"open","streamId":"s1","endpoint":"mobile/watch","payload":{"args":{...}}}
  ↑ {"type":"item","streamId":"s1","value":...}      （仅上行流需要）
  ↑ {"type":"end","streamId":"s1"}  ↑ {"type":"cancel","streamId":"s1"}
  ↓ {"type":"item","streamId":"s1","value":...}
  ↓ {"type":"error","streamId":"s1","error":{"code":"...","message":"...","details":{}}}
  ↓ {"type":"end","streamId":"s1"}
  inbox 上限 262144 B；服务端 Ping 2000 ms，miss≥2 断开；出站 ≥1024 字符才 deflate(level 1)
```
