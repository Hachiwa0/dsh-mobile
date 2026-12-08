package cloud.chii.dshmobile.domain

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 会话当前模型选择（projections.modelSelection.next ?? lastUsed）。 */
@Immutable
data class ModelSel(
    val provider: String,
    val model: String,
    val effort: String?,
)

/** 顶栏元信息（低频，独立 flow；不与消息流绑重组）。 */
@Immutable
data class ChatMeta(
    val title: String? = null,
    val model: String? = null,
    val selection: ModelSel? = null,
    val running: Boolean = false,
    val runningSinceMs: Long? = null,
)

/**
 * composer 发送四态中的「发送/发送中/重试」相位（规范 §4；running 停止态由 ChatMeta.running 承担）：
 * 由末条带 sendState 的乐观项推导（Sending→发送中 disabled+spinner；Failed→重试；其余→发送）。
 */
enum class SendPhase { Idle, Sending, Failed }


/**
 * 工作步骤收起时机（设置 ui_step_collapse 的 domain 侧存值；ChatStore 从 store.UiPrefs 映射，
 * domain 不反向依赖 store 层）。原生对应 chat-settings.ts COLLAPSE_TIMINGS（src/chat-settings.ts:19）
 * 只有 completion / next-input 两档；安卓三档的口径：
 *  - Immediate（「立即」）：每步完成即收进组，不等整回合（安卓扩展档，原生无对应）；
 *  - AfterReply（「回答结束后」）= 原生 completion（默认）：turn/end 折叠；
 *  - Manual（「手动」）：回合结束后不自动收起——组以展开态落位，组头即折叠按钮。
 */
enum class CollapseMode { Immediate, AfterReply, Manual }

/**
 * 收起后显示的回复（设置 ui_step_reply_filter 的 domain 侧存值）。原生对应
 * chat-settings.ts FOLDED_REPLIES = ['all', 'final']（src/chat-settings.ts:28）与
 * ChatNodeSeat.tsx:73 keepReplies 口径：all=每条助手回复都留在折叠面之外；final=只留
 * 最终回复，其余助手回复折进组（展开可见）；Summary（「仅摘要」）为安卓扩展档——
 * 最终回复同样折进组且组不可展开，只剩 done-title 行。
 */
enum class ReplyFilterMode { All, FinalOnly, Summary }

/**
 * 流式中的唯一可变块（高频；只有 StreamingTail 组件 collect 它）。
 * B1/B6 扩展（对标原生 process-activity.ts 的运行中活动推导）：
 *  - [runningToolName]/[runningToolArgsSoFar]：draft 里最后一个 tool 累积器的工具名与
 *    到目前为止的 arguments 原文（流式中可能不完整）；
 *  - [lastReasoningTail]：最后一个 reasoning 累积器尾部约 600 字符（无运行工具时取
 *    最后一段 reasoning 作 detail）；
 *  - [runningSinceMs]：turn/start 的 epoch ms（B6 运行计时），turn/end 清 null。
 */
@Immutable
data class TailState(
    val blocks: List<cloud.chii.dshmobile.model.ContentBlock>,
    val streaming: Boolean = true,
    val runningToolName: String? = null,
    val runningToolArgsSoFar: String? = null,
    val lastReasoningTail: String? = null,
    val runningSinceMs: Long? = null,
)

// ---- B1 活动分类与文案（纯 Kotlin，对标 dsh-client-ui-chat conversation-nodes/process-activity.ts、
//      chat/ChatGroupSeat.tsx PROCESS_ICONS、locale.ts:8-49；与原生逐条对齐）----

/** 活动类别：与原生 ProcessActivity 枚举一一对应（context 不由本端产生）。 */
enum class ProcessActivity { Thinking, Read, ReadImage, Search, Write, Edit, Commands, Code, WebSearch, WebFetch, Subagents, Plan, Questions, Tools }

/**
 * 工具名 → 活动类别。与原生 activity()（process-activity.ts:9-23）完全一致：
 * read/read_image/grep|glob|*_inspect/write/edit|apply_patch/bash|pwsh|exec_command|
 * write_stdin/terminal_* 前缀/run_code/web_search/web_fetch/subagent* 前缀/计划四件套/
 * 提问两件套/其余 tools。
 */
