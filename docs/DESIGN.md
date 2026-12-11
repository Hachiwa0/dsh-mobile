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

## 未实现（2026-12-06 按当前代码核实更新；整改方案-20261205 的旧清单大多已落地，此处只列真实缺口）

- 直连 DSH 配对**已落地**（T4.1，`?t=` 配对 + CookieJar）；真机端到端（A8）仍待用户实机验证
- 旧清单中已落地并从本清单移除：Gradle wrapper/CI（GitHub Actions 绿）、签名出仓、README/LICENSE/CHANGELOG、自适应图标、AppViewModel ≤300 行、version.properties 单一真源、GLM 额度移入设置页、data 层空 catch 收口（check.sh 门禁）
- 真实缺口（见 `docs/plans/原生对齐审计与重构方案-20261206.md`）：工具真实输出（0.1 整改中）、审批归属（0.2 整改中）、wire 契约层（0.3）、transcript 节点模型（阶段 1）、工具视图（阶段 2）、真队列/todo/goal/plan（阶段 3）、目录实时化/jobs/schedule（阶段 4）、golden 回放与 COVERAGE CI 门禁（阶段 5）

## 明确不做（边界）

见 `docs/plans/整改方案-20261205.md` §1.3：不加功能、不重写 reducer/Markdown/ChatScreen 交互、不引新三方库、不做 i18n/F-Droid。（平板/折叠屏：2026-12-11 经作者定案改为**做完整两栏**，见 `docs/plans/UI原生度拉满方案-20261211.md` §U10，推翻本文早期“不做平板”。）
