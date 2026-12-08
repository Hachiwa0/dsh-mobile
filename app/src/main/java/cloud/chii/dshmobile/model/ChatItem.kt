package cloud.chii.dshmobile.model

import androidx.compose.runtime.Immutable

/**
 * 归一化后的对话领域模型（手机端只认这些，不认 DSH 的原始事件）。
 * 与 spike/golden/*.jsonl 的对应关系：
 *  - user/message(source.kind=user)            → User
 *  - assistant-stream chunk(block-*/…-delta)   → Assistant 的草稿块（按 attemptId/revision 重组）
 *  - assistant/message 提交                    → 用最终文本整段替换草稿
 *  - tool/call + tool/result                   → ToolResult
 *  - turn/end（B3，对标 TurnProcessNodeView）   → 本回合工具行折叠为 ProcessGroup
 *  - command/run + command/done（B4）           → CommandRow
 *  - compaction/summary + compact-checkpoint    → CompactionMarker
 *  - user/message(source.kind 非 user，B5)      → TriggerRow
 */
@Immutable
sealed interface ContentBlock {
    data class Reasoning(val text: String) : ContentBlock
    data class Text(val text: String) : ContentBlock
    data class ToolCall(val callId: String, val name: String, val arguments: String) : ContentBlock
}

@Immutable
enum class ToolStatus { Running, Done, Error }

/**
 * 助手行属于「一节点两行」的哪一段（对标原生 process-groups.ts:156-163 的
 * `pending.push({groupPart:'reasoning'})` / `emit({groupPart:'response'})`）：
 *  - [Both]：未拆分（冗长档不分组时沿用旧形态，推理与正文同排）
 *  - [Reasoning]：推理段，折进过程组当成员
 *  - [Response]：回复段，留在组外
 * 原生 `chatNode` 只有一条 assistant-step，两行由 groupPart 决定各渲哪些块；
 * 本端在同一投影里做同样的切分。
 */
@Immutable
enum class AssistantPart { Both, Reasoning, Response }

/**
 * 乐观发送展示状态（修改计划-v2 §8.2，S2 接线）：与 domain/OutgoingState 一一对应，
 * 但放在 model 层避免 model → domain 反向依赖；仅 VM 生成的 opt- 前缀 User 项携带。
 */
@Immutable
enum class SendState { Sending, Sent, Failed }

/**
 * 已发送用户消息里的 `@` 引用（指导书 A3，wire 形态见 domain/UserRefParser.kt 注释）：
 * 解析在 reducer 侧（parseUserRefs 纯函数），refs 仅作渲染层 chip 的存在性标记——
 * chip 的位置/label 由渲染层再取 parseUserRefs(text) 的 span（快照摘要不含 refs，golden 稳定）。
 */
@Immutable
sealed interface UserRef

/** `@path` / `@"path with spaces"`（不含尾 `/`）。 */
@Immutable
data class FileRef(val path: String) : UserRef

/** `@path/`（带尾 `/` 的目录引用）。 */
@Immutable
data class FolderRef(val path: String) : UserRef

/** `@[label](dsh-session:…)` 会话引用（[label] 为 mention 文案，[sessionId] 为解码后的会话 id）。 */
@Immutable
data class SessionRef(val label: String, val sessionId: String) : UserRef

@Immutable
sealed interface ChatItem {
    val key: String

    /**
     * 过程组成员（**顺序即发生顺序**：原生组的 members 就是步骤串本身，
     * 推理行与工具行按时序交错，不能按类型分桶渲染）。
     */
    @Immutable
    sealed interface ProcessMember {
        @Immutable
        data class Tool(val item: ToolResult) : ProcessMember
        @Immutable
        data class Reasoning(val text: String, val streaming: Boolean = false) : ProcessMember
    }

    /** 兼容旧调用点的推理成员构造（= [ProcessMember.Reasoning]）。 */
    @Immutable
    data class ReasoningMember(val text: String, val streaming: Boolean = false)