fun processActivityOf(toolName: String): ProcessActivity = when {
    toolName == "read" -> ProcessActivity.Read
    toolName == "read_image" -> ProcessActivity.ReadImage
    toolName == "grep" || toolName == "glob" || toolName.endsWith("_inspect") -> ProcessActivity.Search
    toolName == "write" -> ProcessActivity.Write
    toolName == "edit" || toolName == "apply_patch" -> ProcessActivity.Edit
    toolName == "bash" || toolName == "pwsh" || toolName == "exec_command" ||
        toolName == "write_stdin" || toolName.startsWith("terminal_") -> ProcessActivity.Commands
    toolName == "run_code" -> ProcessActivity.Code
    toolName == "web_search" -> ProcessActivity.WebSearch
    toolName == "web_fetch" -> ProcessActivity.WebFetch
    toolName == "subagent" || toolName.startsWith("subagent_") -> ProcessActivity.Subagents
    toolName == "todo_write" || toolName == "create_goal" || toolName == "update_goal" ||
        toolName == "get_goal" -> ProcessActivity.Plan
    toolName == "ask_user_question" || toolName == "request_user_input" -> ProcessActivity.Questions
    else -> ProcessActivity.Tools
}

/** 运行中文案（locale.ts `message.stepProcess.*`；questions 无「正在」前缀，原生如此）。 */
fun processRunningLabel(a: ProcessActivity): String = when (a) {
    ProcessActivity.Thinking -> "正在分析请求"
    ProcessActivity.Read -> "正在读取文件"
    ProcessActivity.ReadImage -> "正在读取图片"
    ProcessActivity.Write -> "正在写入文件"
    ProcessActivity.Search -> "正在搜索代码"
    ProcessActivity.Edit -> "正在编辑文件"
    ProcessActivity.Commands -> "正在运行命令"
    ProcessActivity.Code -> "正在运行代码"
    ProcessActivity.WebSearch -> "正在搜索网页"
    ProcessActivity.WebFetch -> "正在访问网页"
    ProcessActivity.Subagents -> "正在协调子智能体"
    ProcessActivity.Plan -> "正在更新计划"
    ProcessActivity.Questions -> "等待你的操作"
    ProcessActivity.Tools -> "正在调用工具"
}

/** 完成态短句（locale.ts `message.stepProcess.done.*`；B3 done-title 用）。 */
fun processDoneLabel(a: ProcessActivity): String = when (a) {
    ProcessActivity.Thinking -> "已完成分析"
    ProcessActivity.Read -> "已读取文件"
    ProcessActivity.ReadImage -> "已读取图片"
    ProcessActivity.Write -> "已写入文件"
    ProcessActivity.Search -> "已搜索代码"
    ProcessActivity.Edit -> "修改了文件"
    ProcessActivity.Commands -> "执行了命令"
    ProcessActivity.Code -> "运行了代码"
    ProcessActivity.WebSearch -> "已搜索网页"
    ProcessActivity.WebFetch -> "已访问网页"
    ProcessActivity.Subagents -> "已协调子智能体"
    ProcessActivity.Plan -> "更新了计划"
    ProcessActivity.Questions -> "向用户提出了问题"
    ProcessActivity.Tools -> "已调用工具"
}

/** detail 提取的键优先级（process-activity.ts LIVE_TOOL_DETAIL_KEYS，顺序一致）。 */
private val LIVE_TOOL_DETAIL_KEYS = listOf(
    "title", "description", "objective", "task", "task_name", "name", "question", "questions", "prompt", "message",
    "command", "cmd", "queries", "query", "pattern", "url", "uri", "file_path", "path", "target", "action", "status",
)

private const val DETAIL_MAX_CHARS = 160

/** detail 归一：压缩空白，160 字符截断加 …（对标 normalizeLiveToolText）。 */
fun normalizeProcessDetail(text: String): String {
    val n = text.replace(Regex("\\s+"), " ").trim()
    return if (n.length <= DETAIL_MAX_CHARS) n else n.take(DETAIL_MAX_CHARS - 1).trimEnd() + "…"
}

/** 单值 → detail 文本：字符串直取；全字符串数组 join「，」（任务口径）；questions 对象数组取 question 字段。 */
private fun detailFromValue(v: JsonElement): String = when (v) {
    is JsonPrimitive -> normalizeProcessDetail(v.contentOrNull ?: "")
    is JsonArray -> {
        val text = when {
            v.all { it is JsonPrimitive && it.isString } ->
                v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString("，")
            else ->
                v.mapNotNull { (it as? JsonObject)?.get("question") }
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .filter { it.isNotBlank() }
                    .joinToString("，")
        }
        normalizeProcessDetail(text)
    }
    else -> ""
}

