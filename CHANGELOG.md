# Changelog

## 0.10.0（2026-12-11）

- **U1 配色全量重抄**（`docs/plans/UI原生度拉满方案-20261211.md`）：以原生
  `design-platform.css` alias 块为唯一来源重抄 `DshColors` 亮/暗两套。主操作色从
  Brandfetch 蓝 `#4D6BFE` 改为原生近黑/近白（bluish-1000/50），蓝色降级为 accent/link/info
  （deepseek-500 `#4176E6` / 400 `#7AAAFF`）；亮色 bg-layer 全白、层次靠描边四档
  （黑 4%/10%/12%/16%，暗色白 6%/12%/16%/20%）；灰阶恢复四档不再塌档；
  用户气泡/代码块/行内代码/菜单浮层/错误/成功等一并对齐原生 token。
  发送四态按钮 `Color.White` 硬编码改 `onBrandPrimary`（暗色主操作色近白时图标改深色）。
- **U2 图标全量原生化**：从 dsh-web-frontend dist 的 `Vw` 图标注册表转制 31 个新
  `ic_dsh_*.xml`（check/warning-triangle/eye/like/dislike/pin/trash/copy/checklist/
  branch/chevron/folder/stop-fill 等）；`DshIcons` 全量改指原生 drawable，
  `app/src/main/java` 下 Material icons 引用清零，`check.sh` 新增段 [g] 门禁防回流。
- **U9 第 1 步**：`docs/COVERAGE.md` 行数白名单更新为基线实测值（数字更新 ≠ 拆分完成）；
  Composer.kt 实测 589 行已回线，移出白名单。
- U3 截图门禁：本批跳过（理由与重启条件见方案文档附录 C）。

- **U4 平台行为（代码侧）**：动效例外 token 化（shimmer/planSpin/breath 进 Motion.kt，裸 tween 清零）；
  触感分级表落地审批/权限切换/置顶归档（发送成功不震保留）；composer insets 叠加注释改确定性定案；
  预测返回核实 11 个 sheet 均走默认处理。
- **U6 字号 delta + 无障碍（代码侧）**：`DshFontDelta`（设置值−14）驱动过程行/composer/dock 胶囊/
  抽屉行字号+行高(1.714)+控件高联动；消息动作栏/发送键/权限 pill 触区补 48dp。
- **U7 统计可信度**：`StatsSource`（host/local-fallback）显式化，详情面板兜底弱提示「宿主统计未接通，
  本地估算」，breakdown 未接通不渲染假三段；**E4 修掉**（turn/start 权威 time 接线 + HostTurnClockTest
  锁定）；HostMetricsProjection seq 去重/来源切换测试补全。
- **U11 系统集成**：App Shortcuts（静态新会话 + 动态最近 2 会话）；交付文件卡分享（ACTION_SEND）；
  `dsh://pair?t=…` 深链配对（手动粘贴保留兜底）。Widget 待依赖定案（Glance 可行性已评）。
- **U10 两栏布局（定案 B）**：WindowSizeClass 唯一分界，Expanded(≥840dp) 双栏：360dp 常驻抽屉栏 +
  右区 720dp 上限；手机单栏行为不变；折叠/展开切换草稿与滚动位置保留。
- U8 性能基线：跳过（Macrobenchmark/Baseline Profile 需真机出数，已登记 COVERAGE/方案附录 C.5）。
- 真机待办清单（无法代码化项）：预测返回逐 sheet、键盘升降、触感强度、TalkBack 走查、字号 12/20 两档
  折叠屏实测、暗色并排校对、caption 对比度取舍，均登记方案附录 C.5 / COVERAGE 已知限制表。

## 0.9.16（2026-12-08）

- 任务卡支持就地展开，目标卡支持就地编辑，两张卡可从宿主快照恢复。
- 会话顶栏显示宿主模式和子智能体数量。
- 可发送状态使用蓝色圆底和白色上箭头。

## 0.9.15（2026-12-08）

