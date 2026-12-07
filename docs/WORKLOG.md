# WORKLOG

> 纪律（指导书 B5）：提交信息禁止手写行数增减（如「-199 行」），量化声明只引用 `scripts/check.sh` / `wc -l` 的实测值；`scripts/check.sh` 段 [f] 强制。下表「一行结果」为工具实测值口径。

日期 | 任务号 | 一行结果 | commit
---|---|---|---
2026-12-05 | 基线修复 | 修复 12-05 半成品遗留的 20+ 处编译错误，test+debug+release 全绿（不改行为） | 389c27a
2026-12-05 | T0.1 | release.keystore → ~/.android-keys/dsh-mobile.jks；keystore.properties 出库；缺配置时 assembleRelease 失败 | 90e4fd8
2026-12-05 | T0.2 | .gitignore 补 keystore/jks/ref/apk/crash 等 | 6b0e75e
2026-12-05 | T0.3 | git init -b main；4 个提交；tag pre-cleanup-20261205；ls-files 无敏感文件 | 28e1402
2026-12-05 | T0.4 | version.properties 单一真源（0.7.0/8）；build 脚本只读该文件 | 53e8d66
2026-12-05 | T0.5 | docs/ 收敛：DESIGN.md 新建，PROTOCOL.md 汇 wire 事实，5 份旧稿入 archive，plans 归位 | d2350f7
2026-12-05 | T1.1 | Gradle 8.9 wrapper 落地，./gradlew 构建验证通过 | a1b4bf6
2026-12-05 | T1.2 | settings.gradle.kts 官方仓库；gradle.properties 去本机 hack；ENV.md 沉淀本机命令 | 25722c7
2026-12-05 | T1.3/T1.4 | CI workflow + scripts；allowUnsignedRelease 逃生口验证（有配置失败/带参数成功）；lintDebug 通过 | 2d3fee8
2026-12-05 | T2.1 | gitleaks 8.24.3 detect --no-git：no leaks found；CI 加 secrets job | f2a9d43
2026-12-05 | T2.2 | DEFAULT_BASE 删除（A11 达标）；ref 个人配置删除；docs 路径占位化 | 92cf267
2026-12-05 | T2.3 | README/LICENSE/CHANGELOG 落地，0.7.0 不做清单写入 README | f254d98
2026-12-05 | T2.4 | 自适应图标/NSC/enableOnBackInvoked 落地；aapt 验证 icon 与 manifest 属性；发送热区已有 48dp | 6f4ebd2
2026-12-05 | T3.1 | VM 1710→297 行；5 Store + Models 拆出；55 测试全绿；UI 零改动 | 1086259
2026-12-05 | T3.2/T3.3 | 单例治理+错误收口（InteractionCenter/ImageCache/CrashHook 限额脱敏；Result 透传）；独立 worktree 验证可构建 | a346f90
2026-12-05 | T3.4 | 背压：delta 有界 256 DROP_OLDEST，结构帧不丢；新增 DeltaBackpressureTest | f9b5bba
2026-12-05 | T4.1/T4.2 | 直连 CookieJar + 双模式配对 + 错误分型；PairingLogicTest 18 例；网关兼容保留 | 191a888
2026-12-05 | T5.1 | GLM 移出主界面：实验开关默认关，入口在抽屉；A12 达标 | 5a5c60d
2026-12-05 | T5.2 | 0.7.0 不做清单写入 README Roadmap | 8d58d20
2026-12-05 | T5.3 | v0.7.0 发布：signed release SHA256=caf93de7e7b5bbd1a7072f06b7af6558d222b34ce5b1d3023ac292eaa0c68cb1（真机完整会话待验） | TAG
2026-12-06 | align-polish | C2 图片加载/B4 核验/A7 优先级修正/回放回归；79 测试全绿 | 171f914
2026-12-06 | robustness | 分页 checkpoint marker/summary 回填/search 守卫/死代码；新增 3 回归用例 | 8529d6f
2026-12-06 | T1.3 验收 | CI 全绿（build+test+lint+未签名 release+gitleaks）；v0.7.0 GitHub Release 已发布并附 APK | 420db28
2026-12-06 | final-polish | pinned/archived/rename 同代守卫；崩溃日志查看分享清空 | 438c9e2
2026-12-06 | ui-composer | 批A 5 卡：权限 pill/+钮/四态发送/模型·effort/dock 下移/斜杠菜单；82 测试全绿 | 0a91ef9
2026-12-06 | ui-chrome | 批B 4 卡：设置页/IconMap/侧边栏重样式/ConnectionChip；82 测试全绿 | 0758d28

## 2026-12-06 12-06 用户三反馈（94ec9ee）
- 侧边栏 resting 行回加橙色小徽标：pendingKind → warn 色 16% 底胶囊，文案复用 pendingLabel（等待审批/计划待审/等待回答）。
- 「统计胶囊=隐藏」只隐藏 ComposerDock pills，ContextMeter 环保留（ChatScreen ComposerZone 条件下移）。
- 设置页删除「权限模式」行（会话级设置不入全局设置页）；入口保持 composer 权限 pill 与 /permission 命令。
- 验证：testDebugUnitTest + assembleDebug 绿，check.sh ALL PASS，AppViewModel 300 行，已推送 origin/main。

