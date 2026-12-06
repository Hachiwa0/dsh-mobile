package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.NodeKeys

/**
 * 任务 1.3（审计方案 §5 阶段 1.3）：补 reducer 事件分支 —— 本文件收拢所有新增的
 * transcript 记录型事件处理，以 [SessionReducer] 的扩展函数实现（reducer 类体已超
 * 600 行红线，新分支拆到这里；`_items`/`selection`/`modelLabel` 已 internal 化，见
 * SessionReducer.kt 对应注释）。
 *
 * wire 结构依据（原生源码，均为 dsh-session SessionEventMap 的插件扩展）：
 *  - plan/mode            dsh-plan-mode/src/index.ts:53   { active: boolean }
 *  - todo/write           dsh-tool-todo/src/types.ts:33   { todos: [{content, status}] } 整表快照
 *  - goal/change          dsh-goal/src/domain.ts:55-80    { version, operation, goal:{objective,…} } | { operation:'clear', cleared,… }
 *  - system/message       dsh-session/src/types.ts:338    { turn, step, message:{content:[…]} }
 *  - developer/message    dsh-session/src/types.ts:317    { turn, step, message:{content:[…]}, headerSeq? }
 *  - model/selection      dsh-agent/src/model-selection.ts { provider, model, reasoningEffort? }
 *  - permission/preset    dsh-permission-presets/src/index.ts:53 { preset: string }
 *  - approval/asked       dsh-user-approval/src/types.ts:44 { id, toolName, callId?, reason? }
 *  - approval/decided     dsh-user-approval/src/types.ts:55 { id, outcome: allowed-once|rejected|cancelled|unavailable }
 *  - assistant/attempt    dsh-session/src/types.ts:363    { turn, step, stream:[…] }（无产出尝试）
 *  - llm/retry            dsh-llm-retry/src/types.ts:16   { retryId, turn, step, provider, mode, retry, maxRetries, delayMs, failure }
 *  - image/offload        dsh-compaction-image-offload/src/projection.ts:25 { targets: […] }
 *  - job/registered       dsh-jobs/src/types.ts:59        { jobId, owner, kind, label, startedAt, toolCall? }
 *  - job/settled          dsh-jobs/src/types.ts:64        同上 + { finishedAt, status, cause, producerReported, detail? }
 *  - schedule/change      dsh-schedule/src/types.ts:232   { version:1, operation: create|delete|dispatch, schedule?/id? }
 *  - subagent/catalog     dsh-subagent/src/catalog.ts:32  { childId, childCreatedAt, version, mode, name?, label? }
 *
 * 展示原则（本卡边界）：全部只做 transcript 记录行（小行/单卡），正式交互卡
 * （审批 sheet、计划评审、todo 面板、goal 编辑条）归阶段 2/3。
 */

/** 原位替换同 key 项；不存在则追加（todo 卡与 job 结算的「同 key 覆盖」语义）。 */
internal fun SessionReducer.upsert(item: ChatItem) {
    val i = _items.indexOfFirst { it.key == item.key }
    if (i >= 0) _items = _items.set(i, item) else _items = _items.add(item)
}

/** 从 message.content 内容块数组抽取 type=text 文本（换行拼接）。 */
internal fun textOfContent(d: kotlinx.serialization.json.JsonObject?): String? =
    (d?.get("message")?.obj() ?: d)?.get("content")?.let { c ->
        (c as? kotlinx.serialization.json.JsonArray).orEmpty()
            .filterIsInstance<kotlinx.serialization.json.JsonObject>()
            .filter { it.str("type") == "text" }
            .joinToString("\n") { it.str("text").orEmpty() }
            .ifBlank { null }
    }

// ---- plan/mode：计划模式开关小行 ----
internal fun SessionReducer.onPlanMode(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val active = d?.bool("active") ?: return ApplyResult.NONE
    _items = _items.add(ChatItem.PlanModeRow(key = "pm$seq", active = active))
    return ApplyResult.IMMEDIATE
}