- 输入区和侧栏接入 DSH 原版图标。权限和模型选择可在设置中独立控制显示。
- 输入栏按实际文字宽度缩放，模型与推理档位使用目录文案。
- 聊天跟随区分用户滚动和程序滚动，并追踪流式末条高度。

## 0.9.14（2026-12-08）

- 历史列表监听滚动到顶，按宿主分页窗口自动加载，头插时保存阅读位置。
- 上下文圆环和完整百分比共同参与宽度测量，缩小触发器并增加独立显示开关。
- 统计面板使用宿主投影，展示上下文构成、首字延迟和解码速度。

## 0.9.13（2026-12-08）

- **翻页翻不出（第二页起永久卡死）**：`ChatStore` 加载完一页置 `olderState = Done`（不是 `Idle`），
  而自动加载的门禁只放行 `Idle`，于是第二页起每次都 return。改为放行 `Idle | Done`。
- **圆环看不见**：dock 的等比缩放只按两个胶囊算需求宽，没给行尾槽留位；窄屏下胶囊吃满宽度，
  圆环被挤到裁切区外。新增 `TRAILING_SLOT_DP = 52` 参与需求宽计算。
- **「新消息」胶囊太靠下**：bottom 104 → 132dp。

## 0.9.12（2026-12-08）

### 修

- **上下文圆环消失**：`ComposerDock` 根节点是 `fillMaxWidth` 的 `BoxWithConstraints`，把 `ContextMeter`
  放在同一个 `Row` 里会被挤成 0 宽。改为 Dock 自己的 `trailing` 槽（在行内、最右）。
- **翻页只出一页**：`snapshotFlow { canScrollBackward }` 只在值变化时发射；加载完仍停在顶部时真假没变，
  第二页永远不触发（真机：某些会话翻到顶只出来一页）。改为 keyed 在 `items.size` / `olderState` 上判定 + 去重。
- **「新消息」胶囊**：贴到输入卡外侧右上角，不再是卡片内部。

### 明确未做（需要从 dsh 包里抽真实素材，不再用 Material 近似）

- 四个权限图标（read-only / workspace-write / full-access / auto-review）
- 发送键图标
- 侧栏「新会话」图标
- 「会话统计」面板数据改为向宿主机取数（当前是本端本地累加，与桌面端不一致）

上一版用 Material 图标顶替是错的：原生这几枚是自绘 SVG（`PermissionIconFullAccessRegular` 等，
在 `@deepseek-ai/dsh-client-ui-primitives` 里），形状与 Material 任何一枚都对不上。下一轮从
`dsh-web-frontend/dist` 的图标注册表里取 path 转制 VectorDrawable，并在文档里附 path 出处。

## 0.9.11（2026-12-08）

真机十条反馈里的 1/2(部分)/3(部分)/5(部分)/7/8/10。

### 1. 「加载更早」不再需要点按钮

判据从 `firstVisibleItemIndex <= 2 && offset == 0` 换成 `!canScrollBackward`。前者的 `offset == 0`
要求像素级完全对齐，实际滚动停不到这个值，所以 0.9.9 的自动加载从未触发过——真机上仍要按按钮。
按钮已删除，顶部只保留加载中转圈与「没有更早了」。

### 2. 取消一切操作提示弹窗

改完权限后弹 snackbar 之类全部取消（原生没有）。`notice` 通道保留但不再自动弹出。

### 3. 重连后滚动不稳

重连会重建 items；锚定标记未复位，新内容到齐后不再定位。现在 items 被清空时复位锚定。

### 4. 「新消息」胶囊归位

从屏幕底部居中移到输入框右上方（`BottomEnd`）。

### 5. composer 控制行对齐原生

- 权限图标按原生 `permissionGlyphs`：full-access 是**圆圈斜杠**，原来用锁形完全不对
- 模型 chip 两级着色：模型名正文色、effort（Max 等）次要色
- 发送键：品牌蓝实心圆 + 向上箭头，30→32dp

### 6. dock 上下文圆环归位

移到最右、直径 12dp，与另两个胶囊同尺（原来排最左且 14dp 偏大）。

### 7. 侧栏新会话改按钮