## 2026-12-06（下午）· 用户实机反馈整改（4 提交）
- 图标：adaptive 前景重做（透明底居中剪影）+ mdpi–xxxhdpi 全密度 legacy。
- 设置页补齐 11 项：默认权限（新会话自动应用）、语言、字号 12–20（正文真实缩放）、工作步骤展示/收起时机/收起后回复、代码工作视图（原始调用轨迹）、快捷键清单、繁忙发送（排队/追加/拦截，真实排队逻辑）、性能与用量详细程度（原统计胶囊改名迁移）。
- Composer：发送键 30dp 四态重做；斜杠菜单锚到输入框正上方 + 水平 clamp；用量胶囊省略号 + 面板边距 clamp；IME 弹出跳顶修复（inset 稳定门控）。
- 会话屏：侧边栏恒 50% 宽 + 全行省略保护 + 视觉收敛；状态行补 Psychology/WarningAmber 图标；goal/plan/feedback/export 放开（走 commands/execute，中文别名 + badge）。
- 质量：testDebugUnitTest + assembleDebug 绿、check.sh ALL PASS、AppViewModel 300 行。

## 2026-12-06（傍晚）· 阶段 0「止血与真相」完成（审计方案 5 卡）
- 0.1 工具输出：tool/result 的 message.content/meta/error 全链路接入，展开区四小节，bash stdout 可见。
- 0.2 审批归属：删三层启发式直取 agentId；接 session/state 权威 {running,pendingInput}；徽标/运行点权威化。
- 0.3 wire 契约：RemoteSpec 声明表收编 19 处调用点；error 结构化分型优先、正则兜底。
- 0.4 文档纠偏：撤回无证据结论；追问 payload 换为源码核实事实；审计方案入库。
- 5.1（提前）：golden 回放防线（两份抓包，未知事件白名单+节点快照断言）；顺带修 turn 计时壁钟泄漏。
- 质量：109 测试全绿（+20）、AppViewModel 299 行、check.sh ALL PASS。

## 2026-12-06（晚）· 阶段 1「transcript 节点模型」完成（5 卡）
- 1.1 ChatNode 键控模型（双写过渡，投影收口三入口，golden 双写一致性断言）。
- 1.3 补 13 类事件分支（plan/todo/goal/steering/审批记录/job/model-retry 等，22 条新单测）。
- 1.4 流式协议分代修复（start/end 帧、revision/attemptId/nextIndex 守卫、snapshot 流恢复，对照原生 assistant-stream 实证）。
- 1.2 消息列表切节点驱动渲染（registry 分派 + 原生 key 正名，ChatScreen -199 行）。
  - 更正：e125db4 提交信息中的 -199 为误写，实测 -81（1252 → 1171）；见 check.sh [f] 纪律。
- 1.5 SessionReducer 975→587 行（Parsers/Turn/History 主题外迁，纯移动零行为变化）。
- 质量：148 测试全绿（阶段 1 +39）；COVERAGE.md 白名单建账（ChatScreen/SettingsScreen 带排期）。

## 2026-12-06（夜）· 阶段 2「工具视图」完成
- 2.1 分派表 ToolViewDispatcher（专名+前缀两跳路由，GenericToolCard 兜底）。
- 2.2 bash：等宽输出 + [exit code:N]/signal 胶囊（terminal-card-model 同款解析）。
- 2.3 read：path/offset/totalLines 摘要（openFile 待宿主口，已登记）。
- 2.4 write/edit/apply_patch：meta.diffs 增删行数胶囊 + 统一 diff 着色（computeHunkDiffs 口径）。
- 2.5-2.9 grep/glob/ls 分组命中、web 链接可点（LocalUriHandler）、todo 三态、question 答案（PROTOCOL 已核实结构）、details 键值表（覆盖约 40 名）。
- 质量：182 测试全绿（阶段 2 +34）；四门禁（test+assemble+lint+check）固化为验收标准。
- 教训：主控 git add -A 卷入子智能体中间态致 CI 红（9d34cdc）；此后精确路径 add + lintDebug 门禁。

## 2026-12-06（深夜）· 阶段 3「交互闭环」完成（6 提交）
- 3.6 审批：全屏 sheet + 详情键值 + 风险警告 + Enter/Esc；wire 实证仅 allowed-once/rejected（always-allow 无此 outcome，已登记 COVERAGE）。
- 3.1 真队列：session/updateQueue 可见/编辑/删除/插话，删本地假队列；ComposerStack 容器（Todo→Goal→Queue 栈序）。
- 3.2/3.3/3.5 TodoDock + GoalBar（goals 四端点 CAS ref）+ 栈序挂载。
- 3.8 消息动作栏：复制/messageFeedback 赞踩（put/delete/list）/session/fork 分支切换。
- 3.4/3.7 计划模式（/plan 通道 + PlanModeStore）+ QuestionComposer 接管（plan-review 三动词并入 questions 通道，草稿内存版登记）。
- 质量：236 测试全绿（阶段 3 +54）；AppViewModel 300 行整。