    /** [sendState] 非空表示乐观发送项（key 以 "opt-" 开头），气泡下方渲染状态行（S2）。 */
    data class User(
        override val key: String,
        val text: String,
        val sendState: SendState? = null,
        /** A3：content 里解析出的 `@` 引用（reducer 经 domain.parseUserRefs 产出；快照摘要不含本字段）。 */
        val refs: List<UserRef> = emptyList(),
    ) : ChatItem

    data class Assistant(
        override val key: String,
        val blocks: List<ContentBlock>,
        val streaming: Boolean = false,
        /** 本行承载的段（见 [AssistantPart]）；拆分由投影层做，reducer 恒产 [AssistantPart.Both]。 */
        val part: AssistantPart = AssistantPart.Both,
        /**
         * 回合归属（wire `assistant/message` 的 data.turn，缺省回落 lastSeenTurn）。
         * 原生 assistant-step 节点的 location 带 turn；本端用于投影层判断「该回合的过程组
         * 是否已建立」（已建立的组已收走推理段，本行不再重复渲染）。
         */
        val turn: Long? = null,
    ) : ChatItem

    /**
     * 工具调用结果行。[turn] 为 tool/call 事件 data.turn 的回合归属（B3 对标
     * dsh-session/types.ts:369；历史分页等缺 turn 的行保持 null，不参与回合折叠）。
     */
    data class ToolResult(
        override val key: String,
        val callId: String,
        val name: String,
        val status: ToolStatus,
        val summary: String,
        val turn: Long? = null,
        /**
         * 真输出文本（0.1 修工具结果丢失）：tool/result 的 message.content 里 type=text
         * 块 text 拼接（dsh-session/types.ts:383-393）；无文本块/尚未结算为 null。
         */
        val output: String? = null,
        /** 工具私有表现层 payload（如 dsh-tool-fs 的 diff），存原样 JSON 字符串；无则为 null。 */
        val meta: String? = null,
        /** 顶层 error 的 name/code/reason 拼接（失败原因一句话）；无则为 null。 */
        val errorMessage: String? = null,
        /** tool/call 的入参原样 JSON；无则为 null（与收起态 [summary] 分开，不再互冒充）。 */
        val arguments: String? = null,
    ) : ChatItem

    /**
     * 回合过程折叠组（B3，对标原生 TurnProcessNodeView + 关闭态 ProcessGroupHeader）：
     * turn/end 后把本回合已完成工具行收进 [items]，折叠标题为「已停止/处理失败/
     * 已读取文件并执行了命令，用时 X秒」式；点折叠行展开/收起原工具行。
     * [autoExpand] = reason∈{aborted,interrupted,error}（原生对停败回合保持展开）。
     */
    data class ProcessGroup(
        override val key: String,
        val turn: Long,
        val title: String,
        val durationMs: Long?,
        /**
         * 组成员，**按发生顺序**排列（推理与工具交错）。原生 `GroupSnapshot.members`
         * 就是这条序列；此前拆成 `items` + `reasoning` 两个列表，渲染时必然把推理全
         * 排到工具前面——真机上就是"一屏「思考」堆在上面"。
         */
        val members: List<ProcessMember> = emptyList(),
        /** Original consecutive process runs, split at assistant replies (native process-groups.ts:156-163). */
        val runs: List<ProcessRun> = emptyList(),
        val autoExpand: Boolean = false,
        /**
         * 卡4（p92-steps）：折叠进组的助手回复（ui_step_reply_filter 接线）。原生
         * foldedReplies=final（ChatNodeSeat.tsx:73 keepReplies=false）把非最终助手回复
         * 折进 turn 折叠面、展开可见；安卓在 foldTurn 落位时搬移，全部回复档恒为空表。
         * 渲染：ProcessGroupRow 展开态按 Text 块以 MarkdownText 补显在工具行之后。
         */
        val replies: List<Assistant> = emptyList(),
        /**
         * 组是否可展开。ui_step_reply_filter=仅摘要（Summary）时为 false：组头点击无效，
         * 只剩 done-title 行（任务口径「仅摘要=只有 done-title 行」）。
         */
        val expandable: Boolean = true,

        /**
         * 组是否已结算。false = 仍在积累的最后一个运行段（原生 `flush(followed)` 的
         * followed=false），此刻组头显示实时活动语；true 时组头显示活动摘要
         * （`processTitle`，如「修改了文件并执行了命令」）。
         */
        val closed: Boolean = true,
        /**
         * 是否「回合级控制行」（原生 turn-process 节点）：只有回合结束后才出现，标题为
         * 「已完成 / 已完成，用时 X秒」。与运行段组头是两个不同层级——原生同一回合可能
         * 有多条运行段组头（穿插在回复之间）外加一条回合控制行。
         */
        val control: Boolean = false,
        /** Latest completed Turn stays flat until the next user input in next-input mode. */
        val flat: Boolean = false,
    ) : ChatItem