原生侧栏是整宽「＋ 新会话」按钮，不是一个孤立小图标钮。

### 未完成（下一轮）

- **侧栏 tree 视觉**（工作区行图标/路径、会话缩进引导线、置顶区、密度）与「更多 → 设置」的排布
- **composer 控制行「缩放至完全显示」**：本轮只改了图标/着色/尺寸，还没接入和 dock 同款的实测等比缩放
- **三个统计面板内容对齐**（Token 用量 / 会话统计 / 上下文三段条）
- **设置页里控制这些显示项**的开关
- **「深度求索中」用时向宿主校准**：需要宿主提供回合起点的权威时间戳

## 0.9.10（2026-12-08）

真机反馈三项，都是「组怎么展开」的细节。

### 1. 推理与工具必须按时序交错

原生 `GroupSnapshot.members` 就是**步骤串本身**，推理行与工具行按发生顺序排列。本端把组成员拆成 `items`（工具）+ `reasoning`（推理）两个列表，渲染时先渲染推理再渲染工具——真机上就是一屏「思考」堆在工具行上面。

改成单一有序成员表 `ProcessGroup.members: List<ProcessMember>`（`Tool` / `Reasoning` 两种）。构建侧三处都改：

- `foldTurn`：把工具行下标与助手行下标并起来排序，按原始行序产出成员；步进折叠后的重折沿用既有成员（否则重折一次清空成员）
- 投影层合成组：遇到什么就按序追加
- 渲染层：按 `members` 顺序遍历，不再按类型分桶

### 2. 展开体字号过大

原生理性展开体走 secondary tier（`--dsh-content-font-size-secondary`：正文 −1~2px，13px / 20px 行高），本端按正文 `bodyLarge` 渲染。
`MarkdownText` 增 `dense` 参数（内部把字号缩放因子 ×0.86），过程组成员展开体用它。

### 3. 前导位只应有一个字形

原生 `ChatGroupSeat.module.css:52-94`：活动图标与 chevron 叠在同一个位置上，默认只显示图标，
`hover` / `focus-visible` / `aria-expanded=true` 时图标透明度 0、chevron 透明度 1——**两个箭头永不并存**。

本端此前是「图标 + 另加一个 chevron」并排显示。现在组头与成员行都改成单字形：

- 收起 → 该行自己的图标（活动图标 / think 图标 / 工具图标）
- 展开 → 向上箭头顶替图标（`icon` 让位）

触屏没有 hover，所以实际规则退化为「收起看图标、展开看箭头」。

## 0.9.9（2026-12-08）

真机反馈四项（菜单里的第 5 项「侧边栏 tree」见下方说明）。

### 1. 消息之间的大片空白

三个来源叠在一起：

- **组外的非运行工具行什么都不渲染**（`NodeRenderers` 的 `TOOL_CALL` 只在 `Running` 时出行）。这些行仍占 `LazyColumn` 的 12dp 间距，一屏几十条 → 一片空白
- **job 行同样不渲染**（0.9.6 起 `JOB` 置空）却仍留在节点流里，同样只贡献间距
- **无回合归属的工具行不并组**（投影层见 `turn == null` 就原样放出）——历史分页行全落在这条路上

改法：非运行工具行渲染成实体工具行；job 记录在投影层直接跳过；无回合归属的行照样入组。三条合起来，消息流里不再出现"只占间距的空行"。

### 2. 组内逐层展开

原生是三层：组头（小结：活动摘要）→ 成员行 → 成员展开（推理正文 / 工具入参与输出）。
本端只有两层（组头 + 静态成员行），推理内容根本看不到。

- 组成员行换成可展开披露：推理成员 = think 图标 +「思考」+ 首行摘要（`settledReasoningPreview` 关时不显示摘要），点开是**完整推理正文**
- 工具成员 = `tool.title.<name>` + 参数摘要，点开是完整入参/输出
- 首行摘要按原生 `ReasoningRow.tsx:63-66` 取首行并去掉 `**`（新增 `reasoningFirstLine`）

### 3. 向上翻自动加载更早