// ---- todo/write：整表快照 → 单卡，同 key 覆盖（最新状态单卡） ----
internal fun SessionReducer.onTodoWrite(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    // key 固定 "todo"，不随 seq 变化（同 key 覆盖 = 最新状态单卡）
    val arr = (d?.get("todos") as? kotlinx.serialization.json.JsonArray).orEmpty()
    val todos = arr.mapNotNull { e ->
        (e as? kotlinx.serialization.json.JsonObject)?.let {
            ChatItem.TodoEntry(
                content = it.str("content") ?: return@mapNotNull null,
                status = it.str("status") ?: "pending",
            )
        }
    }
    if (todos.isEmpty()) return ApplyResult.NONE
    upsert(ChatItem.TodoCard(key = "todo", todos = todos))
    return ApplyResult.IMMEDIATE
}

// ---- goal/change：目标文本变更小行 ----
internal fun SessionReducer.onGoalChange(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val op = d?.str("operation") ?: return ApplyResult.NONE
    val objective = d["goal"].obj()?.str("objective") // clear 无 goal，只有 cleared 引用
    _items = _items.add(ChatItem.GoalRow(key = "gl$seq", operation = op, objective = objective))
    return ApplyResult.IMMEDIATE
}

// ---- system/message、developer/message：复用 System 行（kind 区分由 key 前缀承担）----
// 系统/开发者消息多为整段 prompt 回显，手机端截断到 160 字符（完整文本对 transcript 无意义，
// 原生 system-prompt 节点也是折叠形态）。
internal fun SessionReducer.onSystemLikeMessage(
    seq: Long,
    d: kotlinx.serialization.json.JsonObject?,
    keyPrefix: String,
): ApplyResult {
    val text = textOfContent(d) ?: return ApplyResult.NONE
    _items = _items.add(ChatItem.System(key = "$keyPrefix$seq", text = text.take(160)))
    return ApplyResult.IMMEDIATE
}

// ---- model/selection：小行 + meta 同步（与 selectModel 本地生效同一口径）----
internal fun SessionReducer.onModelSelection(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val model = d?.str("model") ?: return ApplyResult.NONE
    val provider = d.str("provider") ?: ""
    selection = ModelSel(provider, model, d.str("reasoningEffort"))
    modelLabel = model
    _items = _items.add(ChatItem.NoteRow(
        key = "ms$seq",
        nodeKind = NodeKeys.MODEL_SELECTION,
        text = "模型切换为 $model",
    ))
    return ApplyResult.IMMEDIATE
}

// ---- permission/preset：权限预设小行 ----
internal fun SessionReducer.onPermissionPreset(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val preset = d?.str("preset") ?: return ApplyResult.NONE
    _items = _items.add(ChatItem.NoteRow(
        key = "pp$seq", nodeKind = NodeKeys.PERMISSION_PRESET, text = "权限预设切换为 $preset",
    ))
    return ApplyResult.IMMEDIATE
}

// ---- approval/asked|decided：审批记录行（正式审批交互卡归阶段 3）----
internal fun SessionReducer.onApprovalAsked(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val id = d?.str("id") ?: return ApplyResult.NONE
    val tool = d.str("toolName") ?: "tool"
    val reason = d.str("reason")
    val text = buildString {
        append("审批请求：$tool")
        reason?.let { append("（$it）") }
    }
    _items = _items.add(ChatItem.NoteRow(key = "ap$id", nodeKind = NodeKeys.APPROVAL, text = text))
    return ApplyResult.IMMEDIATE
}

internal fun SessionReducer.onApprovalDecided(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val id = d?.str("id") ?: return ApplyResult.NONE
    // 同 key 原位结算 asked 行（asked 缺失时不落孤行）
    val i = _items.indexOfFirst { it is ChatItem.NoteRow && it.key == "ap$id" && it.nodeKind == NodeKeys.APPROVAL }
    if (i < 0) return ApplyResult.NONE
    val outcome = when (d.str("outcome")) {
        "allowed-once" -> "已允许（一次）"
        "rejected" -> "已拒绝"
        "cancelled" -> "已取消"
        "unavailable" -> "无应答（fail-closed）"
        else -> "已决定：${d.str("outcome")}"
    }
    val row = _items[i] as ChatItem.NoteRow
    _items = _items.set(i, row.copy(text = "${row.text} → $outcome"))
    return ApplyResult.IMMEDIATE
}

