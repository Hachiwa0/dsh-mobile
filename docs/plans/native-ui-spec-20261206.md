# 原生 DSH Web 客户端 UI 实现规范（2026-12-06，9 项 UI 对齐）

> **2026-12-07 更正（重要）**：本文件第 3 节「图标对照表」把 `IconDatabase` 映射到 Material 的 `Storage`，
> **该映射是错的** —— `Storage` 是硬盘方块，原生 `IconDatabaseOutlineRegular` 是数据库圆柱，形状完全不同。
> 该错误已被实现方沿用多轮。**图标一律以原生 SVG 为准**：
> `dsh-web-frontend/dist` 的图标注册表（键名如 `database-outline` / `gauge-outline`）→ 转制
> `res/drawable/ic_dsh_*.xml`。Material 图标只可作为**语义**参考，不可作为**形状**来源。
> 已按此改正的：`ic_dsh_database.xml`、`ic_dsh_gauge.xml`。

原生源码基路径：`~/.local/dsh-global/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/`（下称 `PKGS`）。每个插件是 `lib/client.js` 单文件 bundle（含内联 CSS module 与 locale 字典）。安卓路径相对 `app/src/main/java/cloud/chii/dshmobile/`。

## 1. 设置页（Settings）

**【原生形态】** 设置是 shell 面板：左侧 nav 列 + 右侧 section。slot：`settings.header`、`settings.close`、`settings.section`（每条一个独立页，带 icon）、`settings.general.item`（General 页单个偏好行）。

**General 页条目**（全部 occupants）：
| id | 行为 |
|---|---|
| `language` | 语言下拉 |
| `appearance` (10) | 外观：亮/暗/跟随系统 |
| `font-size` (11) | 字号组 |
| `transcript-view` (12) | 会话记录视图 |
| `developer-tools` (15) | 开发者工具开关 |
| `shortcuts` (16) | 快捷键列表 |
| `link-opening` (17) | 链接打开方式 |
| `composer-enter` (20) | Enter 行为（发送/换行/排队-steer） |
| `permission` | 新会话默认权限模式（PermissionRow） |
| `performance-usage` (30) | 统计胶囊显示模式（full/compact/隐藏） |
| `current-version` (100) | 当前版本 |
| session-log UploadRow | 会话日志上传 |

独立 section：Models、Plugins、Shell、Subagent、Account、Web Search、Agent Loop。
General 行视觉：上下 16px padding、0.5px 底部分隔线、title 14px/22px + desc 12px/18px（tertiary）、右 48px 留白；selector 高 36px 圆角 md。
侧边栏底部：`sidebar.settings` 入口。

**【安卓现状】** 无统一设置页。入口散在 `ui/SessionDrawer.kt`：DrawerActionRow「权限」(:206)、「崩溃日志」(:220)、「实验功能」GLM (:229)。
**【实现要点】** 建 `ui/SettingsScreen.kt`（Sheet/Screen），tab = 常规/关于；每行统一 16dp 垂直 padding + 0.5dp 分隔线 + 标题 14sp + 描述 12sp tertiary + 右对齐控件。权限默认值/GLM 实验/崩溃日志迁入；抽屉底部留一行「设置」。

## 2. 权限选择

**【原生形态】** 主位置 = composer 控制行 `modes` 组（"+" 按钮后）：slot `conversation.input.permission`（`PermissionSelect`）。Trigger：高 28px、无边框透明底、圆角 sm、13px/500、label-secondary、`padding 0 4px 0 8px`、gap 4px；内容 = 权限图标(14px) + 名称 + 下拉 chevron（12px）。宽 ≤460px 时隐藏文字。图标：`PermissionIconReadOnly/WorkspaceWrite/FullAccess/AutoReview Regular`。菜单 popupSelect；`fullAccess` 与 `auto` 需确认弹窗（勾选 acknowledge 后才能 enable）。文案：仅可查看 / 工作区内修改 / 完全权限 / 自动审查(EXP badge)。
**【安卓现状】** `ui/PermissionPresetSheet.kt`（ModalBottomSheet），入口在抽屉底部；composer 内无入口。
**【实现要点】** composer 控制行加透明 pill（图标 14dp + 名称 13sp + ArrowDropDown 12dp）→ 菜单列 preset + 图标；fullAccess 确认对话框。抽屉原行改「默认权限」设置入口。

## 3. 图标对照表（原生 → Material 3）

