package cloud.chii.dshmobile.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable

/**
 * 任务 1.1（审计方案 §5 阶段 1）：ChatNode 键控节点模型（双写过渡）。
 *
 * 设计：`key + kind + payload` 三元组取代旧 sealed interface ChatItem 的类型分派——
 * kind 是稳定的字符串 node key（见 [NodeKeys]），payload 在过渡期直接复用现有 ChatItem
 * 实例（双写：SessionReducer 同时产出 ChatItem 列表与本列表，二者由同一事件流推导、
 * 同 key 对应，见 domain/ChatNodeFolder 的投影注释）。后续卡把 payload 逐类换成专用
 * NodePayload 时，kind 契约不变、renderer 分批切换，UI 逐屏迁移。
 *
 * 后续切换路径（本卡不改 ChatScreen 渲染）：
 *  1. ChatScreen/LazyColumn 的 items(key = ChatItem.key) 改为 items(key = ChatNode.key)，
 *     渲染分支从 when(ChatItem) 换成 `renderers.get(node.kind).Render(node)`；
 *  2. 每个旧 Row 组件包一层 NodeRenderer 注册进 [ChatNodeRenderers.registry]，注册完一个
 *     kind 就能删掉 ChatScreen 里对应的一个 when 分支——新增节点类型从此 = 加一个
 *     renderer + 一个 reducer 分支，ChatScreen 不再改动；
 *  3. 全部 kind 切换完成后（golden 双写断言退位给 ChatNode 单写断言），删除 ChatItem
 *     sealed interface 与双写投影。
 */
@Immutable
data class ChatNode(
    /** 稳定键：与旧 ChatItem.key 完全一致（双写一一对应的锚点，LazyColumn 复用也用它）。 */
    val key: String,
    /** 节点类型（NodeKeys 常量）；renderer 注册表按它分派。 */
    val kind: String,
    /**
     * 节点载荷。过渡期 = 对应的旧 ChatItem 实例（同一个 key）；后续卡逐类替换为
     * 专用 payload 类型（如 ToolNodePayload 携带 output/meta），kind 契约不变。
     */
    val payload: Any?,
)

