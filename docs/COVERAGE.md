# COVERAGE — 行数门禁白名单 + 覆盖矩阵登记表（审计方案 §5 / 任务 1.5、5.2、5.3）

## 已知限制登记（UI原生度拉满方案 2026-12-11）

| 项 | 状态 | 说明 |
| --- | --- | --- |
| 回合计时壁钟兜底 | 已知限制 | turn/start 权威 `time` 已接线（E4 修掉，HostTurnClockTest 锁定）；仅 wire 事件完全缺 `time` 字段时回落本地壁钟（SessionReducer statTime 链路绝不壁钟伪造）。契约：DSH 0.2.2-rc.5 实测 turn/start 均带 time |
| 代码块分享 | 待接线 | 交付文件卡已接 ACTION_SHARE（NativeIntegrations.shareText）；Markdown 代码块分享待接线（U11 登记） |
| Widget（Glance） | 待定案 | 技术可行；运行状态可直读 session-cache.json，未读数未持久化；是否引入 glance-appwidget 依赖待作者定案 |
| U8 性能基线 | 待真机 | Macrobenchmark/Baseline Profile 需真机出数，本机无设备；重启条件见方案文档 §U8/附录 C.5 |
| 暗色实机校对 | 待真机 | U1 暗色 token 已按 design-platform.css 重抄；真机并排校对（U6）待办 |
| caption 对比度 | 待定案 | U1 后亮色 caption ≈2.6:1 / tertiary ≈3.3:1（对白底），小字不达 WCAG AA 4.5:1，需人工取舍（调档即违“以原生为唯一来源”） |

## 行数门禁白名单（人工维护）

单文件 ≤600 行红线由 `scripts/check.sh` 段 [d] 强制。以下超标文件已登记拆分排期，
未到排期阶段前豁免；**新增超标文件必须在此登记，否则 check.sh 失败**。
行数为登记时现值，check.sh 只按路径精确匹配豁免（行数列仅供参考）。
2026-12-11（U9 第 1 步）数字更新为基线实测值；数字更新 ≠ 拆分完成。Composer.kt 实测 589 行已回线，移出白名单。

| 文件 | 行数 | 拆分排期 | 到期条件 |
| --- | --- | --- | --- |
| `app/src/main/java/cloud/chii/dshmobile/ui/ChatScreen.kt` | 1485 | ChatNode 键控模型 + 渲染器注册表落地时拆分（渲染主干，批2 A2 会大改） | 批2 |
| `app/src/main/java/cloud/chii/dshmobile/store/ChatStore.kt` | 1010 | 真队列落地后拆分（状态主干，批2 A2/A5 会碰它） | 批2 |
| `app/src/main/java/cloud/chii/dshmobile/ui/SettingsScreen.kt` | 741 | 动态命令目录接入后拆分 | 2027-02-28 |
| `app/src/main/java/cloud/chii/dshmobile/ui/SessionDrawer.kt` | 724 | 会话列表实时化收尾后拆分 | 2027-02-28 |
| `app/src/main/java/cloud/chii/dshmobile/store/SessionListStore.kt` | 605 | 会话列表实时化收尾后拆分 | 2027-02-28 |
| `app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt` | 637 | 批2 A2/A6 reducer 分支收敛：SessionReducerTurn/Events/Stream 子文件已就位，主干 when 瘦身后回线（批2 最后两卡时发现的原有超标，非新增） | 批2 |

到期条件（check.sh 段 [d] 强制）只接受两种形式：日期 `YYYY-MM-DD`（已过即 FAIL，
需拆分或重新登记并给理由）或批次名 `批1`/`批2`/`批3`（对应指导书批次；
批次完成后该豁免即失效）。不接受"阶段 X 时"这类已完成阶段的引用。

## 自造节点决策（指导书 A8，2026-12-07 执行登记）

7 个原生不渲染的自造 transcript 节点逐个三选一（甲=删除 / 乙=降噪保留 / 丙=迁移）。
格式：节点 | 决策 | 依据。