/**
 * 流式中参数尚未完整（JSON 解析失败）时的兜底：按键优先级在原始文本上扫描
 * `"key":"value"` 字符串值（含转义还原、未闭合截断值即用），数组等复杂值留给完整解析路径。
 */
private fun scanStringValue(raw: String, key: String): String {
    val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*").find(raw) ?: return ""
    var i = m.range.last + 1
    if (i >= raw.length || raw[i] != '"') return ""
    i++
    val sb = StringBuilder()
    while (i < raw.length) {
        when (val ch = raw[i]) {
            '\\' -> {
                if (i + 1 >= raw.length) break
                when (raw[i + 1]) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    'b' -> { i += 2 }
                    'f' -> { i += 2 }
                    'u' ->
                        if (i + 5 < raw.length) {
                            runCatching { sb.append(raw.substring(i + 2, i + 6).toInt(16).toChar()) }
                            i += 6
                        } else break
                    else -> return ""
                }
            }
            '"' -> return normalizeProcessDetail(sb.toString())
            else -> { sb.append(ch); i++ }
        }
    }
    return normalizeProcessDetail(sb.toString())
}

/** 从该工具的 arguments JSON（可能流式截断）提取 detail（对标 liveToolDetail 的键优先级）。 */
fun liveToolDetail(argsSoFar: String?): String {
    if (argsSoFar.isNullOrBlank()) return ""
    val parsed = runCatching { Json.parseToJsonElement(argsSoFar) }.getOrNull()
    if (parsed is JsonObject) {
        for (key in LIVE_TOOL_DETAIL_KEYS) {
            val v = parsed[key] ?: continue
            if (v is JsonNull) continue
            val d = detailFromValue(v)
            if (d.isNotEmpty()) return d
        }
        return ""
    }
    for (key in LIVE_TOOL_DETAIL_KEYS) {
        val d = scanStringValue(argsSoFar, key)
        if (d.isNotEmpty()) return d
    }
    return ""
}

/** 无运行工具时：最后一段 reasoning 的最后一个非空段落（去掉 **），对标 liveReasoningDetail。 */
/**
 * 已结算推理行的折叠摘要（对标原生 ReasoningRow.tsx:63-66）：
 * 取**首行**并去掉 `**` 标记；运行中取最后一段已完成段的首行。空结果 → 不显示摘要。
 */
fun reasoningFirstLine(text: String?): String {
    if (text.isNullOrBlank()) return ""
    val line = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    return line.replace("**", "").trim()
}

fun reasoningTailDetail(reasoningTail: String?): String {
    if (reasoningTail.isNullOrBlank()) return ""
    val paragraphs = reasoningTail.split(Regex("\\r?\\n[\\t ]*\\r?\\n"))
    for (i in paragraphs.indices.reversed()) {
        val d = normalizeProcessDetail(paragraphs[i].replace("**", ""))
        if (d.isNotEmpty()) return d
    }
    return ""
}

/** 流式活动行（LiveProcessRail）的展示模型。 */
data class LiveProcess(
    val activity: ProcessActivity,
    val label: String,
    val detail: String,
) {
    /** 「正在xxx · detail」整行标题。 */
    val title: String get() = if (detail.isEmpty()) label else "$label · $detail"
}

/** 活动行推导：有运行工具 → 工具类别 + arguments detail；无 → 思考 + reasoning 尾段 detail。 */
fun liveProcessOf(runningToolName: String?, argsSoFar: String?, reasoningTail: String?): LiveProcess {
    val name = runningToolName?.takeIf { it.isNotBlank() }
    val activity = if (name != null) processActivityOf(name) else ProcessActivity.Thinking
    val detail = if (name != null) liveToolDetail(argsSoFar) else reasoningTailDetail(reasoningTail)
    return LiveProcess(activity = activity, label = processRunningLabel(activity), detail = detail)
}

/**
 * B3 done-title（对标 chat/step-process.ts processTitle + locale done 表）：
 * 类别按次数降序（并列保持首现顺序）取 top-3。单句直取；两句「并」连接（双方都带
 * 「已」前缀时第二句去前缀）；三句以上「，」连接，类别超过三类追加「等」。
 */