原来必须在顶部点「加载更早」按钮。改成滚到历史边缘自动触发（原生 `useChatNavigation` 没有按钮这一步）：`firstVisibleItemIndex <= 2 && offset == 0 && Idle` 即加载。
头部插入会改变索引，所以加载前记下首个可见项（key + 偏移），落地后按 key 还原阅读位置。

### 4. 选中权限后发送键被压扁

控制行左组没有宽度约束，权限文案变长时 `Row` 只能压缩右组 → 发送键变扁。
改成左组吃剩余宽度、权限 pill 按权重省略（`weight(1f, fill=false)` + `Ellipsis`），右组（模型 + 发送）尺寸固定不被压。

### 第 5 项「侧边栏复刻 tree」未做

抽屉现在已经是「工作区分组 + 组内会话 + 置顶/归档 + 设置行」的两层结构（`SessionDrawer.kt` 的 `DrawerGroupedList`），
原生 `tree.ts` 也是两层（`GroupNode` → `SessionNode`），不是任意深度嵌套。
差的应该是**视觉**：原生工作区行的文件夹图标/路径呈现、会话行的缩进引导线、置顶区的分隔方式。
这一项需要对着原生侧栏逐个元素核，单独一轮做，不与本轮混在一起。

## 0.9.8（2026-12-07）

真机反馈：简洁档仍能看见推理、自动滚动仍然不跟。两项都回到原生源码逐行对齐。

### 简洁档：推理段进组（此前一直漏的根因）

原生 `conversation-nodes/process-groups.ts:156-163` 是「One Node, two rows」——**同一条 assistant 消息拆两行**：推理段 `pending.push(...)` 进步骤串，回复段 `emit(...)` 站组外。本端 `ChatItem.Assistant` 把两者装在一个节点里整块渲染，所以推理永远在折叠组外。

改成在**投影层**切分（原生也把分组放在投影层，reducer 从不折叠）：

- `ChatNodeFolder.project(items, groupProcess)` 按原生 `rebuild()` 走一遍：推理块摘出作组成员、回复段（去掉推理与 tool-call 块）独立成行、连续成员合成 `pg<turn>`、遇组外行 flush、同回合多段用 `pg<turn>#n`
- `foldTurn` 收集本回合推理块进组；**纯推理回合也落过程行**（原生 `hasContent` 含 `inlineReasoning`），插入位在本回合第一条助手行之前（`turn-process.ts:337` 的 `controlAnchorSeq - 0.1`）
- 流式期间 `stepGrouping=collapsed` 不再逐字外露推理段

### 折叠行文案：两层分开

原生折叠行（`TurnProcessNodeView`）只有「已完成 / 已完成，用时 X秒 / 已停止 / 处理失败」；活动摘要是**展开后的组头**（`processTitle`，「已读取文件并执行了命令」）。本端此前把两者拼成一句「已读取文件并执行了命令，用时 4秒」。

### 运行中：一个组、一行实时活动语

运行中的工具行由投影层合成运行组（`closed=false`），组头一行实时活动语 + 扫光；`StreamingTail` 的 `LiveProcessRail` 与它互斥（此前会各出一行）。

### 自动滚动：改成原生的「跟随意图」模型

两处根因：
1. `following` 由布局派生的 `nearBottom` **无条件覆盖**——内容一长高就判 false，程序化滚动动画进行中也被判 false 并把自身动画取消（`LaunchedEffect` 键变 → 重启），表现为「不跟」；
2. 跟随触发键只有「节点数 / 末条 key / 流式块长度」，**同一节点内文本变长**（最常见）不改变这些键，根本不触发。

原生口径（`use-scroll-follow.ts:90-95`、`use-chat-reading.ts:159-190`）：只有**读者移动**才重算 `following = nearBottom`，内容增长由 viewport 的 ResizeObserver 触发 `followTail()`。现在：

- 跟随意图只在**滚动停止时按落地位置结算**（≤24dp 视为在底 → 继续跟随；停在中途 → 交出跟随权）
- 内容增长由布局观察器驱动：仍在跟随且不在底 → 立即贴底（instant，同原生 `followTail` 默认）
- 翻回底部自动恢复跟随（落地判定覆盖），贴底不会被自身动画取消

