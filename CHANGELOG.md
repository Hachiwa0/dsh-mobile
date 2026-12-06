# Changelog

## 0.8.0（2026-12-06）

- 界面对齐原生 DSH（依据 native-ui-spec-20261206.md 逐条核对源码）：
  - 新增设置页（外观/统计胶囊显示/实验功能/崩溃日志/关于），会话级设置不入全局页
  - 权限入口移入输入框控制行（透明 pill + fullAccess/autoReview 确认），`/permission` 同源
  - 图标严格对齐原生（IconMap 集中映射：AddComment/PushPin/Storage 等）
  - composer 控制行重排：+ 附件/命令、权限、模型·推理档、四态发送按钮
  - 统计/用量读数移到输入框下方居中无边框（token 图标对齐原生 Storage）
  - 侧边栏对齐：32dp 行、相对时间、橙色待审徽标、置顶指示
  - 顶栏：连接状态芯片 + 连接设置对话框合一，窄屏自动换行
  - `/` 斜杠命令菜单（含中文别名，/compact /permission 可执行）
- 「统计胶囊=隐藏」保留上下文环，只隐藏活动/用量读数
- 82 个单元测试；CI 绿

## 0.7.0（未发布）

- 直连 DSH：配对页接受完整启动 URL（含 `?t=`），Cookie 持久化；保留网关 `dg_token` 兼容
- 配对错误分型提示（403 / TLS / 超时 / 令牌无效）
- 架构止血：AppViewModel 拆分为 5 个 Store（≤300 行）；全局单例治理；错误通道收口；delta 帧有界队列
- 工程化：Gradle wrapper、官方仓库、GitHub Actions CI、gitleaks 扫描
- 公开准备：README/LICENSE/CHANGELOG、自适应图标、network_security_config（release 禁明文）
- 移除默认个人域名；GLM 额度功能移出主界面并默认关闭

## 0.6.0（2026-12-05）

- 初版功能：网关配对（`dg_token`）、流式对话、会话列表、审批/追问、模型选择、权限预设、GLM 额度面板
