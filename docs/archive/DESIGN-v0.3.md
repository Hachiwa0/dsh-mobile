> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

# DSH Mobile — 安卓客户端技术设计 v0.3

> **已过时（superseded）**：用户澄清要的是**原生界面继承 DSH 设计语言**，而非 WebView 壳；现行设计见 [DESIGN-v0.4.md](DESIGN-v0.4.md)。本文 §1（网关链路、前端现状、WebView 边界）仍有效，WebView 配置清单在 v0.4 中仅用于插件面板。

**状态**: 设计稿 v0.3（替代 v0.2；事实依据见 `DESIGN-REVIEW.md` 与本文 §1）
**方向（用户拍板）**: 继承 DSH 原生 Web UI，仅做尺寸适配；轻量；调用现有 DSH API；重点解决渲染流畅度与插件渲染；**基于已有的 `<your-gateway-host>` 转发（`~/dsh-remote-gate`）**
**目标平台**: Android，minSdk 29 / targetSdk 35，**Views + Android WebView，不用 Compose**
**对接**: `https://<your-gateway-host>`（nginx → SSH 反向隧道 → `dsh-remote-gate` :3088 → `dsh web` 127.0.0.1:3080）
**日期**: 2026-12-04
**本轮范围**: 仅设计。不安装 SDK、不建工程、不改 DSH profile、不改网关；待拍板后动手。

---

## 0. 一句话架构

**一个 ~5 MB 的 Android WebView 壳，加载经 `dsh-remote-gate` 送到手机的 DSH Web GUI；窄屏适配由 DSH client 插件 `dsh-web-mobile` 在服务端完成；壳只补 WebView 缺的原生能力（配对、返回、键盘/安全区、文件选择、下载、新窗口、分享进来、可选通知）。**

不做的事：不重写任何 DSH 页面；不新增 DSH 侧 API；不走 TWA；不直连 `dsh web` 端口。

---

## 1. 已核实的基础（含路径:行号；★ 为主线亲自核对）

### 1.1 转发链路（d1 探测 + 网关源码）

```
手机 ──HTTPS/H2──▶ VPS <VPS-IP> nginx/1.24（Let's Encrypt，SAN=<your-gateway-host>）
        │  SSH 反向隧道  ssh -R 3088:127.0.0.1:3088 ubuntu@<VPS-IP>
        ▼
   ~/dsh-remote-gate/gateway.mjs :3088
     • 认证：GET /?t=<token> → 302 / + Set-Cookie dg_token（HttpOnly, SameSite=Lax, Max-Age=1 年, HTTPS 下 Secure）  [gateway.mjs:729-743 ★]
     • 未认证 → 401 页；/pwa/* 豁免认证                                                                    [gateway.mjs:747-748 ★]
     • 自持 DSH 会话：start.mjs 抓启动 token → .dsh-web-token；网关自己 GET /?token= 换 dsh-auth-*，缓存 10 min，
       转发时替换客户端 Cookie、剥除响应里的 dsh-auth-* Set-Cookie —— 浏览器永不接触                [AGENTS.md 约束 12]
     • Host/Origin 重写为 127.0.0.1:3080，剥 Referer/X-Forwarded-*；全局 30 次/分钟失败限流              [AGENTS.md 约束 1-2]
     • HTML 注入（紧跟 <head>）：manifest、theme-color、apple-* meta、SW 注册脚本                  [gateway.mjs:463-496 ★]
     • /plugins/ 内联 base64 大图（≥2048 字符）外链为 /dg-asset/<sha256[:16]>.<ext>：首屏 JS 5.97 MB → 1.99 MB [AGENTS.md 约束 13]
     • SW（/pwa/sw.js，scope /）：仅 cache-first /plugins/ /assets/ /dg-asset/ /pwa/，绝不缓存 HTML 与 /api    [sw.js:1-30 ★]
     • WebSocket /api/remote.mux：裸 TCP 管道转发；握手鉴权失败回 403                                          [gateway.mjs:756-777]
        ▼
   dsh web（node bin.js web --no-open）仅监听 127.0.0.1:3080
```

