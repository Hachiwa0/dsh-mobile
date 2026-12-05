> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

# DSH 安卓客户端设计评审：DESIGN v0.1

> **后记**：本评审的"推荐路线 C′（伴随插件 + 原生）"已被用户决策取代——改为基于现有 `<your-gateway-host>`/`dsh-remote-gate` 的 **Web 壳**路线，见 [DESIGN-v0.3.md](DESIGN-v0.3.md)。本文的事实核查部分（§1–§3）仍然有效。

**评审对象**: `dsh-android/DESIGN.md`（v0.1，200 行，原文未改动）
**DSH 版本**: `@deepseek-ai/dsh` 0.2.2-rc.5，profile `web`
**日期**: 2026-12-04
**方法**: 主线只做取舍与综合；事实调查由 6 路 GLM-5.3-Flash 子代理只读完成（`a1-connect-mux`、`a2-session-commands`、`a3a-portal-idl-plugins`、`a3b-host-pwa-upgrades`、`b1-oss-clients`、`b2-oss-libs`、`c-env-network`；a3 首次失败后拆为 a3a/a3b 重跑），主线对其中 7 处关键结论做了定点核对。

**引用约定**: `NM` = `/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/`；`[A1]`…`[C]` 标注证据来源代理；**★** 表示主线亲自读取/抓取核对过；未标 ★ 的行号来自子代理报告，建议实现期再读一遍。
**置信度约定**: **已核实** = 有路径:行号或 URL 原文；**推论** = 由已核实事实推出、未实测；**未验证** = 没有证据。

---

## 0. 评审摘要

v0.1 的工程骨架（Kotlin + Compose、模块划分、手势/交互设想）是合理的，但它建立在 **五个未经验证且大多错误的前提** 上：

| # | v0.1 前提 | 评审结论 | 影响 |
|---|---|---|---|
| 1 | §2 "不存在现成开源项目，自研" | **已证伪**。GitHub 上至少 10 个 DSH 移动端/远程项目，含已发布 APK 的原生 Android App（dsh-Go，Flutter，AGPL）、KMP+Compose 客户端（Whaleness，MIT）、多个"伴随插件 + 原生 App"方案 | 必须先决定"用/改/自研"，再谈架构 |
| 2 | §3 "App 是 API caller"（暗示受限主体） | **错误**。`/connect` 握手后的 Peer 是 `{kind:'owner'}`，与桌面浏览器同权；启动 token 非一次性、仅存内存；Cookie 30 天、只能全局吊销 | 二维码 = 交出 owner 凭据，安全章节需重写 |
| 3 | §4.5 三项"待验证"就定了架构 | 三项全部核实，且 v0.1 **三项都写错或写浅**：unary 不是裸 `{"args"}`；mux 无 `send` 帧；`follow` 无游标重入、流式增量另有 `assistant-stream` 帧 | 私有协议复杂度被低估一个量级 |
| 4 | §9 "版本握手时校验 `$events.ready` 后读 Host 版本" | **不可行**。`ready` 帧只有 `host.home`，全库未找到任何版本端点 | 风险缓解措施落空 |
| 5 | §7 "dl.google.com 可能不可达，备选镜像" | **前提已变**。今日 github/dl.google/maven.google/services.gradle 均可达，镜像也可用；无 Docker、无 gh | 本机直建可行，但 Java 25 / 3.8 GiB 内存需约束 |

**推荐路线**: 不再"第一阶段重写聊天核心"。改为 **C′ = 原生 + DSH 侧伴随插件暴露稳定版本化 `mobile/*` API，WebView 壳当天出包作兜底**。详见 `DESIGN-v0.2.md`。

---

## 1. 调查结果与交叉核对

### 1.1 来源清单