// 任务 1.2 正名对照（不改 reducer 行为，只改常量取值；映射见各行注释）：
// 原生 register-node-renderers.ts 注册的 20 个 node key =
// user / assistant-step / tool-call / command / command-input / compaction /
// manual-compaction / context / model-retry / question-reply / steering /
// system-prompt / turn-error / turn-max-tokens / turn-process / turn-tail /
// turn-trigger / workflow-run / unknown，另有 goal / plan 等扩展节点族。
// 本 App 尚无事件输入的 key（登记阶段后续，不造假渲染器）：
//  - command-input（原生命令输入行）、manual-compaction（手动压缩触发）
//  - context（上下文注入消息）、question-reply（追问答复，交互卡归阶段 3）
//  - turn-error / turn-max-tokens / turn-tail（回合错误/截断/收尾行）
//  - workflow-run（工作流回合）、unknown（未知事件兜底，registry fallback 已承担占位）
object NodeKeys {
    const val USER = "user" // 旧 ChatItem.User（user/message source.kind=user）＝原生 user
    const val ASSISTANT_STEP = "assistant-step" // 旧 ChatItem.Assistant（assistant/message 提交）＝原生 assistant-step
    const val TOOL_CALL = "tool-call" // 旧 ChatItem.ToolResult（tool/call + tool/result 折叠）＝原生 tool-call
    // 正名：旧 "process-group" → 原生 "turn-process"（turn/end 回合工具折叠，TurnProcessNodeView）
    const val PROCESS_GROUP = "turn-process"
    const val COMMAND = "command" // 旧 ChatItem.CommandRow（command/run|done）＝原生 command
    const val COMPACTION = "compaction" // 旧 ChatItem.CompactionMarker（压缩检查点）＝原生 compaction
    // 正名：旧 "trigger" → 原生 "turn-trigger"（B5 触发来源行，TurnTriggerNodeView）
    const val TRIGGER = "turn-trigger"
    // 正名：旧 "system" → 原生 "system-prompt"（system/message 系统行，SystemPromptNodeView）
    const val SYSTEM = "system-prompt"
    const val ATTACHMENT_IMAGE = "attachment-image" // 旧 ChatItem.AttachmentImage（S3.6 图片引用，App 扩展 kind）
    // ---- 任务 1.3（阶段 1.3）新增事件分支的 node kind（能对上原生 key 的用原生名）----
    const val STEERING = "steering" // ChatItem.SteeringRow（turn 中后到的用户消息，原生 steering 节点）
    // ---- A8「自造节点降噪决策」（指导书批 3，决策登记 docs/COVERAGE.md）----
    // 已按甲（删除 reducer 产出）移除的自造 kind 常量：MODEL_SELECTION / PERMISSION_PRESET
    // （用户自主动作不回显）、IMAGE_OFFLOAD（改走一次性 notice，见 reducer transientNotice）、
    // TODO（只留 TodoDock + todo_write 工具行，方案甲）、PLAN_MODE（只留 PlanModeStore chip）。
    // ChatNodeFolder 与注册表同步清理，注册节点数回落 17（原生 15，区间 15–18 内）。
    const val GOAL = "goal" // ChatItem.GoalRow（goal/change；A8 乙：变更历史降噪保留，连续聚合）
    const val APPROVAL = "approval" // ChatItem.NoteRow（approval/asked|decided；A8 乙：谁批准了什么）
    const val MODEL_RETRY = "model-retry" // ChatItem.RetryCard（llm/retry + assistant/attempt，原生 model-retry 节点）
    const val JOB = "job" // ChatItem.JobCard（job/registered|settled，settled 同 key 结算）
    const val SCHEDULE = "schedule" // ChatItem.ScheduleCard（schedule/change）
    const val SUBAGENT_CATALOG = "subagent-catalog" // ChatItem.SubagentCatalogCard（subagent/catalog 聚合）
    // 任务 4.7：turn 尾变更文件卡（ChatItem.DeliverablesCard）。原生同名 key "turn-tail"
    // 由挂载点承载；安卓改为 reducer 在 turn/end 产出（差异见 ChatItem.DeliverablesCard 注释）。
    const val TURN_TAIL = "turn-tail"
    // A6「计划正文卡」：原生 turn-tail 挂载点的 PlanCards（dsh-client-ui-plan PlanCard.tsx）
    // 对应面；安卓由 reducer 在 exit_plan_mode tool/call 时落 ChatItem.PlanCard（正文持久源
    // = 入参 plan 字段，与原生 plan.ts submittedPlan 同款）。用原生同名词族 "plan"。
    const val PLAN = "plan"
}

/**
 * 节点渲染器：按 kind 注册的 @Composable。目标形态（方案 §5 阶段 1）：
 * 新增节点类型 = 实现一个 NodeRenderer 注册进来 + reducer 加一个分支，ChatScreen 零改动。
 */
fun interface NodeRenderer {
    @Composable
    fun Render(node: ChatNode)
}

/**
 * 运行时 renderer 注册表（Map + 锁，单例级、App 作用域持有，见 [ChatNodeRenderers]）。
 *  - register 覆盖同名 kind（切换期同 kind 换实现无痛）；
 *  - get 未注册时回落 [default]（unknown 兜底，渲染占位不崩）。
 */
class NodeRendererRegistry {
    private val map = LinkedHashMap<String, NodeRenderer>()
    private val lock = Any()

    private val fallback = NodeRenderer { _ -> }

    /** 注册/覆盖一个 kind 的 renderer。 */
    fun register(kind: String, renderer: NodeRenderer) {
        synchronized(lock) { map[kind] = renderer }
    }

    /** 取 renderer：未注册的 kind 回落占位 renderer（unknown 兜底，不抛异常）。 */
    fun get(kind: String): NodeRenderer = synchronized(lock) { map[kind] ?: fallback }

    /** 已注册 kind 集合快照（测试/诊断用）。 */
    fun registeredKinds(): Set<String> = synchronized(lock) { map.keys.toSet() }
}

/**
 * renderer 注册表单例（App 作用域）：ChatScreen 切换后从这里取。
 * 本卡不注册任何具体 renderer（UI 逐屏切换是后续卡），所有 kind 走 unknown 占位兜底；
 * 每切换一个 kind，后续卡在这里 register 一行即可。
 */
object ChatNodeRenderers {
    val registry: NodeRendererRegistry = NodeRendererRegistry()
}
