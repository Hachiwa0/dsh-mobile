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

## Roadmap（0.7.0 不做清单）

以下内容在 0.7.0 范围冻结内**不做**，请勿顺手添加：文件/附件增强、追问增强、WebView 面板、系统通知、分享、多服务器管理、i18n、平板适配、F-Droid。