远端观测：`/` 401、`/connect` 无效 token 401、`/api/remote.mux` Upgrade 探测 **403（nginx 直出）而非 400/502** → Upgrade 已被正确转发；**nginx 未下发 HSTS/CSP/X-Frame-Options**（建议在 VPS 补 HSTS，见 §9）。隧道吞吐约 160 KB/s（README 自述）。

### 1.2 DSH 前端在手机上的现状（d3）

| 事实 | 证据 |
|---|---|
| viewport 仅 `width=device-width, initial-scale=1`；无 `viewport-fit=cover` | `NM/dsh-web-frontend/dist/index.html:5` |
| **0 个宽度断点**（无 Tailwind `sm:/md:`、无 `@media (max-width…)`），仅 `prefers-reduced-motion` 与 `hover:hover` 各约 4 处；`env(safe-area…)` 0 命中 | dist/assets/*.css grep 计数 |
| 核心 dist 对 WebView 缺失 API 几乎零使用：`navigator.clipboard` 3 处（有 `execCommand` 兜底）、`target:"_blank"` 2 处（`noopener`）；`showOpenFilePicker`/`navigator.share`/`Notification`/`serviceWorker.register`/`indexedDB`/`getUserMedia`/`requestFullscreen` 均 0 | dist/assets/index-*.js grep |
| UI 插件是 cordis client 插件，经 `window.__DSH_BOOT__` 图按 `/plugins/??<pkg>/client.js` 以未压缩 ESM 加载；slot 注册 `ctx.slots.inject/register` | `dsh-web-frontend/src/main.ts:20-33`；`dsh-client-modules/src/index.ts:635`；`dsh-client-ui-secret-mask/src/client/index.ts:21-33` |
| **`mexiaosqwq/dsh-web-mobile`**：DSH client 插件（npm `dsh-web-mobile`，`dsh plugin --profile web add dsh-web-mobile`），MIT；底部 sheet 化弹窗、刘海安全区、窄屏输入区防重叠、手机档侧滑抽屉（会话/文件）、768–1023 限宽、≥1024 触屏适配、桌面 no-op；v3.3.x 宿主兼容 0.2.2+ | [README](https://raw.githubusercontent.com/mexiaosqwq/dsh-web-mobile/main/README.md)；网关 README:89-94 本就推荐它 |

### 1.3 Android WebView 能力边界（d2）

| 能力 | WebView | 壳的对策 |
|---|---|---|
| File System Access（`showOpenFilePicker`） | ✗ | `WebChromeClient.onShowFileChooser`（不实现则 `<input type=file>` 也无响应） |
| Web Share（`navigator.share`） | ✗ | JS bridge → `Intent.ACTION_SEND` |
| Notifications API | ✗（`Notification` 未定义） | bridge → 本地通知；`DOCUMENT_START_SCRIPT` 注入空实现防第三方插件 ReferenceError |
| `window.open` / `target=_blank` | 默认**静默失败** | `setSupportMultipleWindows(true)` + `onCreateWindow` |
| WebGL2 / `permessage-deflate` / 现代 CSS(`:has`、容器查询、嵌套) | ✓ | 无需处理；WebGPU 运行时探测 |
| Clipboard | ✓（https + 用户手势） | DSH 已有兜底；bridge 作备援 |
| `getUserMedia` / 全屏 | 需覆写 `onPermissionRequest` / `onShowCustomView` | 实现 |
| 版本 | 独立 APK，随 Chrome 6 周节奏更新；国产 ROM 供应商不一 | `WebView.getCurrentWebViewPackage()` 记入诊断 |
| androidx.webkit | 1.17.1：`addDocumentStartJavaScript`（页面脚本前执行，SPA 不重复注入）、Profile（独立 Cookie + `enqueuePreconnect` 预热） | 壳的两个核心工具 |

---

## 2. 架构与模块图

```
┌─────────────────────────── Android app（单 Activity + Views，~5 MB）───────────────────────────┐
│ MainActivity                                                                                   │
│  ├ DshWebView（核心，常驻；跨旋转/配置变更保留实例）                                              │
│  │   • 加载 https://<your-gateway-host>/（经网关注入 manifest + SW；服务端 dsh-web-mobile 做窄屏适配）  │
│  │   • DocumentStartScript（仅网关 origin）：window.DshShell bridge、Notification/share 垫片、    │
│  │     安全区 CSS 变量                                                                          │
│  │   • WebChromeClient：onShowFileChooser / onCreateWindow / onShowFullScreenCustomView /        │
│  │     onPermissionRequest / onRenderProcessGone                                                 │
│  │   • DownloadListener + blob/data 下载桥                                                       │
│  ├ PairingActivity（扫码 / 粘贴 ?t= 链接 / 手输）；zxing-core + CameraX                          │
│  ├ ServerProfiles（DataStore：名称、网关 URL；每个 profile 一个 WebView Profile = 独立 Cookie）    │
│  ├ ShellChrome：401/离线/重连遮罩、服务器切换、设置页（字号、后台通知、清除数据）                   │
│  └ NotifyService（可选，前台服务）：wss /api/remote.mux + $events → session/state → 本地通知      │
│ ShareReceiver（ACTION_SEND → session/prompt，经网关现有 API）                                    │
└──────────────────────────────┬─────────────────────────────────────────────────────────────────┘
                       HTTPS/WSS │ Cookie: dg_token=…（HttpOnly, Secure, 1 年）
┌──────────────────────────────▼───────── dsh-remote-gate（现有，不改或仅微调）─────────────────────┐
│ 令牌认证 · 自持 dsh-auth-* · Host/Origin 重写 · PWA 注入 + SW · 大图外链 · WS 裸管道 · 限流          │
└──────────────────────────────┬─────────────────────────────────────────────────────────────────┘
                               ▼  127.0.0.1:3080
                          dsh web（--profile web）+ client 插件 dsh-web-mobile（MIT）
```

**分层原则（不重复造）**：窄屏/触控布局 → `dsh-web-mobile`（服务端）；PWA/缓存/大图 → 网关（已有）；设备相关（安全区、IME、文件、下载、新窗口、分享、通知）→ APK。

---

## 3. 配对与凭据

1. 桌面打开网关控制面板（127.0.0.1:3089），首页二维码 = `https://<your-gateway-host>/?t=<token>`。
2. 手机：扫码 / 粘贴链接 / 手输 token + 域名（域名校验：必须是 https，允许用户改 host 以支持 lan 模式 `http://IP:3088`）。
3. 壳在 WebView（该 profile）加载该 URL → 网关 302 → `dg_token` 入 WebView Cookie 库 → 落 `./`。
4. 之后每次启动直接加载 `/`；收到 **401**（`onReceivedHttpError`）→ 原生遮罩"需要重新配对"。
5. **手机只持有网关令牌**；DSH 启动 token 与 `dsh-auth-*` 不下发（网关约束 12）。吊销 = 面板轮换令牌（全设备失效）。
6. 不另做 Keystore：`dg_token` 已是 HttpOnly + Secure，存于 `app_webview/`（app 私有目录）；`allowBackup=false` + `dataExtractionRules` 排除 `appwebview`。
7. 读取令牌给原生层用（通知/分享需 `Cookie: dg_token`）：`CookieManager.getCookie(url)`（原生 API 可读 HttpOnly）。

---

## 4. WebView 配置清单（`core/bridge` → 改名 `webshell`）

| 项 | 设置 | 依据 |
|---|---|---|
| JavaScript / DOM storage | 开 | — |
| `javaScriptCanOpenWindowsAutomatically` | 关；`setSupportMultipleWindows(true)` + `onCreateWindow`：同网关 origin → 内部二级 WebView；其他 → Custom Tabs | d2 A-10 |
| `allowFileAccess` / `allowContentAccess` | 关 | 安全 |
| `addDocumentStartJavaScript` | 脚本只允许 `{https://<your-gateway-host>}` origin rule（不用 `*`） | d2 B-1 |
| `addJavascriptInterface` | 仅暴露 `DshShell`（`@JavascriptInterface` 方法：`share`、`notify`、`openExternal`、`copy`、`getInsets`）；在 `onPageStarted` 校验 host 后再 `removeJavascriptInterface`/重绑 | 安全 |
| 缩放 | `useWideViewPort=false`、`loadWithOverviewMode=false`（按设备宽排版，不缩放）；`textZoom=100` 默认，设置项"跟随系统字号" | d2 B-9 |
| 深色 | `setAlgorithmicDarkeningAllowed(false)`；主题交给 DSH 自带 `dsh-client-ui-theme` | d2 B-4 |
| 渲染保活 | `setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, false)`；`onRenderProcessGone` → `destroy()` 后重建并重载（SW 缓存使重载近乎零流量） | d2 B-3/B-9 |
| 预热 | `Application.onCreate` 后台线程创建 WebView；`Profile.enqueuePreconnect(gateway)`；`CookieManager.flush()` 在 `onPause` | d2 B-2/B-10 |
| 配置变更 | WebView 实例放 ViewModel/retained，旋转不重载 | 体验 |
| 安全区 | edge-to-edge：`ViewCompat.setOnApplyWindowInsetsListener` 用 `systemBars()+displayCutout()+ime()` 给 WebView 加 padding；保留 `adjustResize` 兼容旧机 | d2 B-6；WebView 下 `env(safe-area-*)`=0，`dsh-web-mobile` 的安全区 CSS 在 Android 为 no-op，由原生补位（V3 验证） |
| 返回 | `OnBackPressedDispatcher`：`canGoBack()` → `goBack()`；否则默认（DSH 内部路由/抽屉自行处理；若 `dsh-web-mobile` 暴露关闭 API 则先调） | d2 B-5 |
| 文件选择 | `onShowFileChooser`（拍照/相册/文件；相机权限仅此申请） | d2 A-1 |
| 下载 | `DownloadListener` → `DownloadManager` **显式带 `Cookie` 头**（`CookieManager.getCookie`）；`blob:`/`data:` 需 bridge（DSH v0.2.1-rc.3 "web-file-downloads" 改为浏览器下载，形态待核，V6） | d2 B-7 |
| 全屏 / 权限 | `onShowFullScreenCustomView`；`onPermissionRequest` 仅对网关 origin 且已获运行时权限时 grant | d2 A-8/9 |
| 域名白名单 | `shouldOverrideUrlLoading`：网关 origin 放行；`market:`/`tel:`/`mailto:` 交系统；其余外链走 Custom Tabs | 安全 |
| 诊断 | `WebView.getCurrentWebViewPackage()` 版本、`DOCUMENT_START_SCRIPT` 特性检测、最近 401/断网事件（不含 URL 查询串，避免泄露 `?t=`） | — |

**DocumentStartScript 内容（网关 origin）**：
```js
// 1) 垫片：WebView 没有的 API，避免第三方插件 ReferenceError
if (!('Notification' in window)) window.Notification = { permission: 'denied', requestPermission: (cb) => cb && cb('denied') };
if (!navigator.share) navigator.share = (d) => window.DshShell?.share(String(d?.title ?? ''), String(d?.text ?? ''), String(d?.url ?? ''));
// 2) 安全区变量（Android WebView 的 env() 为 0）
const r = document.documentElement; r.style.setProperty('--shell-safe-t', '<insets.top>px'); /* …b/l/r */
// 3) 可选：把分享进来的文本投递到 composer（见 §7）
```

---

## 5. 渲染流畅度（重点）

| 问题 | 措施 | 验证 |
|---|---|---|
| 冷启动慢（隧道 ~160 KB/s） | 网关大图外链 + SW cache-first 已把首屏压到 ~1.99 MB、二次冷启动≈0；壳侧 `enqueuePreconnect` + WebView 预创建 | V13：首次 <30 s，二次 <3 s（Wi-Fi） |
| 后台被杀丢页面 | `RENDERER_PRIORITY_IMPORTANT` + 常驻实例；被杀后重建重载靠 SW；DSH 重连会按 `HISTORY_PAGE_OPTIONS`（`maxMessages:500`）补拉 ~1.1 MB（网关 PITFALLS §2）——接受 | V9 |
| 键盘遮挡输入区 | 原生 `ime()` insets；`adjustResize` 兜底 | V3 |
| 系统字号破坏布局 | `textZoom=100` 默认 | 设置项 |
| 手势冲突（返回 vs 侧滑抽屉） | 返回键优先 `canGoBack`；侧滑由 `dsh-web-mobile` 在页面内处理；预测性返回动画对 WebView 不可用，接受 | V4 |
| 流式输出卡顿 | DSH 前端自身问题（流式 Markdown 在 Web GUI 已有）；壳不介入；若实测卡，再评估网关 drip/心跳策略（现有 102 心跳对非 WebKit 生效） | 实测 |

---

## 6. 插件渲染（重点）

- UI 插件 = 浏览器端 React 模块，经 `/plugins/??<pkg>/client.js` ESM 加载；WebView 支持 ESM、WebGL2、Clipboard、`prefers-color-scheme` → **与 Chrome 同源渲染**。
- 插件用到的桌面专属能力（File System Access、Web Share、Notification、`window.open`）在 WebView 不可用 → §4 的垫片与 bridge 兜底；DSH 核心目前不用这些（§1.2），风险来自第三方插件。
- 插件内联大图已由网关外链到 `/dg-asset/`（需 `dg_token`，WebView 同源自动带）。
- `hover:hover` 守卫的悬浮交互（~4 处）在触屏上不可见，由 `dsh-web-mobile` 适配；`dsh-web-mobile-fix`（AcidGr）作第二候选，二者与网关互不冲突（网关 README:94）。
- 若 `dsh-web-mobile` 覆盖不到某页（如 DrawIO、终端）：全屏 custom view + 横屏支持；终端 xterm.js WebGL 可用，失败回退 canvas。

---

## 7. 原生增强（均走网关现有 API，不新增 DSH 侧接口）

### 7.1 分享到 DSH（`ACTION_SEND`）
`text/plain`、`text/x-uri` → `ShareReceiver` 选择目标会话（最近/新建）→ `POST https://<your-gateway-host>/api/session/prompt`（Cookie `dg_token`，信封 `{type:'client-request', rpcId, method:'session/prompt', payload:{args:{requestId, sessionId, mode:'queue', content:[{type:'text', text}]}}}`）。"新建"走 `session/create`（先 `session/list` 找 `blank && cwd` 匹配项复用，镜像 Web 端 `createInWorkspace`）。WebView 若在线会直接收到事件；否则重载。