    @Immutable
    data class ProcessRun(
        val members: List<ProcessMember>,
        /** Reply immediately before this run; null for the first run. */
        val afterReplyKey: String? = null,
    )

    /**
     * 命令行（B4，对标 CommandNodeView / CompactionCommandCard）：command/run 起一行
     * running 态（compact→「正在压缩…」，其余→「执行中…」），command/done 原位结算。
     */
    data class CommandRow(
        override val key: String,
        val name: String,
        val args: String?,
        val running: Boolean,
        /** null=运行中；true=success；false=error。 */
        val success: Boolean? = null,
        /** command/done 的 text（成功时若有则展示；失败时随「命令失败」展示）。 */
        val outcomeText: String? = null,
    ) : ChatItem

    /**
     * 上下文压缩标记（B4，对标 CompactionItem/locale.ts:155）：compact-checkpoint 的
     * user/message 与 compaction/summary 配对后落此行；未配对成功则计数/摘要为 null
     * （无计数版「上下文已压缩」）。
     */
    data class CompactionMarker(
        override val key: String,
        val compactionId: String,
        /** shadowedSeqs.size；未配对为 null。 */
        val itemCount: Int?,
        /** shadowedTokenCount；未配对为 null。 */
        val tokenCount: Long?,
        /** summary blocks 的 text 拼接；未配对为 null。 */
        val summaryText: String?,
    ) : ChatItem

    /**
     * 回合触发来源行（B5，对标 turn-trigger.ts）：goal/schedule/subagent 等非用户
     * user/message 折叠为小行灰字；kind 保留供 UI 选图标。
     */
    data class TriggerRow(
        override val key: String,
        val label: String,
        val kind: String? = null,
        /** subagent 结束原因（reason/stopReason），供图标细分（可选）。 */
        val reason: String? = null,
        val timeMs: Long? = null,
        val body: String = "",
    ) : ChatItem

    /**
     * 任务 1.3（阶段 1.3）：插话行（对标原生 steering node key，message.ts:96-117 的
     * 「turn 进行中后到的用户消息」语义）：样式近似用户气泡但带「插话」标记。
     */
    data class SteeringRow(override val key: String, val text: String) : ChatItem

    /** todo/write 单条清单项（原生 dsh-tool-todo TodoItem：content + 三态 status）。 */
    data class TodoEntry(val content: String, val status: String)

    /**
     * 任务 1.3：目标变更小行（wire goal/change，原生 dsh-goal GoalChangeMeta：
     * operation∈create|edit|pause|resume|complete|block|clear + goal.objective/cleared）。
     */
    data class GoalRow(override val key: String, val operation: String, val objective: String?) : ChatItem

    /**
     * 任务 1.3：通用审计/状态小行（无图标的一句话记录行；A8 降噪后仅剩审批记录一类，
     * kind 恒为 NodeKeys.APPROVAL——连续同类行由 ChatNodeFolder 折叠为 [ApprovalGroup]）。
     */
    data class NoteRow(
        override val key: String,
        val nodeKind: String,
        val text: String,
    ) : ChatItem

    /**
     * A8 乙类「降噪保留」投影产物：连续同类审批记录折叠为一张卡（ChatNodeFolder.project
     * 在投影层合并，reducer 产物不变——双写与 golden 快照不受影响）。单次出现不折叠
     * （project 保留原 NoteRow payload），仅 ≥2 条连续时合并。
     */
    data class ApprovalGroup(override val key: String, val rows: List<NoteRow>) : ChatItem

