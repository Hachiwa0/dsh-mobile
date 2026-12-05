# Changelog

## 0.7.0（未发布）

- 直连 DSH：配对页接受完整启动 URL（含 `?t=`），Cookie 持久化；保留网关 `dg_token` 兼容
- 配对错误分型提示（403 / TLS / 超时 / 令牌无效）
- 架构止血：AppViewModel 拆分为 5 个 Store（≤300 行）；全局单例治理；错误通道收口；delta 帧有界队列
- 工程化：Gradle wrapper、官方仓库、GitHub Actions CI、gitleaks 扫描
- 公开准备：README/LICENSE/CHANGELOG、自适应图标、network_security_config（release 禁明文）
- 移除默认个人域名；GLM 额度功能移出主界面并默认关闭

## 0.6.0（2026-12-05）

- 初版功能：网关配对（`dg_token`）、流式对话、会话列表、审批/追问、模型选择、权限预设、GLM 额度面板
