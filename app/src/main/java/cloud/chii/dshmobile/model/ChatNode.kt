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

/** node kind 常量（与旧 ChatItem 各子类一一对应；见 ChatNodeFolder 的对应表）。 */
object NodeKeys {
    const val USER = "user" // 旧 ChatItem.User（user/message source.kind=user）
    const val ASSISTANT_STEP = "assistant-step" // 旧 ChatItem.Assistant（assistant/message 提交）
    const val TOOL_CALL = "tool-call" // 旧 ChatItem.ToolResult（tool/call + tool/result 折叠）
    const val PROCESS_GROUP = "process-group" // 旧 ChatItem.ProcessGroup（turn/end 回合折叠）
    const val COMMAND = "command" // 旧 ChatItem.CommandRow（command/run|done）
    const val COMPACTION = "compaction" // 旧 ChatItem.CompactionMarker（压缩检查点）
    const val TRIGGER = "trigger" // 旧 ChatItem.TriggerRow（B5 触发来源行）
    const val SYSTEM = "system" // 旧 ChatItem.System
    const val ATTACHMENT_IMAGE = "attachment-image" // 旧 ChatItem.AttachmentImage（S3.6 图片引用）
    // ---- 任务 1.3（阶段 1.3）新增事件分支的 node kind（能对上原生 key 的用原生名）----
    const val STEERING = "steering" // ChatItem.SteeringRow（turn 中后到的用户消息，原生 steering 节点）
    const val PLAN_MODE = "plan-mode" // ChatItem.PlanModeRow（plan/mode）
    const val TODO = "todo" // ChatItem.TodoCard（todo/write 整表快照，同 key 覆盖）
    const val GOAL = "goal" // ChatItem.GoalRow（goal/change）
    const val MODEL_SELECTION = "model-selection" // ChatItem.NoteRow（model/selection）
    const val PERMISSION_PRESET = "permission-preset" // ChatItem.NoteRow（permission/preset）
    const val APPROVAL = "approval" // ChatItem.NoteRow（approval/asked|decided 记录行；交互卡归阶段 3）
    const val MODEL_RETRY = "model-retry" // ChatItem.NoteRow（assistant/attempt、llm/retry，原生 model-retry 节点）
    const val IMAGE_OFFLOAD = "image-offload" // ChatItem.NoteRow（image/offload）
    const val JOB = "job" // ChatItem.NoteRow（job/registered|settled，settled 同 key 结算）
    const val SCHEDULE = "schedule" // ChatItem.NoteRow（schedule/change）
    const val SUBAGENT_CATALOG = "subagent-catalog" // ChatItem.NoteRow（subagent/catalog）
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