| 节点 | 决策 | 依据 |
| --- | --- | --- |
| `MODEL_SELECTION` | 甲（删除） | 用户改模型是自主动作，不回显；reducer 仅同步 meta（selection/modelLabel），事件分支保留（防未知白名单误报），transcript 零产出。锚点：`SessionReducerEvents.onModelSelection` |
| `PERMISSION_PRESET` | 甲（删除） | 同上：权限预设切换为自主动作，静默消费。锚点：`SessionReducerEvents.onPermissionPreset` |
| `IMAGE_OFFLOAD` | 甲（删除 + 一次性提示） | 原生无任何 UI 消费者；知情权以一次性 snackbar 保留——reducer 发 `transientNotice`（domain 桥接流），`ChatStore` 收敛进 `chatNotice`（消费即清，快照重放不重复打扰），不再落 transcript 行。锚点：`SessionReducerEvents.onImageOffload` + `ChatStore.collect` |
| `APPROVAL` | 乙（降噪保留，连续聚合） | 事后需回看"谁批准了什么"；连续同类行在投影层折叠为一张 `ApprovalGroup`（默认折叠"审批记录 N 条"，单次不聚合）。锚点：`ChatNodeFolder.project` + `NodeCards.ApprovalRecordsView` |
| `GOAL` | 乙（降噪保留，连续聚合） | 目标变更历史需可回看；连续 `GoalRow` 折叠为 `GoalGroup`（"目标变更 N 次"）。锚点：同上 + `NodeCards.GoalHistoryView` |
| `TODO` | 丙（迁移，方案甲） | 原生 todo 只在 input.dock：删除 `TodoCardView` 与 reducer `todo/write` 分支，只留 `TodoDock`（`GoalTodoProjection` 独立解析）+ `todo_write` 工具行（`TodoToolView`），同一清单不再两处显示。`TodoEntry` 类型保留 |
| `PLAN_MODE` | 丙（迁移） | 原生是 composer 的 Plan chip：删除 transcript 行与 reducer `plan/mode` 分支，只留 `PlanModeStore` chip；计划正文归批 3 A6 计划卡 |

连带清理（不留死代码）：`NodeKeys` 删 5 个常量（MODEL_SELECTION / PERMISSION_PRESET /
IMAGE_OFFLOAD / TODO / PLAN_MODE）；`ChatNodeFolder.kindOf`、注册处、
`SessionReducerEvents` 分支同步删除；`MiniNoteRow` 与 `noteIcon`（emoji 映射）整体删除
（grep 只剩注释提及，0 定义）。注册节点数 21 → **17**（原生 15，指导书验收区间 15–18），
`NodeRenderersRegistryTest` 断言常量集恰为 17 并守护四张实卡 key 不走 emoji 小行。
批 3 A6 追记：原生同名词族 `plan` 以**计划正文卡**回归（`NodeKeys.PLAN` + `ChatItem.PlanCard`，
exit_plan_mode tool/call 落卡，与被删的 PLAN_MODE 自造行不同源），注册节点数 17 → **18**，
仍在 15–18 验收区间；`NodeCardsFoldTest` 常量集断言同步更新。

## A6 计划正文卡（指导书批 3，2026-12-07 执行登记）

