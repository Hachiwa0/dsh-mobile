# DSH Mobile — 技术设计（收敛版）

> 本文件由 DESIGN-v0.4 收敛而来（2026-12-05），只保留"已实现 / 未实现"两栏。
> 历史设计稿见 `docs/archive/`；计划与方案见 `docs/plans/`；协议事实见 `docs/PROTOCOL.md`。
> 版本单一真源：根目录 `version.properties`。

## 已实现（0.6.x 现状）

- 聊天核心：会话列表、流式对话（delta 帧）、Markdown/代码块渲染、审批/追问（interactions）
- 会话管理：workspace 分组、pin/archive、搜索、冷启动本地缓存恢复
- 模型选择与推理档位（catalog + efforts 下钻 pane）
- 设置页：服务器连接（网关 `dg_token`）、凭据、外观、权限预设（permission-presets 对标）
- 网关连接：`DshGateway` 经 remote-gate WebSocket，`dg_token` 认证
- 附件/图片（LruImages）、GLM 额度面板（待 T5.1 移出主界面）
- 崩溃收集 CrashHook；单元测试约 1,253 行

## 未实现（对照 docs/plans/整改方案-20261205.md 验收清单）

- 直连 DSH 配对（CookieJar，接受启动 URL `?t=`；A8）——现只认 `dg_token` + 个人域名默认值（A11 未达）
- 双模式配对 UI 与错误分型（403/TLS/超时/令牌无效）（T4.2）
- Gradle wrapper、官方仓库解耦、CI（A4/A5）
- README/LICENSE/CHANGELOG、自适应图标、network_security_config（阶段 2）
- 架构：AppViewModel 1,710 行未拆（A6 要求 ≤300）；全局单例 InteractionCenter/LruImages 未治理；data 层空 catch 未收口（T3.x）
- 背压：frames 无有界队列（T3.4）
- GLM 额度移出主界面、默认关闭（A12）
- versionName 单一真源已在 T0.4 落地，文档引用同步中（A10）

## 明确不做（边界）

见 `docs/plans/整改方案-20261205.md` §1.3：不加功能、不重写 reducer/Markdown/ChatScreen 交互、不引新三方库、不做 i18n/平板/F-Droid。