### 7.2 通知（可选，默认关）
前台服务持 `wss://<your-gateway-host>/api/remote.mux`（Cookie `dg_token`，网关裸管道到 dsh）→ `open{streamId, endpoint:'$events'}`。`$events` 转发白名单含 `api-session/status`（网关 AGENTS.md v2 待办已查明）→ 收到后 `POST session/state` 读 `running/pendingInput` → `running` true→false 发"任务完成"，`pendingInput` 含 approval/question 发"待审批"。点通知深链进对应会话。
约束：需网关持有的 dsh Cookie 为 `interactions=answer`（浏览器路径 `GET /?token=` 铸造，未验证，V10）；无 GMS 不做出站推送；省电策略会杀后台，设置页给各厂商放行入口。

### 7.3 多服务器 / LAN-公网
`ServerProfile{ id, name, url }`，每 profile 一个 WebView Profile（独立 Cookie）。同一台机器若同时有公网与 lan 模式入口，可存两条，启动按"上次成功"选择；`dg_token` 按 authority 绑定，两者各自配对。

---

## 8. 安全

| 项 | 设计 |
|---|---|
| 凭据 | 仅 `dg_token`（HttpOnly/Secure/1 年）；`allowBackup=false`；`dataExtractionRules` 排除 `appwebview`；可选应用锁（BiometricPrompt） |
| 吊销 | 面板轮换令牌（全设备）；壳提供"清除本机数据" |
| TLS | 系统信任 + Let's Encrypt；WebView 无法 pin（接受）；**建议 VPS nginx 加 HSTS**（`add_header Strict-Transport-Security "max-age=31536000" always;`） |
| WebView | 关 file/content 访问；bridge 仅网关 origin；`addDocumentStartJavaScript` 限定 origin；`setSafeBrowsingEnabled(true)`；外链经 Custom Tabs |
| 日志 | 不记录含 `?t=` 的 URL；诊断导出脱敏 |
| 权限 | 相机（扫码/文件选择）、通知、前台服务（可选）、网络状态 |