| 原生 | Material | 原生 | Material |
|---|---|---|---|
| IconPlusOutlineMedium（"+" 14px） | `Icons.Outlined.Add` | IconPaperclipOutlineRegular | `AttachFile` |
| 发送（纸飞机 16px） | `Icons.Outlined.Send` | 停止（16px 圆角方） | 自绘 10dp 方形 |
| IconTriangleRightFill（continue 1.5×） | `PlayArrow` | 发送中 spinner | `CircularProgressIndicator(14dp)` |
| IconChevronDown/Up/Left/Right | `KeyboardArrow*` / `ExpandMore` | IconCheckOutline 14px | `Check` |
| IconSearchOutline | `Search` | IconNewChatOutline | `AddComment`/`ChatBubbleOutline` |
| IconPin/Unpin 16px | `PushPin` | IconArchive* | `Inventory2/Unarchive` |
| IconEditOutline | `Edit` | IconTrashOutline | `Delete` |
| IconFolderClose/Open | `Folder/FolderOpen` | IconDatabase 14px（**token 用量胶囊**） | ⚠️ **不要映射 Material**：`Storage` 是硬盘方块，与原生数据库圆柱形状不同。见下方更正 |
| IconGauge 14px（**活动统计**） | `Speed` | IconChecklistOutline | `Checklist` |
| IconClockOutline | `Schedule` | IconPlanOutline | `Assignment` |
| IconThinkOutline | `Psychology` | IconWarning/Triangle | `Warning/WarningAmber` |
| IconSettingsOutline | `Settings` | IconEllipsisOutline（横向三点） | `MoreHoriz` |
| StateDot 8px | 6–8dp CircleShape | ContextMeter 环 | Canvas 自绘（已对） |

**【实现要点】** 建 `ui/icons/IconMap.kt` 集中映射 + 14/16dp 尺寸 helper，替换散落引用。

## 4. Composer 按钮布局

**【原生形态】**（InputBar `uV2eYG_`）
```
card（圆角 panel、bg=input-major、软阴影、padding-top 8px、列 gap 12px）
├ [overlay/accessory/附件槽]
├ DraftEditor（min-height 36px）
└ row（flex-wrap、space-between、gap 12px、padding 2px 8px 6px）
  ├ tools（左组 gap 12px）
  │   ├ add：28×28 圆形（999px）、bg=selector、IconPlus 14px → 命令菜单（/ 与附件合一）
  │   └ modes：permission pill + plan
  └ trailing（右组 gap 12px、margin-left:auto）
      ├ standardControls：model pill（模型 · effort）
      └ primary 发送：34×34 圆形、bg=品牌蓝、白色 icon 16px、translateY(-2px)
        四态：发送纸飞机 / 停止方形 / 重试 PlayArrow 1.5× / 发送中 disabled+spinner
```
窄容器（≤560px）gap 收 8px；`data-model-compact` 模型 pill 只剩图标。
**【安卓现状】** `ui/components/Composer.kt`：无 "+"、无权限 pill、模型 chip 不显示 effort、发送位置关系不对。
**【实现要点】** 控制行 = `[+ 28dp | 权限 pill] ←空白→ [模型 pill | 发送 34dp]`；SpaceBetween；附件并入 "+" 弹菜单（图片/命令）。

## 5. 模型 + 推理等级

**【原生形态】** trailing 里 `conversation.input.model`（ModelSelect `_7KE1Ra_`）：高 28px 透明底 13px、label-secondary、max-width 360px；文案 `"{模型名} · {effort名|默认}"`（U+00B7），无 effort 档显示「默认」；chevron 12px。
**【安卓现状】** ModelChip 只显示 model；ModelPickerSheet 无 effort 分组。
**【实现要点】** chip 文案带 effort；ModelPickerSheet 加「模型/推理强度」分栏或分组，effort 含「默认」。

## 6. Composer 下方 dock（统计/token/上下文）

