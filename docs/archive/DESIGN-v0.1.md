> 已被 docs/DESIGN.md 取代（2026-12-05）。本文件仅存档，不再更新。

# DSH Mobile — 安卓原生客户端技术设计

**状态**: 设计稿 v0.1(待评审)
**目标平台**: Android(Kotlin + Jetpack Compose)
**对接服务端**: DeepSeek Harness (DSH) `--profile web`,已验证版本 `0.2.2-rc.5`
**日期**: 2026-12-04

---

## 1. 目标与非目标

### 目标

做一个像 DeepSeek 官方手机 App 一样流畅的原生安卓客户端:

- 聊天核心:会话列表、流式对话输出、Markdown/代码块渲染
- 手势导航:左缘侧滑抽屉(会话列表),全屏沉浸式聊天页
- 模型选择与推理档位切换
- 设置页(服务器连接、凭据、外观)
- 插件适配:Host 侧插件自动生效;UI 插件经内嵌 WebView 面板使用
- 支持局域网直连与公网部署(TLS/反代)两种连接形态

### 非目标(首版)

- iOS 版(架构上不排除,Kotlin 多平台可后续评估)
- 离线使用(DSH Web GUI 本身也无 service worker,实时对话必须连服务器)
- 文件工作区管理、终端、DrawIO 等重交互功能(走 WebView 面板兜底)

---

## 2. 现成项目调研结论

**结论:预计不存在可直接使用的现成开源项目,自研。**

- DSH 是全新生态:npm 包 `@deepseek-ai/dsh` 2025 年 10 月前后才首发,当前最新稳定版 `0.2.2-rc.5`;官方仓库 `github.com/deepseek-ai/deepseek-harness`。
- 已查安装包内全部 484 份文档,无任何官方移动客户端计划;文档中的 "android" 字样仅为 koffi 的 arm64 预编译依赖(Termux 场景)。
- **限制说明**:本机当前网络仅白名单域名可达(npmmirror),GitHub/Gitee/搜索引擎均不可达,无法完成 GitHub 检索验证。网络恢复后可复核一次;即使有第三方项目,基于 DSH API 尚在快速演进(0.1→0.2 大量破坏性升级),复用价值预计有限。

---

## 3. 服务器侧前提(连接与安全)

DSH Web 服务的信任模型(源:[client-connection README](../../.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/dsh-client-connection/README.md)):

| 部署形态 | 配置 | App 行为 |
|---|---|---|
| 局域网直连 | `dsh --profile web --host <局域网IP>`(不接受 `0.0.0.0` 通配) | Host 头为绑定 IP 字面量即可过信任栅栏,无需 trusted-host |
| 公网(TLS 监听器) | `--tls-cert/--tls-key --public-url https://... --trusted-host app.example` | Host 头须匹配 trusted-host 条目 |
| 公网(反代) | 剥前缀代理 + `--trusted-host` | 同上 |

- 认证:非浏览器客户端走 `GET /connect?token=<启动token>&interactions=answer` → 302 返回 mux 目的地 + 签名 API Cookie(HttpOnly、SameSite=Strict、host-only、默认 30 天)。**App 是"API caller",用 Cookie,不用浏览器存储。**
- 启动 token 在 `dsh web:` 启动 URL 的 `?token=` 参数里,泄露即失控。**App 引导流程:桌面端出示启动 URL 的二维码 → 手机扫码或粘贴 → 自动完成 /connect 握手。**
- 首版建议局域网 HTTP 起步;公网必须 TLS(token 明文暴露在 http 链路上)。

---

## 4. 协议规范

### 4.1 认证流

```
1. 用户扫码/粘贴得到 base URL + token
2. GET {base}/connect?token=...&interactions=answer   (允许重定向跟随,取 Set-Cookie)
3. 保存 Cookie(按 authority 隔离存储,EncryptedSharedPreferences)
4. 后续所有 HTTP/WS 请求带该 Cookie;401 时重新引导配对
```

### 4.2 单次 RPC(Unary)

```
POST {base}/api/<namespace>/<method>
Content-Type: application/json
{"args": { ... }}
→ 200 JSON 结果(含二进制附件时为 multipart,首版不依赖)
```

已核对的端点清单(生成物 `lib/typert.remote-client.js`,0.2.2-rc.5):