### 其它

- `ChatStore` 的 `foldCompletedTurns` 不再硬编码 `true`，按档位取值——「冗长」档真的不折叠
- 组内成员行：推理成员 detail 跟 `settledReasoningPreview`、工具成员跟 `liveProcessDetail`，两开关不混用

防回退：`ChatNodeFolderComposeTest` 锁住四条规则（推理进组/回复独立成行、纯推理步并组、回复切断组、已折叠回合不重复渲染推理、冗长档不分）。

## 0.9.7（2026-12-07）

真机截图反馈四项。其中 dock 一条**推翻 0.9.6 的决定**——0.9.6 把等比缩放换成省略号，真机证明是错的。

- **dock 恢复缩放，但改成实测宽度**：0.9.6 判断「原生只靠 `text-overflow: ellipsis`、没有缩放机制」这一半对——原生确实不缩放，但它有 CSS 省略号，本端 `Text` 的省略号在窄屏上观感更糟（切掉半个统计项）且会把两段信息压成「to…」。改回缩放，同时修掉 0.9.5 那版缩放失效的根因：旧版用手写字符宽度系数（CJK 1.0em / ASCII 0.62em）估算，且设 10sp / 12dp 下限，估算偏低又缩不下去。新版用 `TextMeasurer` 按当前字号**实测**每段文字宽度，`scale = min(1, 可用宽 / 实测宽)`，上限 1、**无下限**；字号、图标边长、图标-文字间距、段间距、胶囊内边距、胶囊高度全部按 scale 等比派生（`DockMetrics.of(scale)`），缩完必然放得下。省略号只作兜底
- **dock 胶囊宽度不再均分半屏**：上一版给两胶囊各加 `weight(1f)` 等于各限 50% 宽，明明有空间也提前出省略号；改为自然宽 + 单一缩放系数
- **会话列表组内按时间倒序**：原生 `tree.ts` 的 `orderByRecency` 为 `updatedAt` 降序、同值按 `sessionId` 升序；`sectionMembers` 只是把置顶行提到本组前面，**置顶区内部仍保持时间序**（原生注释 "pinned rows lead the section in the local order"）。本端此前沿用手动顺位再做一次稳定分割，服务端手动序与时间序不一致时抽屉就不像按时间排。改为组内时间倒序 → 置顶优先（两区各自仍按时间）
- **滚动跟随改像素判定**：原生 `use-scroll-follow.ts` 用像素距离——`nearBottom = |floor - top| <= FOLLOW_THRESHOLD(24px)`，且读者每次移动都重算 `following = nearBottom(...)`，所以翻回底部会自动重新跟随。本端原用「最后可见项 index >= total-2」：末条消息很高时停在它**顶部**也判为 nearBottom，会自动把用户往下拽。改为「末项可见且其底边距视口底 <= 24dp」
- **简洁档去噪两项**：job 卡移出消息流（全仓 `dsh-client-*/src` 无任何包消费 `job/registered` / `job/settled`，后台任务只在顶栏 job 控件与 jobs 面板出现；数据仍由 reducer 收进 JobsPanel，入口沿用 JobsSheet）；动作栏按原生 `hasAssistantReplyContent` 门控——至少一个非空 Text 块才渲染，只有推理/工具调用的步骤不再各挂一排「复制 赞 踩 分支」

## 0.9.6（2026-12-07）

原生视觉四项修复（全部回到原生源码取值，不再转抄规格文档）：