**【原生形态】** `.uV2eYG_dock{justify-content:center;align-items:center;gap:12px;padding-top:4px;min-height:22px}` — composer 卡片**下方**居中、无边框 12px 小字区。组成：ActivityPill（IconGauge，「{turns} turns · {steps} steps」+速度）、UsagePill（IconDatabase，「≈12.3K tokens」+缓存命中）、ContextMeter（14×14 圆环 + 百分比）。Pill：无边框透明底、12px、tabular-nums、label-tertiary、icon 14px、gap 6px、`padding 1px 8px`；点击弹详情 dialog。注意区分 `conversation.input.dock`（卡片上方：queue/todo）与 `conversation.composer.dock`（下方 pills）。
**【安卓现状】** StatsDock.kt 三 pill + DockPanel 标题行，放在 composer 上方（ChatScreen.kt:448/453）；拥挤。
**【实现要点】** ① ContextMeter + 活动/用量 pills 移到 ComposerCard **下方**居中 Row（gap 12dp、minHeight 22dp）；② pill 统一无边框透明底 12sp labelTertiary icon 14dp 水平 padding 8dp；③ 去掉 DockPanel/PanelTitle 标题行，pill 点开 dialog（UsageDetailDialog 保留）；④ GLM 收进用量明细或设置页，dock 常驻只留 活动/用量/上下文。

## 7. 侧边栏

**【原生形态】**（WorkspaceBrowser `bhn1Oq_` + Rows `YDXeBa_`）header 36px（组名 + 右侧 28×28 新建/搜索图标钮）；搜索 28px 高默认收起仅图标、展开输入框 13px/18px + 清除钮 + 结果计数 12px；行 32px 高圆角 md `padding 0 8px`：leading 16×20 StateDot → title 14px/20px flex:1 → rowResting（默认显示）：time **10px/16px** 相对时间 + pin 指示 16×20 label-caption；hover 才有 rowActions（Ellipsis 28×28 + 归档/置顶）。选中 bg=interactive-bg-hover。底部 `sidebar.settings`。
**【安卓现状】** SessionDrawer.kt：搜索框常驻(:302)、行高/时间字号未对齐、底部 DrawerActionRow(:748)。
**【实现要点】** 搜索收窄为图标→展开；时间 10sp labelTertiary；pin 用 PushPin 16dp；行高 32dp；组头/工具行 36dp。

## 8. 右上角连接状态

**【原生形态】** `titleRow` min-height 30px：左 titleCluster（面包屑 14px）→ 右 headerUtilities（28px 图标钮 gap 8px）→ headerCorner。标题 14px；hero 才有 26px 大标题。原生无常驻连接组件（断线用 toast）。
**【安卓现状】** ChatTopBar(:583)：menu + titleMedium 标题 + 子智能体 chip；断线顶部全宽 ConnStrip(:561)。
**【实现要点】** 标题降为 14sp weight500；右上 ConnectionChip（8dp 状态点 + 12sp「已连接/重连中/已断开」）点按弹连接设置；子智能体 chip 在其左侧；空间不足（BoxWithConstraints）上下排布或 chip 只留状态点；ConnStrip 仅 Disconnected 时保留细条。

## 9. 斜杠命令菜单

**【原生形态】** 输入 `/`（leading/inline）或点 "+" → PopupSelectView（`mufS8W_`）：MenuSurface 锚 composer 上方（bottom:calc(100%+4px)、min-width 220px、max-height 320px、padding 4px）→ 顶部搜索框（12px「Search…」）→ 分组 sticky 组头（commands/add）→ 选项行 12px、`padding 5px 7px`、圆角 md、**高亮 = interactive-bg-hover**（非纯蓝）；行 = label + 8px badge + detail 11px tertiary + 当前项 Check 14px。键盘 ↑↓ + Enter/Tab、Esc 关闭、hover 同步。六个内置命令：goal、plan、feedback、compact、permission、export；中文别名：目标/计划/反馈/压缩/权限/导出。
**【安卓现状】** 无。
**【实现要点】** 新建 `ui/components/SlashCommandMenu.kt`：draft 以 `/` 开头时过滤（含中文别名）；行 26dp 高、12sp、高亮 `c.hover` 底 + 右侧 Check；↑↓/Enter/Esc；选中剥离 `/cmd` 执行（compact→session/compact RPC，permission→复用 §2，export→session-log，goal/plan/feedback→对应动作或提示）。

## 附：通用设计 token

- 小字 12px/18–20px label-tertiary；行内控件高 28px、图标 14px、gap 4–6px；primary 发送 34px 圆形。
- 高亮/选中统一 `interactive-bg-hover`（安卓 `c.hover`），实心蓝只用于品牌 primary、活动 tab 下划线、链接。
- 弹层：圆角 lg、菜单底色、prominent 阴影、内 padding 4–12px。