/**
 * 工具行标题（逐条对照原生 `tool.title.*`，dsh-client-ui-conversation/src/client/locales.ts:332-352）。
 *
 * 这是组内成员行、以及组外工具行显示的**主标题**；活动摘要（[processDoneTitle]，
 * 「已读取文件并执行了命令」）只用于组头。两者不是同一套词表——此前成员行误用了
 * done 词（「执行了命令」），与原生「运行命令」不符。
 */
fun toolTitle(name: String): String = when (name) {
    "bash", "pwsh" -> "运行命令"
    "read" -> "读取"
    "readImage" -> "读取图片"
    "write" -> "写入"
    "edit", "applyPatch" -> "编辑"
    "search" -> "搜索"
    "grep" -> "搜索文件内容"
    "glob" -> "查找文件"
    "webSearch" -> "网页搜索"
    "webFetch" -> "网页获取"
    "code" -> "代码"
    "createGoal" -> "创建目标"
    "getGoal" -> "查看目标"
    "updateGoal" -> "更新目标"
    "createSchedule" -> "创建自动化任务"
    "listSchedules" -> "查看自动化任务"
    "viewSchedule" -> "查看自动化任务详情"
    "editSchedule" -> "编辑自动化任务"
    "deleteSchedule" -> "删除自动化任务"
    "updateSchedule" -> "修改自动化任务"
    else -> "工具调用" // tool.title.generic
}

fun processDoneTitle(toolNames: List<String>): String {
    val counts = LinkedHashMap<ProcessActivity, Int>()
    for (n in toolNames) {
        val k = processActivityOf(n)
        counts[k] = (counts[k] ?: 0) + 1
    }
    val ranked = counts.entries.sortedByDescending { it.value }
    if (ranked.isEmpty()) return "已完成"
    val labels = ranked.take(3).map { processDoneLabel(it.key) }
    if (labels.size == 1) return labels[0]
    if (labels.size == 2) {
        val first = labels[0]
        val second = labels[1]
        val shared = "已"
        val tail = if (first.startsWith(shared) && second.startsWith(shared)) second.removePrefix(shared) else second
        return "${first}并${tail}"
    }
    val title = labels.joinToString("，")
    return if (ranked.size > 3) "${title}等" else title
}

/**
 * 回合过程折叠行标题（对标原生 `TurnProcessNodeView` + locale.ts:70-72）：
 * aborted/interrupted→「已停止」(message.stopped)；error→「处理失败」(message.turnProcess.failed)；
 * 否则「已完成」(worked)，用时≥1s 追加「，用时 X秒」(took + duration.compactSeconds)。
 * 注意原生这一行**不带**活动摘要——摘要是展开后的组头（见 [processDoneTitle]）。
 */
fun processGroupTitle(toolNames: List<String>, reason: String?, durationMs: Long?): String {
    val stopped = reason == "aborted" || reason == "interrupted"
    if (stopped) return "已停止"
    if (reason == "error") return "处理失败"
    // 原生 TurnProcessNodeView 的标签只有「已完成 / 已完成，用时 X秒」两种（locale.ts:70-71
    // message.turnProcess.worked / took）——活动摘要（「已读取文件并执行了命令」）是**组头**，
    // 展开后才出现，不能塞进折叠行。此前把两者拼成一句「已读取文件并执行了命令，用时 4秒」，
    // 折叠行因此变长、与原生观感不符。
    val seconds = durationMs?.let { it / 1000 } ?: 0L
    return if (seconds >= 1) "已完成，用时 ${seconds}秒" else "已完成"
}

/**
 * B5 trigger 文案（对标 chat/turn-trigger.ts + locale.ts:54-70）。
 * 返回 null 表示该 kind 不渲染（调用方自行过滤注入类 kind 与 retry 空 content）。
 * 子智能体 reason 映射按任务口径：completed/aborted/error/max-tokens/refusal，
 * 其余/缺失 → 「子任务状态更新」（kind=subagent-settled 为原生 wire 形态，同样受理）。
 */
fun triggerLabel(kind: String, reason: String?): String? = when (kind) {
    "goal" -> "继续执行目标"
    "schedule" -> "自动化任务"
    "agent-message" -> "收到任务消息"
    "team-message" -> "收到团队消息"
    "job" -> "后台任务状态更新"
    "subagent", "subagent-settled" -> when (reason) {
        "completed" -> "子智能体已完成任务"
        "aborted" -> "子智能体任务已停止"
        "error" -> "子智能体执行失败"
        "max-tokens" -> "子智能体已达 token 上限"
        "refusal" -> "子智能体拒绝执行"
        else -> "子任务状态更新"
    }
    "retry" -> "收到执行请求"
    else -> null
}