    /**
     * A8 乙类：连续 goal/change 变更历史折叠（同 [ApprovalGroup] 的投影层合并口径，
     * 默认折叠为一行「目标变更 N 次」，展开看逐次明细；单次出现保留原 GoalRow payload）。
     */
    data class GoalGroup(override val key: String, val rows: List<GoalRow>) : ChatItem

    /**
     * A2.1 模型重试卡（对标原生 model-retry 节点 + conversation-nodes/retry.ts 的
     * producer-correlated RetryState 链）：同 turn 内多次重试 reducer 侧聚合为一卡，
     * 折叠行「重试 N 次后成功/失败」，展开看逐次原因。[attempts] 按 llm/retry 与
     * assistant/attempt 到达序累积；[settled] = 回合闭合或助手消息已提交。
     */
    data class RetryCard(
        override val key: String,
        /** wire llm/retry|assistant/attempt 的 data.turn（缺失回退 0，仅作聚合键）。 */
        val turn: Long,
        val attempts: List<RetryAttempt>,
        /** true = 助手消息已提交（重试后成功）；false = 回合闭合仍未成功；null = 重试进行中。 */
        val settled: Boolean? = null,
    ) : ChatItem

    /** 单次重试尝试（retry.ts ModelRetryNode 的安卓投影）。 */
    data class RetryAttempt(
        /** 第几次重试（wire retry；assistant/attempt 无此字段为 null）。 */
        val retry: Long?,
        /** 最大重试次数（wire maxRetries，mode=always 变体缺失为 null）。 */
        val maxRetries: Long?,
        /** 重试等待毫秒（wire delayMs）。 */
        val delayMs: Long?,
        /** 失败原因（wire failure.message，LlmFailure；assistant/attempt 无产出尝试为 null）。 */
        val reason: String?,
    )

    /**
     * A2.2 后台任务实卡（job/registered|settled；settled 同 key 原位结算）。
     * 终态口径与 JobsPanel.JobLifecycle 一致（running/completed/killed/failed/stopping），
     * 输出流与停止交互经 ChatNodeHost 宿主口（renderer 不持 store 单例）。
     */
    data class JobCard(
        override val key: String,
        val jobId: String,
        val label: String,
        val kind: String?,
        /** running|stopping|completed|killed|failed（wire job/settled status；registered=running）。 */
        val status: String,
        val startedAt: Long?,
        val finishedAt: Long?,
        /** 终态明细（wire detail，如 "exit code: 0"；killed 由 status 表达）。 */
        val detail: String?,
    ) : ChatItem

    /**
     * A2.4 定时任务实卡（schedule/change）。create 携带 [scheduleJson]（LegacyScheduleRecord
     * 原样 JSON），renderer 经 ScheduleRules.parseTask/summary/nextRunLabel 出
     * 规则摘要 + 状态 + 下次触发；delete/dispatch 无记录，仅 op 文案。
     */
    data class ScheduleCard(
        override val key: String,
        /** create|delete|dispatch（wire operation）。 */
        val operation: String,
        val scheduleJson: String?,
    ) : ChatItem

    /**
     * A2.3 子智能体目录实卡（subagent/catalog 聚合）：reducer 侧同 key "subagents"
     * 整表 upsert（同 [childId] 覆盖），>3 条由 renderer 默认折叠为「N 个子智能体」。
     */
    data class SubagentCatalogCard(
        override val key: String,
        val children: List<SubagentEntry>,
    ) : ChatItem

    /** 目录内单个子智能体（dsh-subagent catalog.ts SubagentCatalogEvent 的行投影）。 */
    data class SubagentEntry(
        val childId: String,
        /** v3 起 name 唯一（兄弟间）；旧版本 null。 */
        val name: String?,
        /** continuable 模式必带 label；one-shot/external 可选。 */
        val label: String?,
        /** one-shot|continuable|external|unknown。 */
        val mode: String?,
        /** 子会话创建时间（epoch ms；相对时间展示用）。 */
        val childCreatedAt: Long?,
    )