## 2026-12-07（凌晨）· 阶段 4「目录与外围」完成
- 4.1 会话列表实时化：api-session added/removed/status/activity 四事件（remote-events 白名单逐字对照），删"打开才 refresh"。
- 4.3 动态命令目录：commands/list+change 与 skills/list 进菜单，删 SlashCommand 硬编码 enum，同名先判命令、离线兜底内置六命令。
- 4.6 子智能体活视图：续聊 session/prompt、Stop 两次点击、轻量 follow 流（父流不动）、多级面包屑。
- 4.7 交付物：present 交付卡 + turn 尾变更文件卡（四行折叠，node key=turn-tail，golden 快照未变）。
- 4.4 jobs 底部抽屉：job/list|follow|kill（展开才拉流收起即断，kill 复用 StopConfirmGate）。
- 4.5 schedule 抽屉+四档简化编辑器（schedule/catalog|create|edit|run；高级 rrule 登记桌面端编辑）。
- 4.2 @ 引用：fileReferences/list + MentionsMenu（默认动词=进入目录，300ms 固定窗防抖）。
- 插曲：两智能体午夜中断留骨架，收尾卡修 11 失败（DTSTART 缺 T、信封加壳在 gateway、固定窗防抖等）；332 测试全绿。

## 2026-12-07 · 阶段 5「防回归」收尾
- 5.3 行数门禁进 check.sh [d] 段（600 行红线 + COVERAGE 白名单，负向验证可红）。
- 5.2 scripts/coverage.py 覆盖矩阵：原生端点 91=覆盖41+不做44+排期6；事件 63=覆盖52+不做6+排期5；未登记差集即红；CI 接入 check.sh+coverage.py(SKIP)。
- 5.5 README「明确不做」小节 + Roadmap 改指向 COVERAGE.md。
- 方案可本地执行项全部落地：测试 89→332（+243），阶段 0–5 共 30+ 提交。

## 2026-12-07 · 阶段 6 批 1（P0）完成
- A1 前台服务保活：dataSync 前台服务 + KeepAlivePolicy 六组合纯函数测试 + 通知停止/划掉降级 + 断线恢复提示；targetSdk35 的 6h 上限以 5h50m 提醒兜底。
- B1 覆盖门禁进 CI：native-contract.json 契约快照（91 端点/63 事件），coverage.py 两级来源、皆无即红。
- B2 消灭永久豁免：白名单「到期条件」列（日期或批1/2/3），阶段引用/过期/缺到期即 FAIL；排期 ≤6。
- B3 构建可复现：jvmToolchain(21) + wrapper 8.14.3 + daemon-jvm.properties；默认 JDK25 shell 实测 testDebugUnitTest 跑通（340 测试）。
- 340 测试全绿；真机项（锁屏不断流/通知停止/10s 消失）待用户实机核。

## 2026-12-07 · 阶段 6 批 2/批 3 完成（指导书 12 项全部落地）
- A2 四节点实卡化（重试聚合/job 停止+流/子智能体树/schedule 卡）+ A8 七节点降噪（甲删三/乙聚合二/丙迁移二），节点 21→17，emoji 渲染路径清零。
- A5 workspace/changes 权威变更卡（事件坐标 {turn} 实抓 + changes.summary 拉取，工具聚合降级兜底）。
- A3 @ 引用 chip（文法对齐原生 grammar.ts/uri.ts；session 点跳、file/folder 复制降级登记）。
- A4 密钥脱敏：30 条凭证格式移植（保留前 8 位口径），渲染层打码长按显原文，wire 不变。
- A6 计划正文卡（exit_plan_mode 的 tool/call args.plan 为持久正文源，与评审卡去重）。
- A7 反馈弹窗：双向+7 分类+8192B 上限+冲突刷新，撤回语义保持。
- B4 observeState 长流替代 15s 轮询（代际守卫+退避重连，grep delay(15_000) 零命中）。
- B5 提交纪律门禁 [f] + WORKLOG 纠错（e125db4 的 -199 为误写，实测 -81）。
- 过程修复：gradlew IPv6 注入限 WSL2（CI 下载不可达）、SecretMask 敏感检查误报两处。
- 390 测试全绿；SessionReducer 597 行回红线内；AppViewModel 300 行整。

## 2026-12-07 · 发布 v0.9.0
- versionCode 10 / versionName 0.9.0；CHANGELOG 0.9.0 段（阶段 0–6 全量）。

## 2026-12-07 · 发布 v0.9.1
- versionCode 11 / versionName 0.9.1；三项真机反馈修复（图标回退/抽屉误弹/胶囊裁字）+ 鲸尾动态图标与用时文案对齐。

## 2026-12-07 · 发布 v0.9.2
- 四项真机反馈：计划按钮迁移、统计胶囊缩放、侧边栏 85% 密度、工作步骤展示/收起/图标重对齐原生（含两设置接线）。
- 418+ 测试全绿；p92-steps 输出原生事实清单（ChatGroupSeat.tsx 全表对照）。