| 项 | 结论 |
| --- | --- |
| 正文持久源 | **exit_plan_mode 的 tool/call 事件**：`data.arguments`（JSON 字符串）里的 `plan` 字段为全文，卡题取首个 `#` 行标题——与原生 `PKGS/dsh-client-ui-plan/src/client/plan.ts` 的 `submittedPlan` 同口径（`PKGS/dsh-plan-mode/src/types.ts` 只有 active/pending 投影，无正文）。评审通道 `question.detail` 只是临时文档的另一呈现，非持久源 |
| 卡形态 | 原生 turn-tail 挂载点 `PlanCards`（`dsh-client-ui-plan/PlanCard.tsx`）对应面：markdown 图标 + 计划标题 + 「查看计划」，点开全屏 bottom sheet 经 `MarkdownText` 渲染（可滚动，代码块可复制）。安卓由 reducer 在 tool/call 时落 `ChatItem.PlanCard`（同 `DeliverablesCard` 的"turn-tail 安卓落卡"先例），渲染在 `ui/components/PlanCardView.kt` |
| 与评审卡去重 | 评审请求在途（`user-questions/request` intent=plan-review 且 `intent.callId` 匹配）时计划卡隐藏、只显评审卡（评审卡已含全文）；评审结束（应答/取消）后计划卡回到 transcript 留档。宿主口 `ChatNodeHost.hasPendingPlanReview` |
| 无标题计划 | 原生 `submittedPlan` 无 `#` 标题即返回 undefined 不落卡；安卓放宽为正文可用即落卡、标题回退「执行计划」（无评审计划也应可回看），差异登记于此 |
| 已知缺口 | 子代理 PTC dispatch（`tool/ptc-dispatch[-start]`）帧本端不消费（登记为排期），该路径提交的计划无正文卡；无评审计划的直接 `/plan` 提交若走 PTC 亦无卡位——wire 对这些路径本就不经 `tool/call` 通道下发，原生安卓同源不可得 |

## A7 反馈弹窗对齐（指导书批 3，2026-12-07 执行登记）

- 👍/👎 均弹同一 `FeedbackDialog`（标题「提交反馈」= 原生 `dialog.title`）：分类 chip 组
  逐条对照 `dsh-client-ui-message-feedback/locales.ts` category.* zh 词典（7 类，含「其他」，
  wire 值 = `dsh-command-feedback` FEEDBACK_CATEGORIES）+ 详情输入（`dialog.hint` 同文案）；
  详情上限 8192 UTF-8 字节（宿主 `dsh-web-app/cordis.patch.yml` maxNoteBytes），超限显示
  原生 `error.noteTooLarge` 同款文案且提交闸关闭。
- 已评级再点同向 = 直接撤回不弹窗（原生 action.likeActive/dislikeActive，保持既有正确行为）。
- 冲突（`messageFeedback/put` 回 `version-conflict`）：提示原生 `error.conflict` 逐字文案
  「这条反馈已在别处改动，已显示最新状态」，并重拉 `messageFeedback/list` 刷新本地
  评级与 `feedbackVersions`（原生 controller.ts 用 error.current 原位对账；安卓 rpc 层
  把 error 抛成 `GatewayException` 不带 current，等价以 list 全量刷新，语义一致）。
- 提交失败必可见：无条目回值/传输失败均落 `chatNotice`「反馈保存失败」+ `chatError`，
  不静默。anchor：`ChatStore.submitFeedback` + `AssistantActionWire.FEEDBACK_*` +
  `ui/components/NodeRenderers.kt`（AssistantActionsBar/FeedbackDialog）。


## A3/A4 渲染层差异登记（指导书批 2，2026-12-07 执行登记）

| 条目 | 当前形态 | 升级条件 |
| --- | --- | --- |
| 用户消息 file/folder 引用 chip 点击 | `workspaceFiles/*` 维持「不做」，chip 点击降级为**复制路径**（经宿主口 copyMessageText）；无只读预览页 | `workspaceFiles/read` 接入后，file chip 改开只读预览页（folder 维持复制路径） |
| chip 图标 | chip 用底色 pill + accent 文案区分，未内嵌图标（Compose AnnotatedString 内联图标需 inlineContent 固定宽度占位，与换行/ellipsis 冲突） | 改 FlowRow 自绘 pill 后补图标 |
| chip 内省略号 | chip 文案超预算（token 长度下限 16）静态截断为 `…` 结尾；非排版级 maxLines=1 + ellipsis | 同上（FlowRow pill 可用 Text overflow） |
| 密钥打码显示原文 | 长按气泡临时显示原文，状态为组合内 remember（≈本会话有效），不持久化 | 如需会话级记忆，挂 UiPrefs 之外的内存 session 状态 |

## 登记表（人工维护，scripts/coverage.py 读取）