/** 用量视图（中频；UsageBar/StatsDock 收集）。 */
@Immutable
data class UsageView(
    val usage: cloud.chii.dshmobile.model.Usage? = null,
    val used: Long? = null,
    val window: Long? = null,
)

/**
 * 会话统计视图（StatsDock 活动胶囊数据源；对标 dsh-client-ui-chat StatsPills.tsx WindowStats
 * 的事件折叠降级子集，纯事件时间、无壁钟）：
 *  - [turns]：turn/start 去重轮数；[steps]：assistant/message 步数；
 *  - [llmMs]：每步 assistant/message 时间 − 对应 turn/start 时间之和（任一缺时间则跳过该步）；
 *  - [toolMs]：tool/call → tool/result 配对时间差之和（任一缺时间则跳过该对）；
 *  - [decodeTokens]：每步 usage.outputTokens 之和（输出速度的近似分子；事件流无 delta
 *    时间戳 → ttft 恒 0 不建模、decodeMs 以 llmMs 近似，速度在 UI 层换算）。
 */
@Immutable
data class SessionStatsView(
    val turns: Int,
    val steps: Int,
    val llmMs: Long,
    val toolMs: Long,
    val decodeTokens: Long,
    val ttftMs: Long = 0,
    val ttftSteps: Int = 0,
    val decodeMs: Long = 0,
)

/**
 * 上下文构成投影（对标 dsh-client-ui-conversation ContextMeter.tsx 的 contextBreakdown：
 * 系统提示词 / 工具定义 / 对话消息三段 tokens）。VM 侧拿不到投影时传 null（面板只显示
 * 条与总数，三段行列表隐藏）。
 */
@Immutable
data class ContextBreakdownView(val systemTokens: Long, val toolsTokens: Long, val messageTokens: Long)

/** 连接状态机（§8.1）：Idle → Connecting → Live → Reconnecting → Live / Offline。 */
enum class ConnState { Idle, Connecting, Live, Reconnecting, Offline }

/**
 * 历史向上分页状态（§8.3）：
 * Idle=未拉取 / Loading=拉取中 / Done=本页完成且还有更早 / Exhausted=已到会话开头。
 */
@Immutable
enum class OlderState { Idle, Loading, Done, Exhausted }

/**
 * 模型目录加载状态（§14.3）：加载中/失败有独立 strip（失败带 Retry）。
 * Idle=未拉取 / Loading=拉取中 / Ready=目录可用 / Error=拉取失败。
 */
@Immutable
enum class CatalogState { Idle, Loading, Ready, Error }

/** 错误分型（§8.5）：禁止把 exception.message 直接甩给用户。 */
enum class ErrKind { Unauthorized, Offline, RateLimited, Server, Protocol, Unknown }

data class AppError(val kind: ErrKind, val message: String) {
    /** 用户可见文案（分型动作见计划 §8.5）。 */
    val userMessage: String
        get() = when (kind) {
            ErrKind.Unauthorized -> "登录已失效，请重新配对"
            ErrKind.Offline -> "网络不可用，恢复后自动重连"
            ErrKind.RateLimited -> "请求过快，稍后自动重试"
            ErrKind.Server -> "服务端错误：$message"
            ErrKind.Protocol -> "协议不兼容：$message"
            ErrKind.Unknown -> message.ifBlank { "未知错误" }
        }
}

/** —— 待交互（审批/追问）预留层（计划 §14.7：必须放在会话之外的全局）—— */

@Immutable
data class PendingInteraction(
    val eventId: String,
    val kind: String, // approval/request | user-questions/request | …
    val agentId: String?,
    val payload: JsonObject?,
    /**
     * 归属会话 id（A7：会话行"等待审批/等待回答"徽标按会话归位）。
     * 任务 0.2：$events waterfall 帧顶层的 agentId 就是会话 id（原生 dsh-agent
     * src/types.ts:18 `Agent.id: SessionId`），upsert 处直接采用，无启发式回退。
     */
    val sessionId: String? = null,
)

// T3.2：原 object InteractionCenter 全局单例已删除——待交互队列改为实例化归属
// （InteractionStore 持有自己的 pending MutableStateFlow，T3.2 搬移；语义不变）。