| 代理 | 范围 | 状态 | 主线采信程度 |
|---|---|---|---|
| a1 | `/connect`、Cookie、Peer 主体、mux 帧、`$events`、心跳/压缩 | 完成 | 4 处定点核对一致 → 采信 |
| a2 | `session/*` schema、`follow` 事件、空白会话复用、命令清单 | 完成 | 与 a1/a3a 无冲突 → 采信；结论 4d 为推论 |
| a3a | IDL/typert 贡献机制、Host 插件注册、Kotlin DTO 可行性 | 完成 | 尾部结构核对一致 → 采信；端到端未实测 |
| a3b | `--host`/`--trusted-host`、PWA、web profile、升级指南 | 完成 | 与 a1 无冲突 → 采信 |
| b1 | DSH 移动端生态、Android 聊天客户端 | 完成 | 3 个关键仓库主线抓取确认存在 → 采信"存在"；star 数未复核 |
| b2 | Markdown 库、TWA/webkit、扫码/Keystore | 完成 | 与 C 的 developer.android.com 可达互证 → 采信 |
| c | 网络/本机环境/构建路径 | 完成 | 采信 |

### 1.2 主线定点核对记录（★）

| 结论 | 证据 | 结果 |
|---|---|---|
| `/connect` Peer 是 owner | `NM/dsh-client-connection/src/rpc-host.ts:170` `new Peer(this.owner, { principal: { kind: 'owner' }, interactions })` | ★ 一致 |
| `ready` 无版本字段 | `NM/dsh-api-gateway/src/stream-protocol.ts:28-39` `RemoteEventHostInfo { home }` | ★ 一致 |
| Cookie 属性 | `NM/dsh-client-connection/src/browser-auth.ts:138-139` `Max-Age=…; Path=/; Expires=…; HttpOnly; SameSite=Strict` + `Secure`（仅 HTTPS） | ★ 一致 |
| unary 信封 | `NM/dsh-client-connection/src/client/rpc.ts:40-45` `{type:'client-request', rpcId, method, payload}` | ★ 一致 |
| typert 注册形态 | `NM/dsh-host-plugin-inventory/lib/typert.host.js:1,46-83`：纯 zod + `createTypertRemoteInfo({package, methods})` + `export const TYPERT` | ★ 一致，手写可行 |
| 39 个包带 typert 定义 | `ls NM/*/lib/typert.host.js \| wc -l` = 39 | ★ 与 a3a 一致 |
| 三个 DSH 移动端仓库存在 | `github.com/ccch1mneyyy/dsh-Go`（README 全文）、`Clarklevis1995/dsh-mobile`、`WNLUO/dsh-mobile-plugin`（页面标题）均 HTTP 200 | ★ 存在性成立 |

### 1.3 冲突与未验证项

| 项 | 状态 | 说明 |
|---|---|---|
| `dsh-skills` 包不存在（★ ls） | 已核实 | DESIGN §4.2 的 `skills/list` 归属其他包，未验证 |
| `dsh-credentials` 存在（★ ls） | 已核实 | a3a 的"未见"是 ls 截断所致，非冲突 |
| b1 的 star 数（dsh-Go 37,763；官方仓库 290,721 等） | 未验证 | 子代理从页面 `stargazerCount` 读取，主线未复核；存在性已独立确认 |
| 各社区项目**具体对接哪条协议** | 未验证 | 只读了 dsh-Go README：远程走 SSH 或 ds-harness-remote；`packages/dsh_client/` 自称"DSH Web API 的 Dart 客户端"，未读源码 |
| 非 owner Peer（liveshare `share-viewer`）的具体禁用清单 | 未验证 | 在 `dsh-experimental-liveshare` 包内，未展开；**与手机端无关**（手机是 owner） |
| `session/follow` 的 result JSON Schema 未内联 | 已核实 | `typert.host.js:2114` 附近 `jsonSchemaError`，只有 zod 为真源 |
| `share-viewer` 之外是否存在其他非 owner 策略 | 未验证 | 全库 grep 仅一处 `registerPolicy` |
| NSC `<domain>` 是否支持 IP 字面量 | 未验证 | 影响"明文只放行局域网"的实现层 |
| Compose 流式 Markdown 库的 README "Streaming" 章节 | 子代理已验证 | 实现期需再确认版本号 |