// ---- assistant/attempt、llm/retry：重试小行（对标原生 model-retry 节点）----
internal fun SessionReducer.onAssistantAttempt(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val step = d?.long("step")
    val label = step?.let { "重试中（第 $it 步尝试未产出消息）" } ?: "重试中（一次未产出消息的模型尝试）"
    _items = _items.add(ChatItem.NoteRow(key = "ma$seq", nodeKind = NodeKeys.MODEL_RETRY, text = label))
    return ApplyResult.IMMEDIATE
}

internal fun SessionReducer.onLlmRetry(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val retry = d?.long("retry")
    val max = d?.long("maxRetries")
    val delay = d?.long("delayMs")
    val n = retry?.let { r -> max?.let { "第 $r/$it 次" } ?: "第 $r 次" } ?: ""
    val label = "重试中（$n${delay?.let { "，${it}ms 后" } ?: ""}）"
    _items = _items.add(ChatItem.NoteRow(key = "lr$seq", nodeKind = NodeKeys.MODEL_RETRY, text = label))
    return ApplyResult.IMMEDIATE
}

// ---- image/offload：图片转存小行 ----
internal fun SessionReducer.onImageOffload(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val targets = (d?.get("targets") as? kotlinx.serialization.json.JsonArray)?.size ?: return ApplyResult.NONE
    val label = if (targets > 1) "图片已转存（$targets 张不再随请求发送）" else "图片已转存"
    _items = _items.add(ChatItem.NoteRow(key = "io$seq", nodeKind = NodeKeys.IMAGE_OFFLOAD, text = label))
    return ApplyResult.IMMEDIATE
}

// ---- job/registered|settled：后台任务台账（settled 同 key 原位结算）----
internal fun SessionReducer.onJobRegistered(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val jobId = d?.str("jobId") ?: return ApplyResult.NONE
    val label = d.str("label") ?: d.str("kind") ?: "后台任务"
    val kind = d.str("kind")
    val text = listOfNotNull("后台任务：$label", kind?.let { "[$it]" }).joinToString(" ")
    upsert(ChatItem.NoteRow(key = "job$jobId", nodeKind = NodeKeys.JOB, text = text))
    return ApplyResult.IMMEDIATE
}

internal fun SessionReducer.onJobSettled(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val jobId = d?.str("jobId") ?: return ApplyResult.NONE
    val i = _items.indexOfFirst { it is ChatItem.NoteRow && it.key == "job$jobId" }
    if (i < 0) return ApplyResult.NONE // registered 缺失（异常流/旧日志）不落孤行
    val row = _items[i] as ChatItem.NoteRow
    val ok = d.str("status") == "completed"
    val detail = d.str("detail")
    val text = buildString {
        append(row.text.substringBefore(" → "))
        append(if (ok) " → 已完成" else " → ${d.str("status") ?: "已结束"}")
        detail?.let { append("（$it）") }
    }
    _items = _items.set(i, row.copy(text = text))
    return ApplyResult.IMMEDIATE
}

// ---- schedule/change：定时任务变更小行 ----
internal fun SessionReducer.onScheduleChange(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val op = d?.str("operation") ?: return ApplyResult.NONE
    val label = when (op) {
        "create" -> "定时任务已创建"
        "delete" -> "定时任务已删除"
        "dispatch" -> "定时任务已触发"
        else -> "定时任务变更：$op"
    }
    _items = _items.add(ChatItem.NoteRow(key = "sc$seq", nodeKind = NodeKeys.SCHEDULE, text = label))
    return ApplyResult.IMMEDIATE
}

// ---- subagent/catalog：子智能体目录登记小行（详情面板归阶段 4.6）----
internal fun SessionReducer.onSubagentCatalog(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val childId = d?.str("childId") ?: return ApplyResult.NONE
    val name = d.str("name")
    val mode = d.str("mode")
    val label = listOfNotNull(
        "子智能体登记",
        name?.let { "：$it" },
        mode?.let { "（$it）" },
    ).joinToString("")
    upsert(ChatItem.NoteRow(key = "sub$childId", nodeKind = NodeKeys.SUBAGENT_CATALOG, text = label))
    return ApplyResult.IMMEDIATE
}