- **输入框下方 dock 不再缩放**：原生 `StatsPills.module.css` 没有等比缩小机制——字号 12px、图标 14×14 恒定，溢出交给 `text-overflow: ellipsis`。删掉本端自制的一套缩放（12→10sp / 16→12dp）与手写字符宽度估算表；常量改回原生值（图标 14、图标-文字 6、胶囊间距 12、段间距 6），胶囊补 22dp 固定高与 8dp 圆角。解决高度不齐、窄屏裁字、缩放观感不对三个同源问题
- **token 用量图标改用原生素材**：`IconDatabaseOutlineRegular` 是数据库圆柱，Material 的 `Storage` 是硬盘方块，形状不同。从原生图标注册表取 `database-outline` / `gauge-outline` 的 path 转制 `ic_dsh_database.xml` / `ic_dsh_gauge.xml`，并删除 `IconMap` 里两条错误映射、留注释禁止回加。同步更正 `native-ui-spec` 里那行错误映射
- **简洁档不再泄漏过程内容**：新增 `PresentationPolicy`，逐字段照抄原生 `presentation-policy.ts` 的四个开关（foldCompletedTurns / stepGrouping / liveProcessDetail / settledReasoningPreview），补上原本缺失的第四档「冗长」。堵住两处泄漏——分组标题的 detail 此前无条件拼接、推理行首行预览此前无门控。成员行 detail 可见性改由调用方显式传入（工具行跟 liveProcessDetail、推理行跟 settledReasoningPreview，是两个不同开关）
- **小鲸鱼归位**：深潜行补 24dp 横向内边距（原生窄屏 `8px + 16px`）并把鲸鱼包进 16×16 居中盒，左边缘与上方进程行图标同一条竖线；转录区 `contentPadding` 同步 16→24dp。三值收进 `design/DshLayout.kt` 并注明原生出处

防回退：`StatsDockLayoutTest` 重写为常量守卫（锁死 12sp / 14dp / 22dp / 12-6-6 gap），任何重新引入缩放的改动会先在这里变红。

## 0.9.5（2026-12-07）

- **「深度求索中」真正固定**：从消息流尾槽移到输入框上方固定槽位——与对话内容是两块，不随消息滚动（独立计时器语义不变）
- **简洁模式绿点 bash 散行彻底移除**：完成/失败的工具行是过程内容，原生里永远是组员，不再渲染独立散行（状态点+bash 泄露口）
## 0.9.4（2026-12-07）

真机反馈四项修复 + 原生对齐两批：

- **修复打开会话仍弹到最顶**：根因不在 scrollToItem 估高，而在跟随门禁——`following` 跨会话保留旧值且锚定前 nearBottom 瞬时判定会把它拉成 false，锚定 effect 永不执行。修法：following 以会话为 key 重置为 true、锚定 effect 键入 sessionKey、锚定落地（onAnchorDone）前不启用 nearBottom 跟随判定、锚定分支不受 following 门禁
- **修复底缘小元件被手势条裁切**：Scaffold contentWindowInsets 清零，composer 区显式 `navigationBarsPadding().imePadding()`（navbar 先消费、ime 只补差值），胶囊与「深度求索中」行完整可见
- **简洁/标准模式已完成回合过程行整体隐藏**（对标 presentation-policy.ts）：reducer 新增 foldCompletedTurns（覆盖 Manual 保留展开）；运行中工具不再平铺「bash …」原始行，统一为「活动标题 · 实时 detail」行（简洁档 detail 关闭）；组展开态成员行=图标+标题+「 · 」+次要色 detail（推理成员=「思考」+think 图标）；展开态组标题切换现在时活动语
- **发送键改原生素材**：发送态用原生 send-outline 转制 ic_dsh_send（14dp），停止态用 Material Stop 图标（原生无专用停止素材）
- **「深度求索中」重构为独立计时组件**（对标原生 RunningStatus "clock isolated from the transcript's render cycle"）：新文件 ui/DeepDivingStatus.kt，内部自持时钟（只依赖 startTime），挂载条件只看会话运行中，与 tail/消息重组完全解耦，tail 为空也显示且首 token 到达不再重置计时

## 0.9.3（2026-12-07）

原生对齐两批：