| 用途 | 端点 | 模式 |
|---|---|---|
| 会话列表 | `session/list` | unary |
| 新建会话 | `session/create` | unary |
| **发送消息** | `session/prompt` | unary |
| **实时事件流(聊天输出)** | `session/follow` | **stream** |
| 历史分页 | `session/page` | unary |
| 会话状态 | `session/state` | unary |
| 取消生成 | `session/cancel` | unary |
| 改名 / 删除会话 | `session/rename` / `session/control` | unary / stream |
| 模型目录 / 切换模型 | `session/modelCatalog` / `session/selectModel` | unary |
| 全局状态 / 投影订阅 | `session/observeState` / `session/observeProjections` | stream |
| 搜索 | `session/search` | unary |
| 设置读写 | `settings/describe` / `settings/update` / `settings/mutate` | unary |
| 凭据管理 | `credentials/describe` / `set` / `unset` | unary |
| 目标(Goal) | `goals/*` | unary |
| 追问应答(审批/选择题) | `userQuestions/answer` | unary |
| 子代理 | `subagents/prompt` / `interruptByUser` | unary |
| 技能列表 | `skills/list` | unary |

### 4.3 流与事件(WebSocket mux)

- 单条物理 WebSocket:`{base}/api/remote.mux`,承载多条可独立取消的逻辑流。
- 逻辑流帧:`open` / `item`(下行产出、上行 `send`)/ `end`(半关闭)/ `cancel`;上行有 262144 字节 inbox 上限,超限 `gateway/uplink-overflow`。
- 全局事件源:内部逻辑端点 `$events`,打开后首帧 `{type:'ready', clientId, host:{home}}`,此后推增量事件;`interactions=none` 的 Peer 收不到,App 用 `answer`。
- 聊天流式路径(实现期二选一,按帧捕获结果定):
  - **A(首选)**:`session/follow` 逻辑流,按会话订阅增量 turn 事件;
  - B:全局 `$events` + 客户端按 sessionId 过滤。
- 心跳:服务端 2s Ping,客户端 WS 协议层自动 Pong;两个周期无活动服务端断链。
- 压缩:升级协商 `permessage-deflate`,服务端出站 JSON ≥1024 字符才压缩;OkHttp 原生支持该扩展,无需特殊处理。

### 4.4 断线重连(客户端实现,与 Web GUI 同策略)

- 指数退避 + 50%–100% 抖动:500ms→1s→2s→4s→8s→10s 封顶,持续重试;
- 网络不可用(`ConnectivityManager`)时挂起,恢复后立即重试;
- 重连成功以重新收到 `$events` 的 `ready` 帧为准;期间 UI 显示"重连中"状态条。

### 4.5 实现期待验证项

- [ ] mux 帧 JSON 字段名(open/item/end/cancel 的具体键名、streamId 字段)— 读 `@deepseek-ai/dsh-api-gateway/lib` 源码或启动本地服务抓包;
- [ ] `session/follow` 的 args 签名与事件 payload 结构;
- [ ] Cookie 在 `/connect` 302 中的确切下发方式(直接 Set-Cookie 还是经 mux 目的地路径)。

验证方式:本机起 `dsh --profile web`,用 curl/Node 脚本按上述协议手工走通一遍,再固化到 Kotlin。

---

## 5. App 架构

```
app(单 Activity + Compose Navigation)
├── core/protocol     连接层:Cookie 管理、RPC client、mux WS、重连状态机
├── core/model        协议 DTO(kotlinx.serialization)、会话/事件模型
├── core/data         仓库层:SessionRepository、SettingsRepository、凭据存储
├── feature/pairing   配对引导(扫码/粘贴 token)
├── feature/sessions  会话列表 + 抽屉
├── feature/chat      聊天页(流式渲染、追问卡片、审批卡片)
├── feature/settings  模型/设置/凭据
├── feature/plugins   插件 WebView 面板
└── design            主题、排版、通用组件(Material 3)
```

- 语言/框架:Kotlin 2.x + Jetpack Compose + Material 3;协程 + Flow。
- 网络:OkHttp(HTTP unary + WebSocket)+ kotlinx.serialization。
- DI:手动构造(项目规模不需要 Hilt)。
- 持久化:会话元数据缓存(DataStore)、Cookie(EncryptedSharedPreferences)。
- 性能(对标 DeepSeek App 流畅度):R8 全模式、Baseline Profile、`LazyColumn` 稳定 key、流式 Markdown 用增量解析(仅重渲染最后一个块)、大代码块折叠。

