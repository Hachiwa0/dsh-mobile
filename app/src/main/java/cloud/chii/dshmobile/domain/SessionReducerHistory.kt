package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

// 任务 1.5（审计方案 §5 阶段 1.5）：历史向上分页入口外迁 —— 以 [SessionReducer] 扩展函数
// 实现（公共入口不变，VM 调用点无需改动）。代码体自 SessionReducer.kt 原样搬移，行为不变。

// 历史向上分页（§8.3）：把 session/page 的 records（结构同 snapshot.records，元素为
// {type:"event",event:{…}}）插入 items 头部。独立 prepend 路径：不走 onEvent 的追加语义
// （否则破坏顺序）；沿用 seq 水位去重（只收严格早于 oldestSeq 的）；tool/result 在本页
// 头部或已有 items 命中即原位替换，避免重复 key；乐观项不动；旧消息用量已含在快照基线，
// 不重复计入（§4.4 防重复）。hasMore 以分页响应为准。
internal fun SessionReducer.addOlder(records: JsonArray, hasMore: Boolean): ApplyResult {
    var head: PersistentList<ChatItem> = persistentListOf()
    var changed = false
    var pageOldest = -1L
    for (rec in records) {
        val ev = (rec as? JsonObject)?.get("event").obj() ?: continue
        val seq = ev.long("seq") ?: 0L
        if (seq <= 0) continue
        if (oldestSeq != -1L && seq >= oldestSeq) continue // seq 去重：历史页必须严格更早
        if (pageOldest == -1L || seq < pageOldest) pageOldest = seq
        when (ev["type"]?.jsonPrimitive?.contentOrNull) {
            "user/message" -> {
                val d = ev["data"].obj() ?: continue
                when (d["source"].obj()?.get("kind")?.jsonPrimitive?.contentOrNull) {
                    "user" -> {
                        val text = (d["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                            .filterIsInstance<JsonObject>()
                            .filter { it.str("type") == "text" }
                            .joinToString("") { it.str("text").orEmpty() }
                        // fix：历史页用户图片同样生成 AttachmentImage（与实时路径一致）
                        val images = parseImageAttachments(d, seq)
                        if (text.isEmpty() && images.isEmpty()) continue
                        // A3：历史页同样解析 @ 引用（与实时路径 SessionReducerTurn 一致）
                        if (text.isNotEmpty()) head = head.add(
                            ChatItem.User(key = "u$seq", text = text, refs = parseUserRefs(text).map { it.ref }),
                        )
                        images.forEach { head = head.add(it) }
                        changed = true
                    }
                    // 卡1：压缩检查点与实时路径一致——与 pendingCompactions/已有 summary
                    // 按 seq 排序重放配对生成 CompactionMarker（历史页不再丢压缩标记）
                    "compact-checkpoint" -> {
                        val compactionId = d.str("compactionId") ?: d["source"].obj()?.str("compactionId") ?: ""
                        val pending = pendingCompactions.remove(compactionId)
                        head = head.add(ChatItem.CompactionMarker(
                            key = "cp$seq",
                            compactionId = compactionId,
                            itemCount = pending?.itemCount,
                            tokenCount = pending?.tokenCount,
                            summaryText = pending?.summaryText,
                        ))
                        if (pending == null) markersAwaitingSummary[compactionId] = seq // 卡2
                        changed = true
                    }
                    // 其余 kind（trigger/注入类）历史页维持丢弃
                    else -> continue
                }
            }

            // 卡1/卡2：历史页同样折 compaction/summary——先尝试回填同页/已提交 items 里
            // 已落的未配对 marker，否则进 pendingCompactions 等后续 checkpoint 配对
            "compaction/summary" -> {
                val d = ev["data"].obj() ?: continue
                val compactionId = d.str("compactionId") ?: continue
                val pc = parsePendingCompaction(d)
                val hi = head.indexOfFirst { it is ChatItem.CompactionMarker && it.compactionId == compactionId }
                if (hi >= 0 && markersAwaitingSummary.remove(compactionId) != null) {
                    val m = head[hi] as ChatItem.CompactionMarker
                    head = head.set(hi, m.copy(
                        itemCount = pc.itemCount, tokenCount = pc.tokenCount, summaryText = pc.summaryText,
                    ))
                    changed = true
                } else if (backfillMarker(compactionId, pc)) {
                    changed = true
                } else {
                    pendingCompactions[compactionId] = pc
                }
            }

            "assistant/message" -> {
                val d = ev["data"].obj() ?: continue
                val msg = d["message"].obj() ?: continue
                val blocks = parseContentBlocks(msg)
                val images = parseImageAttachments(msg, seq)
                if (blocks.isEmpty() && images.isEmpty()) continue
                if (blocks.isNotEmpty()) head = head.add(ChatItem.Assistant(key = "a$seq", blocks = blocks))
                images.forEach { head = head.add(it) }
                changed = true
            }

            "tool/call" -> {
                val d = ev["data"].obj() ?: continue
                val callId = d.str("callId") ?: continue
                // result 已在页内头部或已提交 items 中折叠 → 跳过 call，防重复 key
                if (head.any { it is ChatItem.ToolResult && it.callId == callId }) continue
                if (_items.any { it is ChatItem.ToolResult && it.callId == callId }) continue
                head = head.add(ChatItem.ToolResult(
                    key = "tc$callId",
                    callId = callId,
                    name = d.str("name") ?: "tool",
                    status = ToolStatus.Running,
                    // 收起态单行摘要仍取入参截断；完整入参单独存 arguments（0.1）
                    summary = (d.str("arguments") ?: "").take(120),
                    arguments = d.str("arguments"),
                ))
                changed = true
            }

            "tool/result" -> {
                val d = ev["data"].obj() ?: continue
                val callId = d["message"].obj()?.str("toolCallId") ?: d.str("callId") ?: continue
                val failed = toolFailed(d)
                val hi = head.indexOfFirst { it is ChatItem.ToolResult && it.callId == callId }
                // 0.1 修工具结果丢失：result 携带真输出/meta/error，原位回填（历史页与实时路径一致）
                val output = resultOutput(d["message"].obj())
                val meta = resultMeta(d)
                val err = resultError(d)
                if (hi >= 0) { // 同页命中（call 与 result 都在本页）
                    val tr = head[hi] as ChatItem.ToolResult
                    head = head.set(hi, tr.copy(
                        status = if (failed) ToolStatus.Error else ToolStatus.Done,
                        output = output, meta = meta, errorMessage = err,
                    ))
                    changed = true
                    continue
                }
                // 跨页边界命中已有项（call 在当前 items 里）→ 原位替换
                val ii = _items.indexOfFirst { it is ChatItem.ToolResult && it.callId == callId }
                if (ii >= 0) {
                    val tr = _items[ii] as ChatItem.ToolResult
                    _items = _items.set(ii, tr.copy(
                        status = if (failed) ToolStatus.Error else ToolStatus.Done,
                        output = output, meta = meta, errorMessage = err,
                    ))
                    changed = true
                }
            }

            else -> { } // title/turn 等其余事件不参与历史页（旧 title/running 无意义）
        }
    }
    if (pageOldest != -1L && (oldestSeq == -1L || pageOldest < oldestSeq)) oldestSeq = pageOldest
    hasMoreOlder = hasMore
    syncNodes() // 任务 1.1 双写：历史页插入改变了 items，同步投影
    if (!changed) return ApplyResult.NONE
    // head 已按时间升序构建完成，整体插到现有 items 之前
    _items = head.mutate { it.addAll(_items) }
    syncNodes() // 任务 1.1 双写
    return ApplyResult.IMMEDIATE
}
