# DSH Mobile

> **Unofficial** 安卓客户端（Kotlin + Jetpack Compose），用于在手机上连接并使用 [DeepSeek Harness (DSH)](https://github.com/deepseek-ai/DeepSeek-Harness)。
> 本项目与 DeepSeek 官方无关。

![截图占位](docs/screenshots/TODO.png)

## 特性

- 流式对话、Markdown/代码块渲染
- 会话列表（workspace 分组、置顶/归档、搜索）
- 审批 / 追问（interactions）推送与应答
- 模型与推理档位切换
- 权限预设（对标 DSH permission-presets）

## 连接依赖与部署形态

App 只需要能通过 HTTP/WebSocket 访问到你的 DSH Web 实例。按你的网络环境三选一：

### A. 本机直连（最简单）

- 依赖：一台跑着 DSH 的机器 + 手机在同一局域网（或模拟器/USB）。
- DSH 启动示例：
  ```bash
  dsh --trusted-host 192.168.1.20:3080   # 手机将访问 http://192.168.1.20:3080
  ```
- 模拟器：`adb reverse tcp:3080 tcp:3080` 后粘贴 `http://127.0.0.1:3080/?t=…`。

### B. VPS + 中继（Tailscale / WireGuard / 反代，推荐远程使用）

- 依赖：一台 VPS 跑 DSH；手机与 VPS 之间有可达通道（Tailscale/WireGuard 组网，或带 TLS 的反向代理如 Caddy/Nginx）。
- DSH 启动示例（反代域名形态）：
  ```bash
  dsh --public-url https://dsh.example.com --trusted-host dsh.example.com:443 --tls-cert /path/fullchain.pem --tls-key /path/privkey.pem
  ```
- 手机粘贴 `https://dsh.example.com/?t=…`。

### C. 网关中继（remote-gate 形态，兼容旧部署）

- 依赖：`dsh-remote-gate` 类网关服务（手机 → 网关 → DSH），配对凭据为 `dg_token`。
- 手机填网关地址 + `dg_token`。0.7.0 起直连模式优先，网关模式保留为兼容路径。
- 你的现网组合（本机 DSH + VPS 上的网关中继）即属此类：DSH 不需要公网暴露，网关负责转发。

**安全提示**：launch token 只应出现在你自己的启动输出里；公网部署务必走 TLS，并把 `--trusted-host` 限制为实际访问的 host:port。

## 连接方式

### 方式一：直连 DSH（推荐，0.7.0 起）

DSH 本机或局域网直接访问，粘贴**完整启动 URL**（含 `?t=` 令牌）：

```
http://127.0.0.1:3080/?t=<launch-token>
```

- 本机：模拟器/USB 反向代理（`adb reverse tcp:3080 tcp:3080`）访问 `127.0.0.1:3080`
- 局域网/公网：DSH 启动时加 `--trusted-host <手机访问的authority>`；有域名建议 `--public-url https://<domain> --tls-cert ...`
- Cookie 持久化约 30 天；DSH 重启后启动令牌变化，但 Cookie 仍有效，无需重新粘贴

### 方式二：网关（兼容旧版）

若你已有 remote-gate 部署，可粘贴网关地址 + `dg_token` 配对（旧版本兼容路径）。

## 常见问题

**403 Forbidden**：DSH 只接受 `--trusted-host` 列出的 authority。手机访问用的主机名:端口必须出现在其中，例如：
```bash
dsh --trusted-host 192.168.1.20:3080
```

**TLS 证书错误**：自签证书请用系统可信的 CA（反代 + Let's Encrypt），或在受信网络内使用 http（仅 debug 包允许私网明文）。

**连接超时**：确认手机与 DSH 在同一网络/VPN（推荐 Tailscale/WireGuard），且 DSH 监听地址不是仅 `127.0.0.1`。

## 兼容版本

| App 版本 | DSH 版本（已验证） | 说明 |
|---|---|---|
| 0.6.x | 0.2.x（经网关） | 仅 `dg_token` |
| 0.7.0 | 0.2.x（直连 + 网关） | Cookie 直连，网关兼容 |

## 构建

要求：JDK 21、Android SDK 35。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug   # 测试 + debug 包
./scripts/ci.sh                                       # 与 CI 等价（含 lint、未签名 release）
```

签名：release 构建需要在仓库根目录放 `keystore.properties`（storeFile 指向仓库外的 keystore 文件）。见 `docs/ENV.md`（网络环境说明）。

## 明确不做（手机端）

以下为审计方案 §5「明确判掉」清单，逐条登记（不做 + 理由），并进 `docs/COVERAGE.md`
由 `scripts/coverage.py` 门禁强制——新增端点/事件若属此类必须显式登记，否则 CI 红：

- **右栏 docking 全套**（文件树 / 文档预览 / 浏览器 tab / 终端）：手机没有三栏布局的屏幕面积，文件读取改走工具卡与交付卡。
- **插件市场与管理**：插件装卸属宿主侧管理动作，手机端只消费已装插件的效果。
- **原生目录选择器**（directoryPicker/*）：桌面文件树交互形态，手机上以会话内引用（fileReferences）替代。
- **`open-in-app` / reveal in Finder**（session/openWorkspacePath 家族）：手机没有宿主文件系统可打开，换 Android Intent 分享/外链。
- **文件拖拽**：手机无拖拽输入设备；附件走系统选图/选文件。
- **trajectory 时间轴缩放拖拽**：手机保留账本列表（线性回放），时间轴拖拽依赖鼠标级精度。
- **团队任务板交互**：只读展示可留（team/* 事件渲染），队列投递/任务编辑不做。
- **workflow-run 三层折叠**：只读展示可留，三层折叠导航是桌面悬停交互。
- **i18n**：单语（中文）发布，翻译成本大于收益。

判断依据：这些能力在手机上要么没有输入设备（拖拽、悬停、右键），要么没有屏幕面积（三栏 docking），要么宿主侧能力对手机无意义（reveal in Finder）。完整端点/事件级登记见 `docs/COVERAGE.md`。

### Roadmap

旧版「0.7.0 不做清单」（文件/附件增强、追问增强、WebView 面板、系统通知、分享、多服务器管理、平板适配、F-Droid）已被
审计方案 §3.6 修正：真正的能力缺口不在旧清单，而在协议层与节点模型（工具输出、审批归属、流式协议等）。
当前范围以 `docs/COVERAGE.md` 的登记表与覆盖矩阵为准——那里逐条登记了每个未接入端点/事件的「不做理由」或「排期」。

### GLM 额度（实验功能）

GLM 额度展示为**实验功能，默认关闭**（决策 D-GLM）：不在主界面出现任何入口；仅可在侧栏「实验功能」中显式开启后配置 GLM API Key（仅保存在本机 `filesDir/glm-key.json`）。该功能会把第三方（智谱 bigmodel.cn）凭证存于本机并向其发起网络请求，**第三方凭证风险自负**；应用作者不对该第三方服务的可用性与安全性负责。
