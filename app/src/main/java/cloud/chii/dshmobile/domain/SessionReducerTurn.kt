package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.toolItems
import kotlinx.collections.immutable.mutate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// 任务 1.5（审计方案 §5 阶段 1.5）：turn 归属/折叠相关逻辑外迁 —— 以 [SessionReducer]
// 的扩展函数实现（做法同 SessionReducerEvents.kt / SessionReducerStream.kt）。
// 覆盖：普通用户消息（含 steering 判定）、compact-checkpoint 与 summary 配对回填（B4/卡2）、
// trigger 行（B5）、turn/end 的 reason 解析与回合折叠 ProcessGroup（B3）。
// 代码体自 SessionReducer.kt 原样搬移，行为不变。

// B5 维持丢弃的注入类 source.kind（差异清单 §0：良性注入不渲染 trigger 行）。
private val droppedSourceKinds = setOf("runtime-context", "skill-catalog", "time-context")

// 普通用户消息（source.kind=user）：气泡 + 图片 + 乐观项对账（原 user/message 分支，行为不变）。
internal fun SessionReducer.onUserMessage(seq: Long, d: JsonObject): ApplyResult {
    val text = (d["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .filter { it.str("type") == "text" }
        .joinToString("") { it.str("text").orEmpty() }
    // fix（图片被丢）：user/message 的图片引用同样生成独立 AttachmentImage（key=img<seq>-<i>）
    val images = parseImageAttachments(d, seq)
    if (text.isEmpty() && images.isEmpty()) return ApplyResult.NONE // 纯图无文本不再整条丢弃
    // 任务 1.3：turn 进行中且本回合已有用户消息 → 本次是插话（SteeringRow，同 key 前缀）
    val steering = running && turnUserSeen
    if (text.isNotEmpty()) {
        // A3：从 content 文本解析 @ 引用（文件/目录/会话），渲染层据此出 chip（wire 不变）
        val refs = parseUserRefs(text).map { it.ref }
        _items = _items.add(
            if (steering) ChatItem.SteeringRow(key = "u$seq", text = text)
            else ChatItem.User(key = "u$seq", text = text, refs = refs),
        )
    }
    turnUserSeen = true
    // §8.2：follow 流确认同文本 → 移除乐观项（快照 records 与实时事件都经过这里）
    markCommitted(text)
    images.forEach { _items = _items.add(it) }
    return ApplyResult.IMMEDIATE
}

// B4 压缩检查点：user/message 且 source.kind=compact-checkpoint —— 不是普通用户消息，
// 不得渲染成用户气泡（现状 bug）；与前面最近的 compaction/summary 按 compactionId 配对，
// 配对成功落计数版 CompactionMarker，否则落「上下文已压缩」无计数版。
internal fun SessionReducer.onCompactionCheckpoint(seq: Long, d: JsonObject): ApplyResult {
    val compactionId = d.str("compactionId") ?: d["source"].obj()?.str("compactionId") ?: ""
    val pending = pendingCompactions.remove(compactionId)
    _items = _items.add(ChatItem.CompactionMarker(
        key = "cp$seq",
        compactionId = compactionId,
        itemCount = pending?.itemCount,
        tokenCount = pending?.tokenCount,
        summaryText = pending?.summaryText,
    ))
    // 卡2：checkpoint 先到（summary 未配对）→ 登记「待 summary 的 marker」，summary 到达时回填
    if (pending == null) markersAwaitingSummary[compactionId] = seq
    return ApplyResult.IMMEDIATE
}

// 卡2 回填：compactionId 存在未配对 marker（markersAwaitingSummary 登记）→ 在 _items 里
// 原位补计数/tokens/摘要并摘除登记；无登记或 marker 已不在（快照重置）返回 false。
internal fun SessionReducer.backfillMarker(compactionId: String, pc: PendingCompaction): Boolean {
    val awaitingSeq = markersAwaitingSummary.remove(compactionId) ?: return false
    val i = _items.indexOfFirst { it is ChatItem.CompactionMarker && it.key == "cp$awaitingSeq" }
    if (i < 0) return false
    val m = _items[i] as ChatItem.CompactionMarker
    _items = _items.set(i, m.copy(
        itemCount = pc.itemCount, tokenCount = pc.tokenCount, summaryText = pc.summaryText,
    ))
    return true
}

// B5 trigger 行（对标 chat/turn-trigger.ts）：非用户、非检查点的 user/message ——
// 注入类 kind（runtime-context/skill-catalog/time-context）与映射表外的 kind 维持丢弃；
// retry 且 content 空 → 不显示；其余按 kind 映射小行灰字。
internal fun SessionReducer.onTriggerMessage(seq: Long, d: JsonObject, sourceKind: String?, timeMs: Long?): ApplyResult {
    if (sourceKind == null || sourceKind in droppedSourceKinds) return ApplyResult.NONE
    val source = d["source"].obj()
    val reason = source?.str("stopReason") ?: source?.str("reason")
    val label = triggerLabel(sourceKind, reason) ?: return ApplyResult.NONE
    if (sourceKind == "retry") {
        // retry 且 content 空 → 不显示（对标 turn-trigger.ts:46 continuation compact 行）
        val text = (d["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .filter { it.str("type") == "text" }
            .joinToString("") { it.str("text").orEmpty() }
        if (text.isEmpty() && parseImageAttachments(d, seq).isEmpty()) return ApplyResult.NONE
    }
    val body = parseContentBlocks(d).filterIsInstance<ContentBlock.Text>().joinToString("\n\n") { it.text }
    _items = _items.add(ChatItem.TriggerRow("tr$seq", label, sourceKind, reason, timeMs, body))
    return ApplyResult.IMMEDIATE
}

// turn/end 的 reason：兼容字符串与 {kind} 对象两种形态（原生 turn.end.data.reason.kind）。
internal fun endReason(d: JsonObject?): String? {
    if (d == null) return null
    val r = d["reason"] ?: return null
    return when (r) {
        is JsonPrimitive -> r.contentOrNull
        is JsonObject -> r.str("kind")
        else -> null
    }
}

// B3 回合折叠：把该回合（tool/call data.turn 相同值）的工具行从 items 中收起，在首个
// 工具行原位落一个 ProcessGroup（Immediate 级结构事件）；行间非工具项（助手消息等）不动。
// 卡4（p92-steps）扩展两处：
//  1) ui_step_reply_filter 接线（对标原生 foldedReplies，ChatNodeSeat.tsx:73 keepReplies）——
//     All：助手回复全部留在组外（原生 all，安卓既有行为，replies 恒空）；
//     FinalOnly：本回合非最终助手回复折进组 replies（展开可见，最终回复留在组外）；
//     Summary：全部助手回复折进组且组不可展开（只有 done-title 行）。
//  2) ui_step_collapse=Manual：autoExpand=true（保留展开，组头即手动折叠按钮）。
// @return 是否发生了折叠（无可折叠行返回 false）。
internal fun SessionReducer.foldTurn(turnNo: Long, reason: String?, durationMs: Long?): Boolean {
    val idxs = _items.withIndex()
        .filter { (it.value as? ChatItem.ToolResult)?.turn == turnNo }
        .map { it.index }
    // 卡4：Immediate 档步进折叠后回合末重折时工具行已不在面上——沿用既有组的行，
    // 让 replyFilter 的回复搬移在回合末仍能生效（否则 FinalOnly/Summary 会漏折回复）。
    val existing = _items.firstOrNull { it is ChatItem.ProcessGroup && it.turn == turnNo }
        as? ChatItem.ProcessGroup
    // 卡4：按 replyFilter 决定要折进组的助手回复（按登记 seq 顺序；最后一条视为最终回复）
    val seqs = assistantSeqsByTurn[turnNo].orEmpty()
    val replyItems = seqs.mapNotNull { s ->
        _items.firstOrNull { it is ChatItem.Assistant && it.key == "a$s" } as? ChatItem.Assistant
    }
    // 推理进组（对标 process-groups.ts:157-158「One Node, two rows: reasoning joins the
    // step run」）：本回合所有助手行的推理块都是组成员，回复段留在组外。不这么做时，
    // 简洁档把推理块留在回复上方——就是「简洁模式还有推理」的漏点。
    //
    // 组成员按**原始行序**合并（工具行与推理行交错），不能分成两个列表——
    // 原生 members 就是步骤串本身，按类型分桶会把推理全排到工具前面。
    val reasoningCount = replyItems.sumOf { item ->
        item.blocks.count { it is ContentBlock.Reasoning && it.text.isNotBlank() }
    }
    if (idxs.isEmpty() && existing == null && reasoningCount == 0) return false
    val folded = existing?.toolItems().orEmpty() + idxs.map { _items[it] as ChatItem.ToolResult }
    // 成员顺序：把工具行下标与助手行下标并起来排序，逐个转成成员
    val assistantIdxByKey = replyItems.associateBy { it.key }.let { byKey ->
        _items.withIndex().filter { (_, it) -> byKey.containsKey(it.key) }.associate { (i, it) -> it.key to i }
    }
    val memberSlots = (idxs.map { it to Unit } + assistantIdxByKey.values.map { it to Unit })
        .sortedBy { it.first }
        .map { it.first }
    // 步进折叠（Immediate 档）后回合末会再折一次：此时工具行已不在 _items 里，
    // 成员要从既有组原样沿用，否则重折一次就把成员清空（golden「立即档每步完成即收进组」抓到的就是这个）。
    // Re-folding an immediate group must not count the reasoning still visible in assistant rows twice.
    val alreadyFoldedReasoning = existing?.members.orEmpty()
        .filterIsInstance<ChatItem.ProcessMember.Reasoning>().map { it.text }.toMutableList()
    val runs = buildList {
        addAll(existing?.runs.orEmpty())
        var current = mutableListOf<ChatItem.ProcessMember>()
        var afterReplyKey: String? = replyItems.lastOrNull { row ->
            val index = _items.indexOfFirst { it.key == row.key }
            index >= 0 && index < (memberSlots.firstOrNull() ?: -1)
        }?.key
        for (slot in memberSlots) {
            when (val row = _items[slot]) {
                is ChatItem.ToolResult -> current.add(ChatItem.ProcessMember.Tool(row))
                is ChatItem.Assistant -> {
                    row.blocks.filterIsInstance<ContentBlock.Reasoning>()
                        .filter { it.text.isNotBlank() }
                        .forEach { if (!alreadyFoldedReasoning.remove(it.text)) current.add(ChatItem.ProcessMember.Reasoning(it.text)) }
                    if (row.blocks.any { it is ContentBlock.Text && it.text.isNotBlank() }) {
                        if (current.isNotEmpty()) add(ChatItem.ProcessRun(current.toList(), afterReplyKey))
                        current = mutableListOf()
                        afterReplyKey = row.key
                    }
                }
                else -> Unit
            }
        }
        if (current.isNotEmpty()) add(ChatItem.ProcessRun(current.toList(), afterReplyKey))
    }
    val members = existing?.members.orEmpty() + runs.drop(existing?.runs?.size ?: 0).flatMap { it.members }
    val toFold = when (replyFilter) {
        ReplyFilterMode.All -> emptyList()
        ReplyFilterMode.FinalOnly -> replyItems.dropLast(1) // 最终回复（最后一条）留在组外
        ReplyFilterMode.Summary -> replyItems // 仅摘要：最终回复也折进组
    }
    val group = ChatItem.ProcessGroup(
        key = "pg$turnNo",
        turn = turnNo,
        title = processGroupTitle(folded.map { it.name }, reason, durationMs),
        durationMs = durationMs,
        replies = toFold,
        // Manual 档回合末折叠保留展开（组头=手动折叠按钮）；Immediate 档步进折叠收组；
        // 反馈修复卡 3：foldCompletedTurns=true（简洁/标准/详细档）时已完成回合强制收起
        // ——成员行整体隐藏，Manual 的「保留展开」让位（原生 presentation-policy 口径）。
        // aborted/interrupted/error 回合维持默认展开（对标 ChatGroupSeat alwaysOpen）。
        autoExpand = (reason == "aborted" || reason == "interrupted" || reason == "error") ||
            (reason != null && collapseMode == CollapseMode.Manual && !foldCompletedTurns),
        expandable = replyFilter != ReplyFilterMode.Summary,
        members = members,
        runs = runs,
        closed = true,
        // 回合级控制行（原生 turn-process）：标题是「已完成，用时 X秒」，
        // 与运行段组头（活动摘要）不是同一个东西
        control = true,
    )
    _items = _items.mutate { list ->
        // 审查修复 D-m14（防御）：回合号理论上单调，但若重放/异常路径导致同 key 组
        // 已存在，LazyColumn duplicate-key 会直接崩——先摘旧组再插新组
        val oldIdx = list.indexOfFirst { it is ChatItem.ProcessGroup && it.key == group.key }
        if (oldIdx >= 0) list.removeAt(oldIdx)
        // Indices collected above refer to the pre-removal list; removing an existing group
        // shifts later tool indices during immediate-mode re-folding. Resolve by stable keys.
        for (tool in idxs.map { _items[it] as ChatItem.ToolResult }) {
            val index = list.indexOfFirst { it.key == tool.key }
            if (index >= 0) list.removeAt(index)
        }
        // 卡4：折进组的助手回复同样从原位摘除（按 key，倒序安全）
        for (r in toFold.asReversed()) {
            val ri = list.indexOfFirst { it.key == r.key }
            if (ri >= 0) list.removeAt(ri)
        }
        // 插入位：回合首个工具行原位；步进重折（idxs 空）沿用旧组原位 oldIdx；
        // 纯推理回合（无工具行、无旧组）插到本回合第一条助手行之前——
        // 对标原生 turn-process 行的 anchorSeq = controlAnchorSeq - 0.1
        // （turn-process.ts:337）：过程证据起点之前、回复行之前。
        val insertAt = when {
            idxs.isNotEmpty() -> idxs.first()
            oldIdx >= 0 -> oldIdx
            else -> seqs.firstNotNullOfOrNull { s -> list.indexOfFirst { it.key == "a$s" }.takeIf { it >= 0 } }
                ?: list.size
        }
        list.add(insertAt.coerceIn(0, list.size), group)
    }
    return true
}