原生端点 / 会话事件中安卓未接入的条目，必须在此登记
（状态 = 不做 / 排期；「不做」须带理由，排期对齐方案 §5 阶段表）。
未登记且未覆盖 → coverage.py 退出非 0（CI 红）。下表的「覆盖矩阵」区间由脚本生成，勿手改。

| 条目 | 类型 | 状态 | 依据 |
| --- | --- | --- | --- |
| `credentials/describe` | endpoint | 不做 | 凭证管理属宿主 CLI/Web 安全面；手机端不接触宿主凭证 |
| `credentials/set` | endpoint | 不做 | 同上：手机端写入宿主凭证扩大泄露面，明确收窄 |
| `credentials/unset` | endpoint | 不做 | 同上 |
| `directoryPicker/createDirectory` | endpoint | 不做 | 判掉清单「原生目录选择器」：手机无桌面文件树交互形态 |
| `directoryPicker/list` | endpoint | 不做 | 同上 |
| `directoryPicker/pick` | endpoint | 不做 | 同上 |
| `goals/complete` | endpoint | 不做 | 手机端目标完结由会话内 /goal 与宿主生命周期驱动，不提供手动完结入口 |
| `goals/create` | endpoint | 不做 | 手机端不手动建目标（GoalBar 只管理当前目标，方案 3.3） |
| `goals/get` | endpoint | 排期 | GoalBar 主动拉取目标视图（复查项；RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `remoteAccess/follow` | endpoint | 不做 | 直连/网关形态下手机不消费宿主访问控制事件流 |
| `schedule/deleteInactive` | endpoint | 不做 | 危险的批量删除动作，手机端防误触原则下不提供 |
| `schedule/deliveryLimits` | endpoint | 排期 | 规则编辑器展示投递限制（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/history` | endpoint | 排期 | schedule 列表页附带执行历史（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/list` | endpoint | 排期 | schedule 列表页（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/view` | endpoint | 排期 | schedule 详情查看（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `session/canOpenWorkspacePath` | endpoint | 不做 | 判掉清单「open-in-app」：手机无宿主文件系统可打开 |
| `session/events` | endpoint | 不做 | 旧版事件读取通道；安卓统一走 `$events` 流 + `session/follow` |
| `session/initializeDefaultModel` | endpoint | 不做 | 模型默认值初始化属宿主首启流程，手机不代劳 |
| `session/observeEvent` | endpoint | 不做 | 会话打开统一走 `session/follow`（含快照+事件），不叠加第二订阅通道 |
| `session/observeProjections` | endpoint | 不做 | 投影变化经 `session/follow` 与 `session/projections` 覆盖 |
| `session/observeState` | endpoint | 已覆盖 | observeState 长流订阅（openStream + 代际守卫 + 退避重连，指导书 B4）；15s 轮询已删除 |
| `session/openWorkspacePath` | endpoint | 不做 | 同 `session/canOpenWorkspacePath`：宿主路径打开在手机无意义 |
| `session/wait` | endpoint | 不做 | 手机端以推送事件驱动 UI，不主动阻塞等待会话静止 |
| `session/workspacePathApplications` | endpoint | 不做 | 同 openWorkspacePath 家族：宿主桌面 open-in-app 专属 |
| `settings/describe` | endpoint | 不做 | 宿主设置项管理留在 Web/CLI；手机只保留本地实验开关 |
| `settings/mutate` | endpoint | 不做 | 同上 |
| `settings/openSettingsDocument` | endpoint | 不做 | 同上（打开宿主设置文档为桌面形态） |
| `settings/replace` | endpoint | 不做 | 同上 |
| `settings/update` | endpoint | 不做 | 同上 |
| `terminal/attach` | endpoint | 不做 | 判掉清单「右栏终端 / docking」：手机无终端交互形态 |
| `terminal/close` | endpoint | 不做 | 同上 |
| `terminal/create` | endpoint | 不做 | 同上 |
| `terminal/environment` | endpoint | 不做 | 同上 |
| `terminal/list` | endpoint | 不做 | 同上 |
| `terminal/rename` | endpoint | 不做 | 同上 |
| `terminal/retain` | endpoint | 不做 | 同上 |
| `terminal/shells` | endpoint | 不做 | 同上 |
| `terminal/watch` | endpoint | 不做 | 同上 |
| `workspace/create` | endpoint | 不做 | 手机端目录结构只读展示（置顶/归档走专用端点），不做结构性编辑 |
| `workspace/delete` | endpoint | 不做 | 同上 |
| `workspace/initializeDefault` | endpoint | 不做 | 宿主首启流程，手机不代劳 |
| `workspace/insertBefore` | endpoint | 不做 | 同 workspace/create：结构性编辑不做 |
| `workspace/insertSessionBefore` | endpoint | 不做 | 同上 |
| `workspace/rename` | endpoint | 不做 | 同上 |
| `workspaceFiles/changes` | endpoint | 不做 | 判掉清单「右栏文件树/文档预览」；变更追踪走 `workspace/changes` 事件评估 |
| `workspaceFiles/list` | endpoint | 不做 | 同上 |
| `workspaceFiles/read` | endpoint | 不做 | 同上 |
| `workspaceFiles/readBytes` | endpoint | 不做 | 同上 |
| `workspaceFiles/search` | endpoint | 不做 | 同上 |
| `workspaceFiles/stat` | endpoint | 不做 | 同上 |
| `feedback/message-delete` | event | 排期 | 消息删除回显（对应指导书 A7 反馈对齐）→ 到期 批3 |
| `feedback/message-put` | event | 排期 | 消息编辑回显（对应指导书 A7 反馈对齐）→ 到期 批3 |
| `plan/mode` | event | 不做 | A8 丙迁移：原生 transcript 无此节点（composer Plan chip 承载，PlanModeStore 独立解析），reducer 分支已删，节点决策表见上 |
| `todo/write` | event | 不做 | A8 丙迁移（方案甲）：原生 todo 只在 input.dock；TodoDock（GoalTodoProjection）+ todo_write 工具行承载，reducer 分支已删 |
| `session-log-deepseek/delivery-accepted` | event | 不做 | 宿主投递日志遥测，无用户可感知 UI 节点 |
| `session/end-seed` | event | 不做 | 种子事件，不产生 UI 节点（回放中落未知白名单即可） |
| `subagent/model-selection-policy` | event | 不做 | 模型选择策略元数据，无 UI 呈现 |
| `team/message/delivered` | event | 不做 | 判掉清单「团队任务板只读留展示」：投递队列不渲染 |
| `team/message/queued` | event | 不做 | 同上 |
| `tool/ptc-dispatch` | event | 排期 | PTC 调度工具卡进度（待评估）→ 到期 2027-02-28 |
| `tool/ptc-dispatch-start` | event | 排期 | PTC 调度工具卡进度（待评估，同上）→ 到期 2027-02-28 |
| `web/deepseek-search-llm-request` | event | 不做 | 内部搜索 LLM 请求日志，无 UI 节点 |
| `workspace/changes` | event | 已覆盖 | turn 尾变更文件卡权威源（指导书 A5）。事件 data 实抓仅 `{turn}`（spike/golden/workspace-changes-native-sample.jsonl）；文件清单经 GET api/changes.summary?sessionId&seq 读回（原生 src/changes.ts，summary 形状按源码实现，待实抓样本复核）→ SessionReducerChanges.kt 权威卡 + 工具聚合兜底角标 |
| 审批「始终允许」（always allow） | event | 不做 | 原生交互通道无此 outcome（dsh-user-approval/src/types.ts:34 联合类型；ApprovalPanel.tsx:16-17 只接 allowed-once/rejected；未知值被服务端 fail-closed 成 unavailable）；待原生暴露真实 policy 通道后补（阶段 3.6 复查项） |

<!-- coverage-matrix:start（本区间由 scripts/coverage.py 生成，勿手改） -->

## 覆盖矩阵

原生基路径：`/home/hachiware/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai`  
端点：原生 91 / 安卓已覆盖 42 / 登记「不做」44 / 排期 5 / 解析失败包 无  
事件：原生 63 / 安卓已覆盖 51 / 登记「不做」8 / 排期 4  

### 端点矩阵

| 端点 | 状态 | 依据 |
| --- | --- | --- |
| `$events` | 已覆盖 | data/RemoteSpec.kt:263 |
| `commands/execute` | 已覆盖 | data/RemoteSpec.kt:150 |
| `commands/list` | 已覆盖 | data/RemoteSpec.kt:144 |
| `credentials/describe` | 不做 | 凭证管理属宿主 CLI/Web 安全面；手机端不接触宿主凭证 |
| `credentials/set` | 不做 | 同上：手机端写入宿主凭证扩大泄露面，明确收窄 |
| `credentials/unset` | 不做 | 同上 |
| `directoryPicker/createDirectory` | 不做 | 判掉清单「原生目录选择器」：手机无桌面文件树交互形态 |
| `directoryPicker/list` | 不做 | 同上 |
| `directoryPicker/pick` | 不做 | 同上 |
| `fileReferences/list` | 已覆盖 | data/RemoteSpec.kt:192 |
| `goals/clear` | 已覆盖 | data/RemoteSpec.kt:234 |
| `goals/complete` | 不做 | 手机端目标完结由会话内 /goal 与宿主生命周期驱动，不提供手动完结入口 |
| `goals/create` | 不做 | 手机端不手动建目标（GoalBar 只管理当前目标，方案 3.3） |
| `goals/edit` | 已覆盖 | data/RemoteSpec.kt:225 |
| `goals/get` | 排期 | GoalBar 主动拉取目标视图（复查项；RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `goals/pause` | 已覆盖 | data/RemoteSpec.kt:228 |
| `goals/resume` | 已覆盖 | data/RemoteSpec.kt:231 |
| `job/follow` | 已覆盖 | data/RemoteSpec.kt:176 |
| `job/kill` | 已覆盖 | data/RemoteSpec.kt:179 |
| `job/list` | 已覆盖 | data/RemoteSpec.kt:173 |
| `messageFeedback/delete` | 已覆盖 | data/RemoteSpec.kt:109 |
| `messageFeedback/list` | 已覆盖 | data/RemoteSpec.kt:103 |
| `messageFeedback/put` | 已覆盖 | data/RemoteSpec.kt:106 |
| `permissionPresets/catalog` | 已覆盖 | data/RemoteSpec.kt:156 |
| `remoteAccess/follow` | 不做 | 直连/网关形态下手机不消费宿主访问控制事件流 |
| `schedule/catalog` | 已覆盖 | data/RemoteSpec.kt:210 |
| `schedule/create` | 已覆盖 | data/RemoteSpec.kt:213 |
| `schedule/deleteInactive` | 不做 | 危险的批量删除动作，手机端防误触原则下不提供 |
| `schedule/deliveryLimits` | 排期 | 规则编辑器展示投递限制（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/edit` | 已覆盖 | data/RemoteSpec.kt:216 |
| `schedule/history` | 排期 | schedule 列表页附带执行历史（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/list` | 排期 | schedule 列表页（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `schedule/run` | 已覆盖 | data/RemoteSpec.kt:219 |
| `schedule/view` | 排期 | schedule 详情查看（RemoteSpec.kt 未声明，仍未接入）→ 到期 2027-02-28 |
| `session/attachment` | 已覆盖 | data/RemoteSpec.kt:71 |
| `session/canOpenWorkspacePath` | 不做 | 判掉清单「open-in-app」：手机无宿主文件系统可打开 |
| `session/cancel` | 已覆盖 | data/RemoteSpec.kt:59 |
| `session/control` | 已覆盖 | data/RemoteSpec.kt:250 |
| `session/create` | 已覆盖 | data/RemoteSpec.kt:54 |
| `session/events` | 不做 | 旧版事件读取通道；安卓统一走 `$events` 流 + `session/follow` |
| `session/follow` | 已覆盖 | data/RemoteSpec.kt:239 |
| `session/fork` | 已覆盖 | data/RemoteSpec.kt:95 |
| `session/initializeDefaultModel` | 不做 | 模型默认值初始化属宿主首启流程，手机不代劳 |
| `session/list` | 已覆盖 | data/RemoteSpec.kt:45 |
| `session/modelCatalog` | 已覆盖 | data/RemoteSpec.kt:88 |
| `session/observeEvent` | 不做 | 会话打开统一走 `session/follow`（含快照+事件），不叠加第二订阅通道 |
| `session/observeProjections` | 不做 | 投影变化经 `session/follow` 与 `session/projections` 覆盖 |
| `session/observeState` | 已覆盖 | data/RemoteSpec.kt:260 |
| `session/openWorkspacePath` | 不做 | 同 `session/canOpenWorkspacePath`：宿主路径打开在手机无意义 |
| `session/page` | 已覆盖 | data/RemoteSpec.kt:68 |
| `session/projections` | 已覆盖 | data/RemoteSpec.kt:65 |
| `session/prompt` | 已覆盖 | data/RemoteSpec.kt:74 |
| `session/rename` | 已覆盖 | data/RemoteSpec.kt:51 |
| `session/search` | 已覆盖 | data/RemoteSpec.kt:48 |
| `session/selectModel` | 已覆盖 | data/RemoteSpec.kt:77 |
| `session/state` | 已覆盖 | data/RemoteSpec.kt:62 |
| `session/updateQueue` | 已覆盖 | data/RemoteSpec.kt:85 |
| `session/wait` | 不做 | 手机端以推送事件驱动 UI，不主动阻塞等待会话静止 |
| `session/workspacePathApplications` | 不做 | 同 openWorkspacePath 家族：宿主桌面 open-in-app 专属 |
| `settings/describe` | 不做 | 宿主设置项管理留在 Web/CLI；手机只保留本地实验开关 |
| `settings/mutate` | 不做 | 同上 |
| `settings/openSettingsDocument` | 不做 | 同上（打开宿主设置文档为桌面形态） |
| `settings/replace` | 不做 | 同上 |
| `settings/update` | 不做 | 同上 |
| `skills/list` | 已覆盖 | data/RemoteSpec.kt:147 |
| `terminal/attach` | 不做 | 判掉清单「右栏终端 / docking」：手机无终端交互形态 |
| `terminal/close` | 不做 | 同上 |
| `terminal/create` | 不做 | 同上 |
| `terminal/environment` | 不做 | 同上 |
| `terminal/list` | 不做 | 同上 |
| `terminal/rename` | 不做 | 同上 |
| `terminal/retain` | 不做 | 同上 |
| `terminal/shells` | 不做 | 同上 |
| `terminal/watch` | 不做 | 同上 |
| `workspace/archiveSession` | 已覆盖 | data/RemoteSpec.kt:120 |
| `workspace/create` | 不做 | 手机端目录结构只读展示（置顶/归档走专用端点），不做结构性编辑 |
| `workspace/delete` | 不做 | 同上 |
| `workspace/follow` | 已覆盖 | data/RemoteSpec.kt:242 |
| `workspace/initializeDefault` | 不做 | 宿主首启流程，手机不代劳 |
| `workspace/insertBefore` | 不做 | 同 workspace/create：结构性编辑不做 |
| `workspace/insertSessionBefore` | 不做 | 同上 |
| `workspace/pinSession` | 已覆盖 | data/RemoteSpec.kt:114 |
| `workspace/rename` | 不做 | 同上 |
| `workspace/unarchiveSession` | 已覆盖 | data/RemoteSpec.kt:123 |
| `workspace/unpinSession` | 已覆盖 | data/RemoteSpec.kt:117 |
| `workspaceFiles/changes` | 不做 | 判掉清单「右栏文件树/文档预览」；变更追踪走 `workspace/changes` 事件评估 |
| `workspaceFiles/list` | 不做 | 同上 |
| `workspaceFiles/read` | 不做 | 同上 |
| `workspaceFiles/readBytes` | 不做 | 同上 |
| `workspaceFiles/search` | 不做 | 同上 |
| `workspaceFiles/stat` | 不做 | 同上 |

### 事件矩阵

| 事件 | 状态 | 依据 |
| --- | --- | --- |
| `agent-preset/selected` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:81 |
| `agent/inbox/spliced` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:58 |
| `approval/asked` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:620 |
| `approval/decided` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:621 |
| `approval/policy` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:71 |
| `assistant/attempt` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:622 |
| `assistant/message` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducerHistory.kt:93 |
| `command/done` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:582 |
| `command/run` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:570 |
| `compaction/end` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:75 |
| `compaction/prune` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:75 |
| `compaction/start` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:75 |
| `compaction/summary` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducerHistory.kt:75 |
| `deliverables/presented` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:85 |
| `developer/message` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:617 |
| `feedback/message-delete` | 排期 | 消息删除回显（对应指导书 A7 反馈对齐）→ 到期 批3 |
| `feedback/message-put` | 排期 | 消息编辑回显（对应指导书 A7 反馈对齐）→ 到期 批3 |
| `feedback/record` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:79 |
| `goal/change` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:615 |
| `hook/invoked` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:87 |
| `hook/result` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:87 |
| `image/offload` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:624 |
| `job/registered` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:625 |
| `job/settled` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:626 |
| `llm/retry` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:623 |
| `llm/retry-started` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:73 |
| `model/selection` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:618 |
| `permission/preset` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:619 |
| `plan/mode` | 不做 | A8 丙迁移：原生 transcript 无此节点（composer Plan chip 承载，PlanModeStore 独立解析），reducer 分支已删，节点决策表见上 |
| `request/context` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:62 |
| `request/header` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:60 |
| `sandbox/mode` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:77 |
| `schedule/change` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:627 |
| `session-log-deepseek/delivery-accepted` | 不做 | 宿主投递日志遥测，无用户可感知 UI 节点 |
| `session/end-seed` | 不做 | 种子事件，不产生 UI 节点（回放中落未知白名单即可） |
| `session/title` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:607 |
| `session/title-llm-request` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:64 |
| `step/end` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:511 |
| `step/start` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:505 |
| `subagent/catalog` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:628 |
| `subagent/descriptor` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:69 |
| `subagent/model-selection-policy` | 不做 | 模型选择策略元数据，无 UI 呈现 |
| `system/message` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:616 |
| `team/member` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:67 |
| `team/message/delivered` | 不做 | 判掉清单「团队任务板只读留展示」：投递队列不渲染 |
| `team/message/queued` | 不做 | 同上 |
| `team/mode` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:67 |
| `team/task` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:67 |
| `todo/write` | 不做 | A8 丙迁移（方案甲）：原生 todo 只在 input.dock；TodoDock（GoalTodoProjection）+ todo_write 工具行承载，reducer 分支已删 |
| `tool-workflow/agent-end` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:89 |
| `tool-workflow/agent-start` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:89 |
| `tool-workflow/run-end` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:89 |
| `tool-workflow/run-start` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:89 |
| `tool/call` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducerHistory.kt:104 |
| `tool/ptc-dispatch` | 排期 | PTC 调度工具卡进度（待评估）→ 到期 2027-02-28 |
| `tool/ptc-dispatch-start` | 排期 | PTC 调度工具卡进度（待评估，同上）→ 到期 2027-02-28 |
| `tool/result` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducerHistory.kt:122 |
| `turn/end` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:536 |
| `turn/start` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:521 |
| `user/message` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducerHistory.kt:35 |
| `web/deepseek-search-llm-request` | 不做 | 内部搜索 LLM 请求日志，无 UI 节点 |
| `working-directory/change` | 已覆盖 | app/src/test/java/cloud/chii/dshmobile/GoldenReplayTest.kt:83 |
| `workspace/changes` | 已覆盖 | app/src/main/java/cloud/chii/dshmobile/domain/SessionReducer.kt:630 |

<!-- coverage-matrix:end -->