---

## 9. 网关侧可选微调（均向后兼容，不改变安全模型）

1. VPS nginx 补 HSTS（d1 观测缺失）。
2. `nginx proxy_read_timeout 600s`（README 已建议，核对是否已配）。
3. 可选：`/pwa/manifest.json` 的 `share_target`（仅对 PWA 有意义，壳不依赖）。
4. 可选 v2：按设备令牌（网关自签发 device ticket），实现按设备吊销——不在首版。
5. 不需要：assetlinks.json（无 TWA）、`mobile/*` API（已废弃）。

---

## 10. 构建

- JDK 17 toolchain；SDK `platform-35` + `build-tools 35` + `cmdline-tools`（dl.google.com 直连可达，腾讯镜像备选）；Gradle 8.x；AGP 8.7.x；`org.gradle.jvmargs=-Xmx2g`。
- 依赖（全部 Apache-2.0）：androidx.webkit 1.17.1、androidx.browser、androidx.camera（CameraX）、`com.google.zxing:core`、androidx.core、Material Components（可选）。目标 APK < 6 MB。

---

## 11. 里程碑

| 阶段 | 内容 | 完成标志 |
|---|---|---|
| **M0 壳可用（½–1 天）** | 工程 + SDK；配对（扫码/粘贴）；WebView 配置清单（§4）；返回/键盘/安全区；文件选择；下载；新窗口；401 遮罩 | 真机对 `<your-gateway-host>` 完成一轮流式对话、附件、返回、旋转不重载（V1–V7） |
| **M1 适配与流畅度（1 天）** | Host 装 `dsh-web-mobile`（MIT）；评估 `-fix`；预热/保活；字号/深色设置；冷/热启动计时 | 抽屉/底部 sheet 可用；V8/V9/V13 |
| M2 增强 | 分享到 DSH；通知（可选前台服务）；多 profile | V10/V11 |
| M3 收尾 | 诊断页、HSTS 核对、LAN/公网切换、a11y | — |

