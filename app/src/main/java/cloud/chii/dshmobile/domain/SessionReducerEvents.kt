package cloud.chii.dshmobile.domain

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
 * 展示原则（A8 决策后更新，登记 docs/COVERAGE.md「自造节点决策」）：
 *  - 甲（删除）：model/selection、permission/preset 只同步 meta/静默；image/offload 改
 *    transientNotice（一次性提示）；plan/mode、todo/write 分支已删（store 层投影承载）；
 *  - 乙（降噪保留）：approval、goal 照旧落行，连续同类由 ChatNodeFolder 折叠；
 *  - A2 实卡：model-retry（同 turn 聚合）、job、schedule、subagent-catalog 专用 payload。
 */

/** 原位替换同 key 项；不存在则追加（todo 卡与 job 结算的「同 key 覆盖」语义）。 */
private fun SessionReducer.upsert(item: ChatItem) {
    val i = _items.indexOfFirst { it.key == item.key }
    if (i >= 0) _items = _items.set(i, item) else _items = _items.add(item)
}

/** 从 message.content 内容块数组抽取 type=text 文本（换行拼接）。 */
private fun textOfContent(d: kotlinx.serialization.json.JsonObject?): String? =
    (d?.get("message")?.obj() ?: d)?.get("content")?.let { c ->
        (c as? kotlinx.serialization.json.JsonArray).orEmpty()
            .filterIsInstance<kotlinx.serialization.json.JsonObject>()
            .filter { it.str("type") == "text" }
            .joinToString("\n") { it.str("text").orEmpty() }
            .ifBlank { null }
    }

// ---- A8 决策（登记 docs/COVERAGE.md「自造节点决策」）后的分支形态 ----
//  - plan/mode / todo/write 分支已删除（丙：迁移）——transcript 不落行，事件由 store 层
//    独立投影（PlanModeProjection → composer chip；GoalTodoProjection → TodoDock），
//    todo/write 工具行照旧由 toolviews/TodoToolView 承载；
//  - model/selection / permission/preset（甲：删除）：用户自主动作不回显；
//  - image/offload（甲：删除 transcript 行，改一次性 notice）；
//  - approval / goal（乙：降噪保留）：连续同类在 ChatNodeFolder.project 折叠；
//  - model-retry / job / schedule / subagent-catalog（A2 实卡）：专用 ChatItem payload。

// ---- model/selection：仅同步 meta（与 selectModel 本地生效同一口径），不落 transcript 行 ----
internal fun SessionReducer.onModelSelection(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val model = d?.str("model") ?: return ApplyResult.NONE
    selection = ModelSel(d.str("provider") ?: "", model, d.str("reasoningEffort"))
    modelLabel = model
    return ApplyResult.FRAME
}

// ---- permission/preset：甲（删除）——用户自主动作不回显，静默消费（防未知事件白名单误报）----
internal fun SessionReducer.onPermissionPreset(d: kotlinx.serialization.json.JsonObject?): ApplyResult =
    if (d?.str("preset") != null) ApplyResult.NONE else ApplyResult.NONE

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

// ---- approval/asked|decided：审批记录行（A8 乙：降噪保留——谁批准了什么，事后可回看；
// 连续同类行由 ChatNodeFolder.project 折叠为 ApprovalGroup，默认折叠渲染）----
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

// ---- assistant/attempt、llm/retry：A2.1 模型重试卡（同 turn 聚合，reducer 侧）----
// wire 依据（原生 dsh-llm-retry/src/types.ts:16 LlmRetryEventData）：
//  {retryId, turn, step, provider, mode, policyKey, retry, maxRetries?(normal 变体),
//   delayMs, failure: LlmFailure{message, code, status?}}；assistant/attempt 为
//  {turn, step, stream} 无产出尝试（无 failure）。原因字段以 wire failure.message
//  实际为准（两份 golden 均无 llm/retry 实抓，以原生类型表为准并在单测锁字段）。
internal fun SessionReducer.onAssistantAttempt(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val turn = d?.long("turn") ?: 0L
    appendRetryAttempt(turn, ChatItem.RetryAttempt(retry = null, maxRetries = null, delayMs = null, reason = null))
    return ApplyResult.IMMEDIATE
}

internal fun SessionReducer.onLlmRetry(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val turn = d?.long("turn") ?: 0L
    val failure = d?.get("failure").obj()
    appendRetryAttempt(turn, ChatItem.RetryAttempt(
        retry = d?.long("retry"),
        maxRetries = d?.long("maxRetries"),
        delayMs = d?.long("delayMs"),
        reason = failure?.str("message") ?: failure?.str("code"),
    ))
    return ApplyResult.IMMEDIATE
}