- **鲸鱼与工作步骤图标全部替换为原生素材**：删除 Canvas 自绘鲸尾，改用原生 running-whale@2x.png APNG 提取的 60 帧 animation-list（每帧 20ms，14dp 染品牌色）；22 个图标从 Material 近似换成原生 SVG 转制 VectorDrawable（ic_dsh_*，逐条对号 ChatGroupSeat.tsx PROCESS_ICONS 与 TurnTriggerNodeView.tsx TRIGGER_ICONS；命令行/压缩标记按原生用 api-outline）
- **「深度求索中」行常驻 + 蓝色扫光**：本轮运行期间常驻在内容之下（tail 为空也显示），0.5dp 分隔线 + 28dp 行 + 原生鲸鱼 + 深潜蓝 shimmer 文本（tnum 等宽数字，105° 扫光 1.5s/0.3s delay，对标 TextShimmer）；运行中的步骤标题同款扫光
- **修复打开会话弹到最顶**：锚定前等列表挂齐，定位后校验 lastVisible 未到底则重试（根因：LazyColumn 未测量行估高偏差）

## 0.9.2（2026-12-07）

真机反馈四项修复：

- **计划按钮移出输入框控制行**（不再挤占发送键；开启态显示独立状态条，点击退出；入口=斜杠菜单 /plan）
- **统计胶囊等比缩放**：窄屏完整显示，间距统一收敛，不再右侧溢出
- **侧边栏 85% 宽**：会话行高 52dp、标题 15sp、行距加大；灰色空闲状态点不再渲染（仅运行/待审批/未读显示）
- **工作步骤展示/收起/图标重对齐原生**（逐条对照 dsh-client-ui-chat ChatGroupSeat.tsx）：命令=Api、读取=FolderOpen、联网=Public、计划=Assignment 等映射修正；chevron 方向修正；折叠标题 done-title 组合规则对齐；「工作步骤收起时机」「收起后显示的回复」两个设置真实接线生效

## 0.9.1（2026-12-07）

0.9.0 真机反馈修复 + 对齐补齐：

- **图标回退 0.7 版本**（启动器资源整体恢复，含删除 0.9.0 新增密度目录）
- **修复定时任务/后台任务抽屉误自弹且无法退出**（可见性状态未接线）
- **修复窄屏下连接状态胶囊文字被裁**（chip 移入标题区，actions 只留图标）
- **补齐蓝色鲸尾动态图标**：「深度求索中」前原生同款摆动鲸尾（±14°+呼吸）
- **文案对齐原生**：「深度求索中，用时 3分34秒 ···」（分+秒制，结尾省略号）
- 修复 CI：gradlew IPv6 偏好限 WSL2、SecretMask 敏感检查误报（check.sh 与 workflow 双处）

## 0.9.0（2026-12-07）

阶段 6「深度对齐」（12 项，指导书-20261207）+ 阶段 0–5 全量整改（自 0.8.0 起 60+ 提交）：

**长回合可用性**
- 前台服务保活：有活跃回合/待审批/排队时通知栏常驻（可停止），锁屏不再断流；进程回收后自动恢复并提示进度已补齐
- observeState 长流替代轮询：审批/运行徽标近实时

**对话流（transcript）**
- 工具真实输出：bash stdout+退出码、diff 增删行数、搜索命中分组、web 链接可点、todo 三态、交付卡
- 变更文件卡以 workspace/changes 为权威源，bash 改动不再漏
- 节点降噪：模型切换/权限变更等 7 类不再刷屏，重试聚合卡，节点回落原生密度
- @ 引用渲染为 chip（会话引用可点跳转）；密钥自动打码（30 种格式，长按显原文，复制得原文）

**交互闭环**
- 真队列：可见/编辑/删除/插话，跨会话不丢
- 审批全屏卡：参数详情+风险警告+Enter/Esc；追问接管（多问题/跳过/批量提交）；计划模式+计划正文卡；反馈弹窗（分类/冲突处理）
- 消息动作栏：复制/赞踩/分支
- goal/todo 面板、动态命令+技能菜单（删硬编码，40+ 技能可达）、jobs 抽屉、schedule 编辑器、子智能体活视图、会话列表实时化

**工程**
- 测试 89→390；golden 回放防线；覆盖矩阵 CI 门禁（契约快照）；600 行红线门禁；提交信息纪律；默认 JDK25 环境可开箱构建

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