---

## 12. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| `dsh-web-mobile` 与 rc.5 或后续版本不兼容 | 适配失效 | README 称兼容 0.2.2+；`-fix` 备选；最差回到桌面布局（仍可用） |
| 隧道吞吐低、首屏慢 | 体验 | 已有 SW + 大图外链；预热；提示 Wi-Fi 首次加载 |
| 国产 ROM WebView 内核旧/异构 | 渲染差异 | 诊断显示 WebView 版本；现代 CSS 依赖 ≥ Chrome 122；必要时提示更新 System WebView |
| `blob:` 下载不经 DownloadListener | 文件下载失败 | V6 核实；bridge 读取 blob → 原生保存 |
| `$events`/`interactions` 不满足通知链路 | 通知不可用 | V10 核实；否则通知改为"打开 App 时轮询 `session/state`" |
| 后台被杀 | 页面重载 | 保活策略 + SW；接受 |
| 网关令牌轮换 | 全设备 401 | 遮罩引导重新配对 |
| Android 15 强制 edge-to-edge | 内容被状态栏/键盘遮挡 | 原生 insets（V3） |

---

## 13. 验证清单

| # | 项 | 方法 | 通过标准 |
|---|---|---|---|
| V1 | 端到端 | 真机扫码配对 → 流式对话 | 正常渲染、流式输出、无 401 |
| V2 | SW 生效 | 二次冷启动观察网关流量统计 | 静态资源近零下行 |
| V3 | 安全区/IME | Android 15 真机弹出键盘 | composer 不被遮挡；状态栏不压内容 |
| V4 | 返回 | 抽屉打开时按返回 | 关抽屉→页内回退→退出，无白屏 |
| V5 | 文件选择 | 聊天附件选图 | 上传成功 |
| V6 | 下载 | DSH 文件菜单下载 | 保存成功；记录是否 blob: |
| V7 | 新窗口 | 点 `target=_blank` 链接 | 不被吞；外部走 Custom Tabs |
| V8 | `dsh-web-mobile` | rc.5 安装后手机访问 | 抽屉/底部 sheet 正常；桌面无回归 |
| V9 | 渲染进程被杀 | 开发者选项触发 renderer 崩溃 | 自动重建并回到会话 |
| V10 | 通知链路 | 原生 WS `$events` + `session/state` | 收到 `api-session/status`；`pendingInput` 可读 |
| V11 | 分享进来 | 系统分享文本到 App | 消息出现在目标会话 |
| V12 | 令牌轮换 | 面板轮换后打开 App | 401 遮罩 → 重新配对成功 |
| V13 | 启动时间 | Wi-Fi 冷/热各 3 次 | 首次 <30 s，二次 <3 s |
| V14 | WebView 供应商 | 测试机 `getCurrentWebViewPackage()` | 记录版本；`DOCUMENT_START_SCRIPT` 可用 |
| V15 | HSTS | `curl -I` 看响应头 | `strict-transport-security` 存在（VPS 侧） |