---

## 2. 逐条审查

### Q1. "无现成开源项目"在复核后是否成立？

**质疑**: v0.1 §2 自己承认"仅 npmmirror 可达、无法 GitHub 验证"，却仍把"自研"写成结论并据此定架构。

**证据** [B1]（存在性 ★）:

| 仓库 | 形态 | License | 与本设计的关系 |
|---|---|---|---|
| [ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go) | **Flutter** 原生 Android App（API 26+），本机 PRoot 跑 DSH + 远程遥控；Releases 有 APK | AGPL-3.0；`sdk/`、`examples/` MIT | `packages/dsh_client/`（"DSH Web API 的 Dart 客户端"）、`packages/dsh_remote/` 是**协议参考实现**；Flutter 而非 Kotlin，不满足 v0.1 技术栈 |
| [Clarklevis1995/dsh-mobile](https://github.com/Clarklevis1995/dsh-mobile)（Whaleness） | **KMP：Android = Kotlin + Compose + OkHttp**，iOS SwiftUI | MIT（子代理读 LICENSE） | 经 `dsh-plugin-mobile-gateway` 插件连 Harness——**正是"伴随插件 + 原生客户端"路线的先例**；与 v0.1 技术栈最接近，fork 候选 |
| [WNLUO/dsh-mobile-plugin](https://github.com/WNLUO/dsh-mobile-plugin) | iOS/Android client + `/api/mobile/v1` + 出站中继隧道 | 未验证 | 移动端 API 设计与通知方案参考 |
| shaobeichen/dsh-pocket、saya-ch/dsh-mobile、wenbin-wb/dsh-bridge、kelai141/dsh-mobile-apk、mexiaosqwq/dsh-web-mobile、Tongyu3/Tdsh-…、liguobao/ds-harness-remote | 扫码同屏 Web / WebView 壳 / 插件通道 / P2P 插件 | 多数未验证（ds-harness-remote 据 dsh-Go README 为 MIT） | 证明"扫码配对 + Web 兜底"是社区主流形态之一 |
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) | Kotlin + Compose 原生 LLM 聊天客户端，OkHttp SSE 三层拆分 | AGPL-3.0 | 交互/架构参考，不可拷代码进非 AGPL 项目 |
| 官方 `deepseek-ai/deepseek-harness` | README 对 mobile/android/ios **零命中** [B1] | MIT | 官方无移动端计划（仅覆盖 README） |

**结论**: **不成立**。"没有官方移动端"是对的；"没有可复用的第三方项目"是错的。但要注意两点：(1) 没有一个项目是"Kotlin/Compose + 直接对接 `dsh --profile web` 原生协议"的现成件——最接近的 Whaleness 依赖网关插件，dsh-Go 是 Flutter；(2) 多数项目的协议细节未验证。因此正确表述是：**"自研仍有理由，但必须先做复用评估（用 dsh-Go / fork Whaleness / 自研），而不是默认自研"**。

### Q2. 原生优先 vs Web 壳优先

**质疑**: 对一个协议未文档化、0.1→0.2 有破坏性变更、自带完整 Web GUI 的服务端，第一阶段就重写聊天核心是否正确？

**证据**:
- Web GUI **有 PWA manifest**（`NM/dsh-web-frontend/dist/manifest.webmanifest:1-28`：`display: standalone`、icon-192/512/maskable），**无 service worker、无 assetlinks.json**，无 indexedDB，localStorage 仅 14 处 zustand UI 状态 [A3b 4a/4c]。
- 协议复杂度（见 Q3）：assistant-stream 帧重组、snapshot/cursor 对账、空白会话复用、信封/错误结构、`interactions` 语义 [A1][A2]。
- 版本断裂实证：`docs/upgrade-guide/README.md:68-70,75` v0.2.2-alpha.2 "projection-event-frames / projection-released-checkpoint / projection-snapshot-scope / session-header-menu" 破坏性变更；`:174` v0.2.1-alpha.2 "operator-connect" 把非页面客户端切到 `/connect` 模式 [A3b 5b]。
- TWA 不可行于本场景：无法注入 Cookie、需 assetlinks.json（DSH 未提供）、无法拦截/注入 JS [B2 §2] → Web 壳只能是 **WebView 壳**。
- 业界：open-webui / LobeChat / LibreChat 均以 PWA 为主不做原生 [B1 §3]；DSH 生态里原生反而热门（dsh-Go），推测因 agent 场景需要通知/后台/本地能力。

**四维对比**:

| 维度 | 原生优先（v0.1） | Web 壳优先 |
|---|---|---|
| 成本 | 首版高（协议逆向 + 全部 UI）；长期中 | 首版极低（WebView + Cookie 注入 + 扫码，约 1 天）；长期需逐步原生化 |
| 风险 | **高**：协议一变即断，且无版本握手手段 | 低：随服务端同步演进；但无离线、推送弱、手势/性能受限 |
| 体验 | 上限高（手势、流式、通知） | 下限有保证；PWA standalone 已具备 |
| 维护 | 每次升级要追 Kotlin DTO | 几乎零维护，原生化部分才需维护 |

**结论**: v0.1 "第一阶段重写聊天核心" **不正确**。正确顺序是 **Web 壳当天出包兜底 → 原生只重做"高频核心"（聊天、会话、通知）→ 其余全部 WebView 面板**。这与 v0.1 §6 的 WebView 面板设想一致，只是把它从 M3 提前到 M0。

### Q3. 协议稳定性与 M0 门禁；直接对接私有 mux vs 伴随插件

**质疑**: §4.5 三项未验证就定了架构。

**核实结果（三项全部与 v0.1 不同）**:

| v0.1 §4.5 待验证项 | 核实结论 | 证据 |
|---|---|---|
| mux 帧字段名 | 上行 `open{type,streamId,endpoint,payload}` / `item{type,streamId,value?}` / `end` / `cancel`；下行 `item` / `error{type,streamId,error:{code,message,details}}` / `end`。**没有 `send` 帧**，载荷键是 `value` | `NM/dsh-api-gateway/src/stream-protocol.ts:234-257` [A1 3a] |
| `session/follow` args 与 payload | args `{address:{kind:'session',sessionId}, activate?, assistantStream?:true, maxMessages?, turnWindow?}`；result 三臂 `{type:'event',event}` / `{type:'snapshot',header,cursor,records,hasMore,projections}` / `{type:'assistant-stream',frame}` | `NM/dsh-api-session-controller/lib/typert.host.js:349-367, 369-677` [A2 1/2] |
| Cookie 下发方式 | `/connect` 302 **直接 `Set-Cookie`**，`location: './api/remote.mux'` | `NM/dsh-client-connection/src/browser-auth.ts:339-346` [A1 1b/1c] |

**v0.1 没写、但实现必须处理的语义复杂度** [A2]:
1. **流式不是 text delta**：`assistant/message` 事件携带完整消息 + `data.stream: AssistantStreamRecord[]`（`texts`/`args`/`chunk`）；实时增量只在 `assistantStream:true` 时以 `{type:'assistant-stream', frame:{type:'chunk', attemptId, revision, index, time, chunk}}` 下发，`end` 帧 `outcome.committed` 指向提交 seq。客户端要"分块重组 → 与已提交事件对账"（`dsh-user-questions/lib/typert.host.js:303-305`；`typert.host.js:648-677`）。
2. **`follow` 无游标重入**：每次调用先给 snapshot（含 `cursor`）再吐 event；`session/page` 只向后翻（`beforeSeq`/`throughSeq`，默认 50 条）（`index.js:2578-2631, 1286-1316, 2093-2100`）。v0.1 §5 "重连后用 `session/page` 补拉缺失区间" 需改为"重新 follow 取 snapshot 对账"。
3. **空白会话复用**：reusable = 日志无 `turn/start`；传 sessionId 但非空白时 **静默另建**（返回 id ≠ 请求 id）；cwd 不符 → `session/conflict`（`index.js:322-371, 399-402`）。Web 端逻辑在 `NM/dsh-client-ui-workspace/src/client/navigation.ts:226-254`。手机端不复刻 → 空白会话无限堆积（推论）。
4. **unary 信封**：`{type:'client-request', rpcId, method, payload:{args}}` → `{type:'server-response', rpcId, result}`；业务错误是 **HTTP 200 + `{ok:false, error}`**（`client/rpc.ts:40-57` ★；`rpc-host.ts:372-391`）。
5. `userQuestions/answer` 不在 session-controller，在 `dsh-user-questions`（`lib/typert.host.js:48-118`）。

**两条路线对比**:

| | 直接对接私有 mux（v0.1） | DSH 侧伴随插件暴露 `mobile/*` |
|---|---|---|
| 可行性 | 已被 dsh-Go 等社区项目证明可行（未验证其源码） | **机制已核实**：`TypertRemoteService` + `@Remote('x')` + `package.json exports["./typert"]`，loader 自动注册，gateway 自动分派（`NM/dsh-host-plugin-inventory/src/index.ts:51-56,70`；`package.json:16-27`；`dsh-typert-loader/README.md`）[A3a §2] |
| 权限 | owner 直通 | 同样 owner 直通（`dsh-api-remote-access/README.md:27` "owner is never checked"） |
| 复杂度落点 | 全部在 Kotlin：帧编解码、重组、对账、空白复用、信封 | 全部在 Host 侧 TS（有类型、进程内调用 sessionController），手机只面对 1 个版本化命名空间 |
| 版本握手 | **无手段**（Q4 第 4 条） | 插件自带 `mobile/hello → {apiVersion, dshVersion}` |
| 断裂时 | APK 不可用，须发版 | 改插件（TS，热修），APK 不变 |
| 安装成本 | 零（任何 `dsh --profile web`） | 用户需在自己的 Host 装 bundle（本场景用户即 Host 主人，成本低） |
| 社区先例 | dsh-Go（`dsh_client`） | Whaleness（mobile-gateway）、WNLUO（mobile-plugin）、saya-ch、dsh-bridge 共 4 个 |

**结论**: M0 **必须是硬门禁**，且门禁内容要改：不是"Node 脚本走通协议"，而是 **(a) 手写最小 `typert.host.js` 暴露 `mobile/hello` 并经 `/connect` + 信封调通；(b) Zod → JSON Schema 导出跑通**。推荐伴随插件路线，私有 mux 仅作降级路径。生成器 `dsh-typert-generator` 未随包发布 [A3a 1a]，但 `typert.host.js` 结构纯 zod（★），手写可行——端到端属 **未验证**，故为门禁。

### Q4. 安全

| 议题 | 质疑 / 证据 | 结论 |
|---|---|---|
| 启动 token 入二维码的泄露面 | token 32 字节随机、**进程内 WeakMap、非一次性、重启即轮换**（`browser-auth.ts:61-67, 22`；README:41）[A1 1a/1d]。泄露途径：终端 scrollback、桌面浏览器历史、二维码截图/投屏 | 二维码**按需显示**、不含多余信息；配对后提示"重启 `dsh web` 使 token 失效"（Cookie 签名密钥持久化于 `$DSH_HOME/.credentials.yaml`，重启后 Cookie 仍有效——README:43，**推论**：密钥持久 ⇒ Cookie 存活，未实测） |
| Peer 权限等级 | **`/connect` 握手后的 Peer 是 `{kind:'owner'}`**（`rpc-host.ts:170` ★）。真正的非 owner 只有 liveshare `share-viewer`（`dsh-experimental-liveshare/src/host/share-host.ts:290`），与手机无关 | v0.1 §3 "App 是 API caller" 严重低估。**手机 = 持有 owner 凭据的设备**，安全设计按此重写 |
| 30 天 Cookie 存储与吊销 | 属性固定 `Max-Age; Path=/; Expires; HttpOnly; SameSite=Strict` + HTTPS 时 `Secure`，host-only，name = `dsh-auth-` + sha256(authority)（`browser-auth.ts:116-118, 138-139` ★；`index.ts:115` 默认 30）[A1 1c]。吊销只能轮换 `.credentials.yaml` 里的 grant 记录 ⇒ **全设备失效**，无按设备吊销 | v0.1 §5 用 `EncryptedSharedPreferences` —— **该 API 已被官方弃用**（androidx.security 1.1.0-alpha07，2025-04-09 release notes："Deprecated all APIs in favour of … direct use of Android Keystore"）[B2 §3] → 改 Keystore AES-256-GCM + DataStore；`allowBackup=false`；可选生物识别锁 |
| 公网 TLS 下 pinning | OkHttp `CertificatePinner` 原生层可做；**androidx.webkit 不支持 WebView pinning** [B2 §2] | 原生层 pin（含 backup pin）；WebView 面板只能依赖系统信任 → 文档化残余风险，或限制面板仅在 LAN/受信网络使用 |
| 明文只放行局域网的 NSC | DSH 自身对非 loopback 明文监听告警（`dsh-web-app/README.md:69`）[A3b 3d]；Android NSC `<domain>` 是否支持 IP 字面量 **未验证** | 方案：OkHttp 层强制"明文仅限 RFC1918/ULA 字面量"，WebView 用 `shouldOverrideUrlLoading` 拦截；NSC 作粗粒度兜底（实现细节见 v0.2 §6） |
| WebView 面板共享 Cookie 与 SameSite=Strict | Cookie 注入用 `CookieManager.setCookie(authority, "name=value; Path=/; Secure; HttpOnly; SameSite=Strict")`，面板加载同 authority → first-party，Strict 不受影响 | 可行；跨域 iframe 不带 Cookie 是预期行为 |
| Host/Origin 栅栏对原生的影响 | Host 精确匹配（`host:port` 或无端口 `host`）；`Origin` 存在时须同 authority；`sec-fetch-site: cross-site` 拒绝（`api-request-trust.ts:134-150`）[A3b 3b] | OkHttp 默认不发 `Origin`/`Sec-Fetch-Site` → 直通；WebView 发 `Origin` = 页面 authority → 同源直通。**反代下 Host 必须在 `--trusted-host`** |
| `--host` / `--trusted-host` 表格 | `0.0.0.0` 显式拒绝（`dsh-web-app/src/startup.ts:95-96`）；`--public-url` 仅"广告"不给信任（README:83）；启动 URL 根由 `publicUrl` 决定，`?token=` 只在 `GET /` 接受 [A3b 3a/3d] | v0.1 §3 表格 **基本准确**，补充：非 loopback 明文有启动告警；手机扫码得到的 URL 若未设 `--public-url` 可能是 `127.0.0.1`，配对应校验并允许手改 host |

### Q5. 构建环境

**证据** [C]: github.com / dl.google.com（`repository2-3.xml` 200）/ maven.google.com / services.gradle.org / plugins.gradle.org / developer.android.com 全部可达；腾讯 AndroidSDK 镜像 `repository2-3.xml` 200（platform-35_r02、build-tools_r35、cmdline-tools 17 在列）、腾讯 gradle 镜像 200、阿里云 google 仓库 Compose 与 AGP 8.7.3 pom 200；`api.github.com` 匿名 403；本机 Kali/WSL2、**Java 25**、无 Android SDK、无 gradle/adb、**无 docker/podman、无 gh**、4 核 / 3.8 GiB / 885 GB；所有流量经本地代理 `[::1]:7890`。

**结论**: v0.1 §7 镜像方案**可行但不再是唯一路径**——直连已通。修订：(1) AGP 8.x 最低 JDK 17，Java 25 未被官方背书 → Gradle `javaToolchains` 锁 17 或 21，不赌 25；(2) 内存 3.8 GiB 偏紧 → `org.gradle.jvmargs=-Xmx2g`、关闭 parallel、R8 全模式在大项目上可能 OOM → 先 `minifyEnabled=false` 跑通；(3) Docker 路径不可行；GitHub Actions **有条件可行**（需用户有账号并验证 `git push`）。`minSdk 29` 可保留（androidx.webkit 1.16+ 要求 ≥24 [B2]）。

### Q6. 缺失的产品能力

| 能力 | 现状 | 证据 / 可行路径 |
|---|---|---|
| 通知（长任务完成 / 待审批） | v0.1 未提 | 两条信号源：`session/observeState`（stream，`running` 由 true→false 即完成；`pendingInput` 含 `approval/question`）或 `session/follow` 的 `turn/end`；`$events` waterfall 需 `interactions=answer`（`gateway/src/index.ts:1242-1248`）[A1 2b][A2 3]。国内无 GMS → 前台服务持 WS + 本地通知；后台被杀是硬限制（dsh-Go README 专门提到各厂商省电策略） |
| 分享到 DSH（`ACTION_SEND`） | 未提 | TWA 的 Web Share Target 需 manifest `share_target`（DSH 无）[B2 §2][A3b 4a] → 只能原生 `intent-filter` 接收，再走 `session/create`（复用空白）+ `session/prompt`；或 WebView + JS bridge 预填 |
| 多服务器与 LAN/公网切换 | 未提 | **Cookie 按 authority 绑定**（name = sha256(authority)，payload 含 `authority`）⇒ LAN IP 与公网域名是**两次独立配对**；同进程两个监听器能否共用一个启动 token **未验证**。切换 = 健康探测（LAN 短超时优先，失败切公网） |
| 历史离线缓存 | 未提；v0.1 明确"离线非目标" | 对话本身不离线，但**已拉取历史可缓存**：`session/page` 向后翻 + `follow` snapshot 的 `records` 可入 Room；重连对账用 `cursor` |
| 可访问性 / i18n | 未提 | Compose `contentDescription`/semantics；DSH 客户端包有 `locale/` 目录（zh/en），移动端默认跟随系统语言 |

### Q7. 工程缺失

| 项 | v0.1 | 应有 |
|---|---|---|
| 测试策略 | 仅"Node 脚本走通" | ① 协议层单测：帧编解码 golden 文件（从 typert zod 导出的 JSON Schema 生成样例）；② 伴随插件契约测试：Node 脚本对本地 `dsh --profile web` 跑 `mobile/*` 全集；③ Compose UI 测试用预录制的 follow 事件流回放 |
| 诊断日志 | 无 | 结构化日志；**token/Cookie/对话正文必须 redact**；导出诊断包前二次确认 |
| 版本握手 | `$events.ready` 读版本（**不可行**） | 伴随插件 `mobile/hello` 返回 `{apiVersion, dshVersion, capabilities[]}`；APK 内置兼容区间（首版 pin 0.2.2-rc.5）；无插件时降级为 Web 壳 + 提示安装；能力探测替代硬匹配 |
| DTO 来源 | 手写 | 构建期从 `TYPERT` 触发 Zod 工厂 → `z.toJSONSchema()` → 生成 kotlinx.serialization（`oneOf` 手工映射 sealed class）；`follow` result 的 JSON Schema 缺失（`jsonSchemaError`）需从 zod 补 [A3a 1d] |
| CI | 无 | GitHub Actions 有条件可行；本机 `assembleDebug` 为主路径 |

### Q8. 流式 Markdown 是否被低估

**证据** [B2 §1]: mikepenz/multiplatform-markdown-renderer（1,154★，Apache-2.0，活跃）README 有 Streaming 章节，`rememberStreamingMarkdownState()` 只重解析"不稳定尾部"，`snapshot` 暴露 `stableAst`/`unstableAstTail`；adamglin0/compose-markdown（5★，MIT）专为 LLM 分块设计；jeziellago/compose-markdown（877★，MIT）无增量。自研难点：未闭合代码围栏、半截表格、`$$` LaTeX、尾部链接引用定义。

**结论**: v0.1 §5 "流式 Markdown 用增量解析（仅重渲染最后一个块）"一句带过，**复杂度被低估**，但**不必自研**——用 mikepenz 的 Streaming 状态，把 `assistant-stream` 的文本 chunk 作为 append 喂入，committed 后用最终 `assistant/message` 文本整段替换。

### Q9. 里程碑是否应重排

**结论**: **应重排**。v0.1 M0 = "Node 脚本走通"，M1 才出 APK；实际 Web 壳 APK 可以在 M0 当天产出并日常可用，同时并行做协议/插件门禁。重排见 v0.2 §11。

---

## 3. 对 v0.1 的逐节勘误

| 位置 | v0.1 原文 | 勘误 |
|---|---|---|
| §2 | "预计不存在可直接使用的现成开源项目" | 证伪，见 Q1 |
| §3 | "App 是 API caller，用 Cookie" | Peer 是 owner；措辞需改 |
| §4.2 | `POST /api/<ns>/<method>` body `{"args":{...}}` → 200 JSON | body 是 `{type:'client-request', rpcId, method, payload:{args}}` 信封；响应 `{type:'server-response', rpcId, result}`；业务错误 HTTP 200 + `result.ok=false` ★ |
| §4.2 | 端点清单 | 全部真实存在；遗漏 `session/events/fork/updateQueue/wait/projections/observeEvent/attachment/openWorkspacePath` 等；`session/events`、`session/page` 是 unary；`userQuestions/answer` 在 `dsh-user-questions` 包；`skills/list` 归属未验证 |
| §4.3 | "帧 `open`/`item`/`end`/`cancel`；上行 `send`" | 无 `send` 帧；上行载荷键 `value`；下行 `error` 帧 |
| §4.3 | "`$events` 首帧 `{type:'ready', clientId, host:{home}}`" | 正确 ★；但需补：**无版本号**；增量帧 `emit/waterfall/cancel` 无 `seq` |
| §4.3 | 262144 / `gateway/uplink-overflow` / 1024 字符压缩 / 2s 心跳 | 全部正确（`gateway/src/index.ts:149-150`；`stream-server.ts:328-330, 42`） |
| §4.5 | 三项待验证 | 已核实，见 Q3 表 |
| §5 | "重连后用 `session/page` 补拉缺失区间" | `page` 只向后翻；应为重新 `follow` 取 snapshot + `cursor` 对账 |
| §5 | Cookie 用 `EncryptedSharedPreferences` | API 已弃用，改 Keystore + DataStore |
| §5 | `session/follow` "按会话订阅增量 turn 事件" | 需 `assistantStream:true` 才有实时文本帧；需重组与对账 |
| §6 | WebView 面板"共享同一 Cookie" | 可行；注意 androidx.webkit 无 pinning |
| §7 | "dl.google.com 可能不可达" | 已可达；镜像可用作备选；Java 25 需 toolchain 锁定 |
| §9 | "版本握手时校验（`$events.ready` 后读 Host 版本）" | 不可行；改 `mobile/hello` |
| §9 | "实在不通则退化为纯 HTTP 轮询 `session/page`/`state`" | 可行但需承认体验落差；更好的降级是 Web 壳 |

---

## 4. 进入 v0.2 前需要用户拍板的决策点

1. **复用还是自研**：直接用 dsh-Go（Flutter/AGPL）？fork Whaleness（MIT，但依赖其网关插件）？自研（v0.2 推荐，理由见 §2）？
2. **是否接受在 Host 安装伴随插件**（路线 C′ 的前提）。
3. **公网形态优先级**：首版只做 LAN 还是同时做反代 + pinning。
4. **通知是否进首版**（决定是否一开始就引入前台服务）。

以上任一决策不改变本评审的事实部分；`DESIGN-v0.2.md` 按"自研 + 接受伴随插件 + LAN 先行、公网并列 + 通知进 M2"撰写。