### 关键交互

- **左滑抽屉**:`ModalNavigationDrawer` + 左缘手势(从屏幕左缘右滑拉出会话列表,与 DeepSeek App 一致);聊天页顶部左上角入口兜底。
- **聊天页**:底部输入框自适应键盘(`imePadding()`),发送即本地乐观插入用户气泡,流式增量渲染回复;生成中显示停止按钮(`session/cancel`);审批/选择题经 `userQuestions/answer` 渲染为原生卡片。
- **会话事件断线**:重连后用 `session/page` 补拉缺失区间。

---

## 6. 插件适配方案

| 插件类型 | 运行位置 | 原生 App 适配 |
|---|---|---|
| 工具 / 技能 / Agent preset / 审批流 / 定时任务 | Host(服务器) | **零适配自动生效**,聊天里直接体现 |
| UI 槽位插件(React 客户端模块) | 浏览器 | 内嵌 **WebView 面板**:按路由加载 Web GUI(共享同一 Cookie),如设置子页、插件详情、侧栏面板 |

WebView 面板实现要点:
- `CookieManager` 预置 API Cookie(与原生层同源),免二次登录;
- 按 slot/路由打开全屏 sheet 或标签页,关闭即回原生界面;
- 该机制同时兜底一切原生暂未实现的功能(文件浏览、终端等)。

---

## 7. 工程与构建环境

- minSdk 29 / targetSdk 35 / Kotlin 2.x / AGP 8.7+(Java 17 工具链;本机 Java 25 可运行 AGP,如遇兼容问题用 toolchain 降级)。
- **本机无 Android SDK**,需安装 cmdline-tools + platform 35 + build-tools(约 1GB)。⚠️ 本机网络受限,`dl.google.com` 可能不可达,备选国内镜像:
  - SDK:Tencent `https://mirrors.cloud.tencent.com/AndroidSDK/`(sdkmanager `--proxy` 或直接下载 zip 解包);
  - Gradle 发行版:Tencent `https://mirrors.cloud.tencent.com/gradle/`;
  - Maven 依赖:阿里云 `https://maven.aliyun.com/repository/{google,central,gradle-plugin}`(settings.gradle.kts 镜像仓库优先)。
- 验证:本机无模拟器条件,产出 `assembleDebug` APK 侧载真机;连接层协议先用 Node 脚本对本地 DSH 实例验证后再移植。

---

## 8. 里程碑

| 阶段 | 内容 | 完成标志 |
|---|---|---|
| M0 协议验证 | Node 脚本走通 /connect → RPC → mux 流;确定帧字段 | 脚本能完成一轮流式对话 |
| M1 聊天核心 | 工程脚手架、连接层 Kotlin 化、会话列表抽屉、聊天页流式渲染 | APK 装机完成真实对话 |
| M2 完整体验 | 模型选择、设置/凭据页、审批/追问卡片、Markdown/代码高亮完善、重连状态条 | 日常可用 |
| M3 插件面板 | WebView 面板、Cookie 共享、路由直达 | UI 插件在 App 内可用 |
| M4 部署形态 | TLS/公网连接、证书校验、二维码配对工具 | 局域网与公网均可连 |

---

## 9. 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| DSH API 快速演进,0.2→0.3 可能有破坏性变更 | 协议层返工 | 协议层独立成 `core/protocol` 模块,版本握手时校验(`$events.ready` 后读 Host 版本),不匹配时提示升级 |
| mux 帧格式文档未完全公开 | M1 延期 | M0 优先验证;实在不通则退化为纯 HTTP 轮询 `session/page`/`state`(体验降级但可用) |
| 国内网络拉取 Android SDK/依赖受阻 | 环境搭建受阻 | 使用 §7 国内镜像;必要时离线包 |
| `permessage-deflate` 与 OkHttp 的边界行为 | 流卡顿 | 可升级请求不带扩展(服务端 `'none'` 模式兼容) |
| WebView 面板体积/内存 | 低端机吃紧 | 按需初始化,面板关闭即销毁 |