---

## 附录：经网关调用 DSH API（供通知/分享用）

```
POST https://<your-gateway-host>/api/<ns>/<method>
  Cookie: dg_token=<网关令牌>          （网关替换为自持的 dsh-auth-*；Host 重写由网关完成）
  Content-Type: application/json
  {"type":"client-request","rpcId":"<uuid>","method":"<ns>/<method>","payload":{"args":{...}}}
← 200 {"type":"server-response","rpcId":"<uuid>","result":{"ok":true,"value":...}}
← 200 {...,"result":{"ok":false,"error":{"code","message","details"}}}     ← 401 表示网关令牌失效

WSS wss://<your-gateway-host>/api/remote.mux   Cookie: dg_token=...
  ↑ {"type":"open","streamId":"s1","endpoint":"$events","payload":{"args":{}}}
  ↓ {"type":"item","streamId":"s1","value":{"type":"ready","clientId":"…","host":{"home":"…"}}}
  ↓ {"type":"item","streamId":"s1","value":{"type":"emit","event":"api-session/status","args":[…]}}
  ↓ {"type":"error","streamId":"s1","error":{…}}   /   {"type":"end","streamId":"s1"}
```
真源：`NM/dsh-client-connection/src/client/rpc.ts:40-57`、`NM/dsh-api-gateway/src/stream-protocol.ts:44-71, 234-257`（见 DESIGN-REVIEW §1.2 ★）。