/** 重试链聚合（A2.1）：同 turn 尝试入表 + 「retry<turn>」单卡 upsert（折叠行由 renderer 展开）。 */
internal fun SessionReducer.appendRetryAttempt(turn: Long, attempt: ChatItem.RetryAttempt) {
    pendingRetries.getOrPut(turn) { mutableListOf() }.add(attempt)
    upsert(ChatItem.RetryCard(
        key = "retry$turn",
        turn = turn,
        attempts = pendingRetries[turn]!!.toList(),
        settled = null,
    ))
}

/** 重试链收束（A2.1）：true=消息已提交（成功）/false=回合闭合仍未成功，原位结算单卡。 */
internal fun SessionReducer.settleRetries(success: Boolean) {
    if (pendingRetries.isEmpty()) return
    for ((turn, attempts) in pendingRetries) {
        val i = _items.indexOfFirst { it is ChatItem.RetryCard && it.key == "retry$turn" }
        if (i >= 0) {
            val card = _items[i] as ChatItem.RetryCard
            _items = _items.set(i, card.copy(attempts = attempts.toList(), settled = success))
        }
    }
    pendingRetries.clear()
}

// ---- image/offload：甲（删除 transcript 行）——一次性提示经 transientNotice 桥接
// （ChatStore 收敛进 chatNotice → snackbar），知情权保留、消息流不再占行 ----
internal fun SessionReducer.onImageOffload(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val targets = (d?.get("targets") as? kotlinx.serialization.json.JsonArray)?.size ?: return ApplyResult.NONE
    transientNotice.value =
        if (targets > 1) "已转存 $targets 张图片（不再随请求发送）" else "图片已转存（不再随请求发送）"
    return ApplyResult.FRAME
}

// ---- job/registered|settled：A2.2 后台任务实卡（settled 同 key 原位结算；
// 状态/终态口径与 JobsPanel.JobLifecycle 一致）----
internal fun SessionReducer.onJobRegistered(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val jobId = d?.str("jobId") ?: return ApplyResult.NONE
    upsert(ChatItem.JobCard(
        key = "job$jobId",
        jobId = jobId,
        label = d.str("label") ?: d.str("kind") ?: "后台任务",
        kind = d.str("kind"),
        status = "running",
        startedAt = d.long("startedAt"),
        finishedAt = null,
        detail = null,
    ))
    return ApplyResult.IMMEDIATE
}

internal fun SessionReducer.onJobSettled(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val jobId = d?.str("jobId") ?: return ApplyResult.NONE
    val i = _items.indexOfFirst { it is ChatItem.JobCard && it.key == "job$jobId" }
    if (i < 0) return ApplyResult.NONE // registered 缺失（异常流/旧日志）不落孤行
    val card = _items[i] as ChatItem.JobCard
    _items = _items.set(i, card.copy(
        status = d.str("status") ?: "failed",
        finishedAt = d.long("finishedAt"),
        detail = d.str("detail"),
    ))
    return ApplyResult.IMMEDIATE
}

// ---- schedule/change：A2.4 定时任务实卡（create 携带 LegacyScheduleRecord 原样 JSON，
// renderer 经 ScheduleRules.summary/nextRunLabel 出摘要；delete/dispatch 无记录仅 op 文案）----
internal fun SessionReducer.onScheduleChange(seq: Long, d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val op = d?.str("operation") ?: return ApplyResult.NONE
    _items = _items.add(ChatItem.ScheduleCard(
        key = "sc$seq",
        operation = op,
        scheduleJson = d?.get("schedule").obj()?.toString(),
    ))
    return ApplyResult.IMMEDIATE
}

// ---- subagent/catalog：A2.3 子智能体目录实卡（reducer 侧同 key "subagents" 整表聚合，
// 同 childId 覆盖；>3 条折叠交互由 renderer 承担）----
internal fun SessionReducer.onSubagentCatalog(d: kotlinx.serialization.json.JsonObject?): ApplyResult {
    val childId = d?.str("childId") ?: return ApplyResult.NONE
    val entry = ChatItem.SubagentEntry(
        childId = childId,
        name = d.str("name"),
        label = d.str("label"),
        mode = d.str("mode"),
        childCreatedAt = d.long("childCreatedAt"),
    )
    val existing = _items.firstOrNull { it is ChatItem.SubagentCatalogCard } as ChatItem.SubagentCatalogCard?
    val children = existing?.children?.filterNot { it.childId == childId }.orEmpty() + entry
    upsert(ChatItem.SubagentCatalogCard(key = "subagents", children = children))
    return ApplyResult.IMMEDIATE
}