    /**
     * A6「计划正文卡」（对标原生 turn-tail 挂载点的 PlanCards + PlanPreview）：
     * exit_plan_mode 工具提交的计划全文卡——markdown 正文 + 首个 `#` 标题。
     * 正文持久源 = tool/call 事件的 data.arguments JSON 里的 plan 字段
     * （原生 PKGS/dsh-plan-mode + dsh-client-ui-plan/src/client/plan.ts 的
     * submittedPlan 同款口径；评审通道 question.detail 只是临时文档的另一呈现）。
     * 去重：评审请求在途时本卡隐藏（只显评审卡），评审结束（应答/取消）后本卡保留留档。
     */
    data class PlanCard(
        override val key: String,
        val turn: Long?,
        val callId: String,
        /** 正文首个 `#` 标题（原生 firstHeading 同款；缺失时 UI 回退「执行计划」）。 */
        val title: String?,
        val markdown: String,
    ) : ChatItem

    data class System(override val key: String, val text: String) : ChatItem

    /**
     * 变更卡来源（指导书 A5）：
     *  - [WorkspaceChanges]：权威源——Host 的 workspace/changes 事件（经 api/changes.summary
     *    读回的 git 派生全集，含 bash 改动），不标任何角标；
     *  - [ToolAggregate]：兜底——旧版 Host 无 workspace/changes 事件时由工具入参聚合
     *    （write/edit/apply_patch），卡片加「仅工具调用」小提示（防误当全集）。
     */
    enum class DeliverableSource { ToolAggregate, WorkspaceChanges }

    /**
     * 单个变更文件条目（A5 权威源；wire 见 dsh-workspace-changes/src/types.ts
     * WorkspaceChangedFile，行数实抓自本机原生会话日志）。added/deleted 为 0 表示
     * 二进制或超大文件（binary/oversized 标记区分）。
     */
    data class ChangedFile(
        val path: String,
        /** 工作目录相对展示路径（原生 display；缺失时回退 path）。 */
        val display: String? = null,
        val added: Int = 0,
        val deleted: Int = 0,
        val binary: Boolean = false,
        val oversized: Boolean = false,
    )

    /**
     * 任务 4.7「turn 尾变更文件卡」：回合结束时落卡的变更文件清单。
     * A5 升级：`workspace/changes` 事件 + api/changes.summary 读回的路径列表为权威源
     * （含 bash 改动），工具入参聚合（write/edit/apply_patch）降级为兜底并带角标。
     * [paths] 保序去重（权威源按原生 display 序；兜底 first-seen）；空列表不落卡。
     * [files] 仅权威源携带（兜底为空表）；[source] 区分来源（原生 ChangedFiles.tsx）。
     */
    data class DeliverablesCard(
        override val key: String,
        val turn: Long,
        val paths: List<String>,
        /** 权威源条目（含 added/deleted 行数）；兜底卡为空列表。 */
        val files: List<ChangedFile> = emptyList(),
        /** 卡片来源：权威（不标角标）/兜底（标「仅工具调用」）。 */
        val source: DeliverableSource = DeliverableSource.ToolAggregate,
    ) : ChatItem

    /**
     * 图片附件项（S3.6 §14.4 接收端，独立于 ContentBlock）：assistant/message content 里的
     * 图片引用 {type:"image", attachment:{…}} 渲染为单独消息项；base64 经 session/attachment 读回。
     * [bytes] 为引用的编码字节长度（session/attachment 请求会做字节长度校验，必须原样回传）。
     */
    data class AttachmentImage(
        override val key: String,
        val attachmentId: String,
        val mediaType: String,
        val width: Int,
        val height: Int,
        val bytes: Long = 0,
    ) : ChatItem
}

/** 组内工具成员（只用于摘要/计数；渲染必须走 [ChatItem.ProcessGroup.members] 的原始顺序）。 */
fun ChatItem.ProcessGroup.toolItems(): List<ChatItem.ToolResult> =
    members.filterIsInstance<ChatItem.ProcessMember.Tool>().map { it.item }

/** 组内推理成员文本（按发生顺序）。 */
fun ChatItem.ProcessGroup.reasoningTexts(): List<String> =
    members.filterIsInstance<ChatItem.ProcessMember.Reasoning>().map { it.text }
