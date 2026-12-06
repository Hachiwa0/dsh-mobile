package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.data.toRequestUsage
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.ToolStatus
import cloud.chii.dshmobile.model.Usage
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.UUID

/**
 * 会话状态折叠器（纯 Kotlin，可 JVM 测试）。计划 §4/§5：
 *  - 单向数据流：applyFrame → ApplyResult(changed, publication)，UI 只读 getter；
 *  - 已提交消息进 PersistentList（不可变，提交时才变）；
 *  - 流式草稿独立为 TailState（唯一高频块）；
 *  - 事件按 seq 去重（重连重放/快照 records 不会造成重复或错乱）；
 *  - reset() 供重连后整段重同步（snapshot 全量替换优先）。
 * 单线程约定：applyFrame/reset/读 getter 必须同一线程（VM 已收敛到主线程）。
 */
class SessionReducer(val sessionId: String) {

    // ---- 已提交状态 ----
    // 任务 1.3：改为 internal —— 新事件分支拆到 domain/SessionReducerEvents.kt 扩展函数
    // （extension 无法访问 private），这是不破坏既有测试的最小改法；写点仍只允许经由
    // 本类的既有入口与 SessionReducerEvents.kt 的事件分支。
    internal var _items: PersistentList<ChatItem> = persistentListOf()
    private var title: String? = null
    // internal（任务 1.3）：SessionReducerEvents.kt 的 model/selection 分支要同步 meta
    internal var modelLabel: String? = null
    internal var selection: ModelSel? = null
    private var running = false
    private var baselineUsage: Usage? = null
    private var extraUsage = Usage.ZERO
    private var baselineAsOf = -1L
    private var window: Long? = null
    private var contextUsed: Long? = null

    /** 已应用的最后事件 seq（去重：重连重放/快照 records 不重复折叠）。 */
    private var lastSeq = -1L

    // ---- 历史分页水位（§8.3）：快照 hasMore → 是否还有更早；oldestSeq → session/page 的 beforeSeq ----
    private var hasMoreOlder = false
    private var oldestSeq = -1L

    // ---- 乐观发送（§8.2）：与 items 并行的发送管线，事件确认后移除（见 domain/Outgoing.kt）----
    private var outgoings: PersistentList<OutgoingMessage> = persistentListOf()

    // ---- 流式草稿（TailState）----
    private class DraftAcc(val kind: String) {
        val sb = StringBuilder()
        var toolName = ""
        var callId = ""
    }
    private val draft = LinkedHashMap<Int, DraftAcc>()

    // ---- B3 回合归属/计时：turn/start 记 epoch ms（B6 runningSinceMs），turn/end 折叠本回合工具行 ----
    private var turnStartAt: Long? = null
    private var lastSeenTurn: Long? = null

    /**
     * 任务 1.3：本回合是否已有用户消息落面（steering 判定用）——turn 进行中再次到来的
     * source.kind=user 消息是插话（对标原生 message.ts:96-117 的 steering 推导：
     * 同一 turn 内第一条用户消息是普通 user，其余是 steering）。
     */
    internal var turnUserSeen = false

    // ---- 会话统计（对标 dsh-client-ui-chat StatsPills.tsx deriveStats 的事件折叠降级）----
    // 纯事件时间（data.time/at/timestamp → 事件级 time/at），绝不引入壁钟：快照重放结果稳定。
    // 事件流无 delta 时间戳 → ttft 不统计（恒 0，胶囊该行自然隐藏）；decodeMs 以 llmMs 之和近似，
    // decodeTokens 取每步 usage.outputTokens 之和（速度在 StatsDock 里换算并按近似口径展示）。
    private val statTurnNumbers = LinkedHashSet<Long>()
    private var statUntaggedTurns = 0
    private var statSteps = 0
    private var statLlmMs = 0L
    private var statToolMs = 0L
    private var statDecodeTokens = 0L
    private var statTurnStartAt: Long? = null
    // 审查修复 B1：per-step 口径（原生 deriveStats 用 step/start→step/end 的 timing）——
    // golden 实证 wire 有 step/start|step/end 事件；多步回合若继续按 turn 起点近似会
    // 重复计入工具墙钟（≈1.65 倍失真）。见过 step/start 即切 per-step；无 step 事件的
    // 旧会话维持 turn 起点回退（行为不变）。
    private var statStepStartAt: Long? = null
    private var statStepLastMsgAt: Long? = null
    private var statUseStepTiming = false
    /** tool/call callId → call 事件时间（tool/result 到达时配对算 toolMs；缺失时间不进表）。 */
    private val statPendingToolCalls = LinkedHashMap<String, Long>()

    // ---- B4 compaction/summary 待配对表（log-only 事件不落项，compact-checkpoint 到达时按 compactionId 配对）----
    private class PendingCompaction(
        val itemCount: Int?,
        val tokenCount: Long?,
        val summaryText: String?,
    )
    private val pendingCompactions = LinkedHashMap<String, PendingCompaction>()

    /**
     * 卡2：checkpoint 先到、summary 晚到时的「待回填 marker」登记表（compactionId → marker seq）。
     * summary 到达时若存在未配对 marker，原位回填计数/tokens/摘要（事件时间顺序无关）。
     */
    private val markersAwaitingSummary = LinkedHashMap<String, Long>()

    /** B5 维持丢弃的注入类 source.kind（差异清单 §0：良性注入不渲染 trigger 行）。 */
    private val droppedSourceKinds = setOf("runtime-context", "skill-catalog", "time-context")

    // ---- 只读视图 ----
    fun items(): PersistentList<ChatItem> = _items

    /**
     * 任务 1.1 双写：ChatNode 键控节点流（由 [ChatNodeFolder] 从 _items 纯投影派生，
     * key/kind 与 items 一一对应——见 ChatNodeFolder 的实现选择注释）。过渡期 UI 仍读
     * [items]；本流只被 golden 双写一致性断言消费，后续卡 ChatScreen 切换后成为权威面。
     * 同步点：只在改变 _items 的三个公共入口（applyFrame/addOlder/reset）收口，
     * 单线程约定与主流程一致。
     */
    private val _nodes = kotlinx.coroutines.flow.MutableStateFlow<List<cloud.chii.dshmobile.model.ChatNode>>(emptyList())
    val nodes: kotlinx.coroutines.flow.StateFlow<List<cloud.chii.dshmobile.model.ChatNode>> = _nodes

    /** _items 变更后同步投影（双写）。 */
    private fun syncNodes() {
        _nodes.value = ChatNodeFolder.project(_items)
    }

    /** 乐观发送读视图（§8.2）：VM 在 flushNow 里映射为 User 项排在 items 之后。 */
    fun outgoings(): PersistentList<OutgoingMessage> = outgoings

    /** 排队口径（§8.2）：rpc 已确认（Sent）但 follow 事件尚未确认的数量。 */
    fun queuedCount(): Int = outgoings.count { it.state == OutgoingState.Sent }

    /** §8.3 是否还有更早历史（快照/分页响应的 hasMore）。 */
    fun olderAvailable(): Boolean = hasMoreOlder

    /** §8.3 最早已应用事件 seq（loadOlder 的 beforeSeq）。 */
    fun oldestSeq(): Long = oldestSeq

    fun tailState(): TailState? {
        if (draft.isEmpty()) return null
        val ordered = draft.entries.sortedBy { it.key }
        val blocks = ordered.map { (_, acc) ->
            when (acc.kind) {
                "reasoning" -> ContentBlock.Reasoning(acc.sb.toString())
                "tool" -> ContentBlock.ToolCall(acc.callId, acc.toolName.ifEmpty { "tool" }, acc.sb.toString())
                else -> ContentBlock.Text(acc.sb.toString())
            }
        }
        // B1/B6：最后一个 tool 累积器（工具名 + arguments 到目前为止）与最后一个 reasoning 尾段，
        // 供 LiveProcessRail 推导「正在xxx · detail」；runningSinceMs 供流式尾运行计时
        val toolAcc = ordered.lastOrNull { it.value.kind == "tool" }?.value
        val reasoningAcc = ordered.lastOrNull { it.value.kind == "reasoning" }?.value
        return TailState(
            blocks = blocks,
            streaming = true,
            runningToolName = toolAcc?.toolName?.takeIf { it.isNotEmpty() },
            runningToolArgsSoFar = toolAcc?.sb?.toString(),
            lastReasoningTail = reasoningAcc?.sb?.toString()?.takeLast(600),
            runningSinceMs = turnStartAt,
        )
    }

    fun meta(): ChatMeta = ChatMeta(
        title = title,
        model = modelLabel,
        selection = selection,
        running = running || draft.isNotEmpty(),
    )

    fun usageView(): UsageView = UsageView(
        usage = baselineUsage?.let { it + extraUsage },
        used = contextUsed,
        window = window,
    )

    /**
     * 会话统计只读视图（StatsDock 活动胶囊；对标 StatsPills.tsx WindowStats 字段语义）。
     * 快照重放天然重算（applySnapshot 先清零再折 records），无 projection 时即屏上口径。
     */
    fun stats(): SessionStatsView = SessionStatsView(
        turns = statTurnNumbers.size + statUntaggedTurns,
        steps = statSteps,
        llmMs = statLlmMs,
        toolMs = statToolMs,
        decodeTokens = statDecodeTokens,
    )

    /** 重连后整段重置（snapshot 全量替换优先于增量对账）。 */
    fun reset() {
        _items = persistentListOf()
        title = null; modelLabel = null; selection = null; running = false
        baselineUsage = null; extraUsage = Usage.ZERO
        baselineAsOf = -1L; window = null; contextUsed = null
        lastSeq = -1L
        hasMoreOlder = false; oldestSeq = -1L
        turnStartAt = null; lastSeenTurn = null
        turnUserSeen = false
        clearStats()
        pendingCompactions.clear()
        markersAwaitingSummary.clear()
        // 乐观项随整段重置清空；重连由 VM 走新实例 + restoreOutgoings 搬运（§8.3 不丢已显示消息）
        outgoings = persistentListOf()
        draft.clear()
        syncNodes() // 任务 1.1 双写：整段清空后投影同步为空
    }

    /** 会话统计清零（reset 与 applySnapshot 共用：快照权威，重放 records 重新累计）。 */
    private fun clearStats() {
        statTurnNumbers.clear()
        statUntaggedTurns = 0
        statSteps = 0
        statLlmMs = 0L
        statToolMs = 0L
        statDecodeTokens = 0L
        statTurnStartAt = null
        statStepStartAt = null
        statStepLastMsgAt = null
        // statUseStepTiming 保持：重放会重新见到 step/start 自然切换
        statPendingToolCalls.clear()
    }

    /** selectModel 成功后本地立即生效（等下个 snapshot 会覆盖为服务端值）。 */
    fun setSelection(sel: ModelSel) {
        selection = sel
        modelLabel = sel.model
    }

    // ---- 乐观发送 API（§8.2）：VM 的 prompt/retry 驱动状态机；follow 确认走 markCommitted ----

    /** 追加乐观项（id 形如 opt-<uuid>，排在消息流末尾），返回实例供 settle/fail 定位。 */
    fun append(text: String): OutgoingMessage {
        val m = OutgoingMessage(id = "opt-" + UUID.randomUUID().toString(), text = text, state = OutgoingState.Sending)
        outgoings = outgoings.add(m)
        return m
    }

    /** rpc ok：Sending → Sent（进入 queuedCount 排队口径）。 */
    fun settle(id: String) {
        val i = outgoings.indexOfFirst { it.id == id && it.state == OutgoingState.Sending }
        if (i < 0) return
        outgoings = outgoings.set(i, outgoings[i].copy(state = OutgoingState.Sent))
    }

    /** rpc 失败：Sending → Failed（保留在列表，点按可重试）。 */
    fun fail(id: String) {
        val i = outgoings.indexOfFirst { it.id == id && it.state == OutgoingState.Sending }
        if (i < 0) return
        outgoings = outgoings.set(i, outgoings[i].copy(state = OutgoingState.Failed))
    }

    /** 重试：Failed → Sending（原地复活，不新增项、不改变顺序）。 */
    fun markSending(id: String) {
        val i = outgoings.indexOfFirst { it.id == id && it.state == OutgoingState.Failed }
        if (i < 0) return
        outgoings = outgoings.set(i, outgoings[i].copy(state = OutgoingState.Sending))
    }

    /**
     * follow 流确认（user/message 同文本事件）：只对账 Sending/Sent（fix：文本匹配
     * 误删 Failed 项会让可重试消息凭空消失），Failed 不参与对账；多条同文本删最早一条。
     */
    fun markCommitted(text: String) {
        val i = outgoings.indexOfFirst {
            it.text == text && (it.state == OutgoingState.Sending || it.state == OutgoingState.Sent)
        }
        if (i < 0) return
        outgoings = outgoings.mutate { it.removeAt(i) }
    }

    /** 重连换新 reducer 实例时搬运未确认乐观项（§8.3 对账：不丢已显示消息）。 */
    fun restoreOutgoings(pending: List<OutgoingMessage>) {
        if (pending.isEmpty()) return
        outgoings = outgoings.mutate { it.addAll(pending) }
    }

    /**
     * 历史向上分页（§8.3）：把 session/page 的 records（结构同 snapshot.records，元素为
     * {type:"event",event:{…}}）插入 items 头部。独立 prepend 路径：不走 onEvent 的追加语义
     * （否则破坏顺序）；沿用 seq 水位去重（只收严格早于 oldestSeq 的）；tool/result 在本页
     * 头部或已有 items 命中即原位替换，避免重复 key；乐观项不动；旧消息用量已含在快照基线，
     * 不重复计入（§4.4 防重复）。hasMore 以分页响应为准。
     */
    fun addOlder(records: kotlinx.serialization.json.JsonArray, hasMore: Boolean): ApplyResult {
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
                            if (text.isNotEmpty()) head = head.add(ChatItem.User(key = "u$seq", text = text))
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

                else -> { /* title/turn 等其余事件不参与历史页（旧 title/running 无意义） */ }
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

    /** mux item value：{type:'snapshot'|'event'|'assistant-stream', …} */
    fun applyFrame(value: JsonObject): ApplyResult {
        val result = when (value["type"]?.jsonPrimitive?.contentOrNull) {
            "snapshot" -> applySnapshot(value)
            "event" -> (value["event"] as? JsonObject)?.let { onEvent(it) } ?: ApplyResult.NONE
            "assistant-stream" -> (value["frame"] as? JsonObject)?.let { onStreamFrame(it) } ?: ApplyResult.NONE
            else -> ApplyResult.NONE
        }
        syncNodes() // 任务 1.1 双写：帧处理可能变更 items，收口同步一次
        return result
    }

    private fun applySnapshot(frame: JsonObject): ApplyResult {
        // fix（seq 水位丢消息）：快照权威 —— 到达即清空折叠面（等同 reset 的 _items/lastSeq
        // 口径，连带分页水位与流式草稿）再折 records，避免快照重放被旧水位吞掉；
        // 投影字段（usage/window/title/modelSelection）本帧整体重写，无需预清
        _items = persistentListOf()
        lastSeq = -1L
        oldestSeq = -1L
        hasMoreOlder = false
        turnStartAt = null; lastSeenTurn = null
        turnUserSeen = false
        clearStats()
        pendingCompactions.clear()
        markersAwaitingSummary.clear()
        draft.clear()
        // 审查修复 Minor7（防御）：同实例收到第二个快照时 extraUsage 必须重算，
        // 否则基线外的 usage 双计
        baselineUsage = null
        extraUsage = Usage.ZERO
        val proj = frame["projections"].obj()?.get("values").obj()
        proj?.get("tokenUsage").obj()?.let { t ->
            baselineUsage = Usage(
                uncachedInput = t.long("uncachedInputTokens") ?: 0,
                cacheRead = t.long("cacheReadTokens") ?: 0,
                cacheWrite = t.long("cacheWriteTokens") ?: 0,
                output = t.long("outputTokens") ?: 0,
            )
        }
        proj?.get("contextPressure").obj()?.let { cp ->
            contextUsed = cp.long("projectedTokens") ?: cp.long("pressureTokens") ?: contextUsed
            window = cp.long("contextWindow") ?: window
        }
        proj?.get("title")?.jsonPrimitive?.contentOrNull?.let { title = it }
        val ms = proj?.get("modelSelection").obj()
        val cur = ms?.get("next").obj() ?: ms?.get("lastUsed").obj()
        cur?.str("model")?.let { m ->
            selection = ModelSel(cur.str("provider") ?: "", m, cur.str("reasoningEffort"))
            modelLabel = m
        }
        baselineAsOf = frame["projections"].obj()?.get("asOfSeq")?.jsonPrimitive?.longOrNull ?: -1L
        // §8.3：快照 hasMore 是「是否还有更早历史」的权威值（重连重新 follow 会刷新）
        hasMoreOlder = frame.bool("hasMore") ?: hasMoreOlder
        var changed = false
        (frame["records"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { r ->
            (r as? JsonObject)?.get("event").obj()?.let { ev ->
                if (onEvent(ev).changed) changed = true
            }
        }
        return if (changed) ApplyResult.IMMEDIATE else ApplyResult(true, Publication.Immediate)
    }

    private fun onEvent(ev: JsonObject): ApplyResult {
        val seq = ev.long("seq") ?: 0L
        if (seq <= lastSeq && seq > 0) return ApplyResult.NONE // seq 去重
        if (seq > lastSeq) lastSeq = seq
        // §8.3：最早已应用 seq 水位（含未识别事件），loadOlder 的 beforeSeq 必须严格早于它
        if (seq > 0 && (oldestSeq == -1L || seq < oldestSeq)) oldestSeq = seq
        when (ev["type"]?.jsonPrimitive?.contentOrNull) {
            "user/message" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val sourceKind = d["source"].obj()?.get("kind")?.jsonPrimitive?.contentOrNull
                return when (sourceKind) {
                    "user" -> onUserMessage(seq, d)
                    "compact-checkpoint" -> onCompactionCheckpoint(seq, d) // B4：压缩检查点（≠普通用户消息）
                    else -> onTriggerMessage(seq, d, sourceKind) // B5：trigger 行 / 注入类维持丢弃
                }
            }

            "assistant/message" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val u = d["usage"].obj()
                if (u != null) {
                    updateContext(u)
                    if (seq > baselineAsOf) extraUsage += u.toRequestUsage()
                    statDecodeTokens += u.long("outputTokens") ?: 0L // decodeTokens：每步输出之和（近似速度分子）
                }
                statSteps += 1
                statTime(ev, d)?.let { doneAt ->
                    if (statUseStepTiming) {
                        statStepLastMsgAt = doneAt // per-step：assistant/message 只记落点，step/end 结算
                    } else {
                        statTurnStartAt?.let { startedAt -> statLlmMs += (doneAt - startedAt).coerceAtLeast(0) }
                    }
                }
                val msg = d["message"].obj() ?: return ApplyResult.NONE
                val blocks = parseContentBlocks(msg)
                // S3.6 §14.4：content 里的图片引用生成独立 AttachmentImage 项（不进 ContentBlock）
                val images = parseImageAttachments(msg, seq)
                if (blocks.isNotEmpty() || images.isNotEmpty() || draft.isNotEmpty()) {
                    val hadDraft = draft.isNotEmpty()
                    draft.clear()
                    // 图片-only 提交不落空 Assistant 项（hadDraft 时仍落一项以收束流式草稿）
                    if (blocks.isNotEmpty() || hadDraft) {
                        _items = _items.add(ChatItem.Assistant(key = "a$seq", blocks = blocks))
                    }
                    images.forEach { _items = _items.add(it) }
                    return ApplyResult.IMMEDIATE
                }
                return if (u != null) ApplyResult.FRAME else ApplyResult.NONE
            }

            "tool/call" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val callId = d.str("callId") ?: return ApplyResult.NONE
                val turn = d.long("turn") // B3：回合归属（dsh-session/types.ts:369）
                if (turn != null) lastSeenTurn = turn
                statTime(ev, d)?.let { statPendingToolCalls[callId] = it } // toolMs 配对表（缺时间不进表）
                _items = _items.add(ChatItem.ToolResult(
                    key = "tc$callId",
                    callId = callId,
                    name = d.str("name") ?: "tool",
                    status = ToolStatus.Running,
                    // 收起态单行摘要仍取入参截断；完整入参单独存 arguments（0.1，不再与输出互冒充）
                    summary = (d.str("arguments") ?: "").take(120),
                    turn = turn,
                    arguments = d.str("arguments"),
                ))
                return ApplyResult.IMMEDIATE
            }

            "tool/result" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val callId = d["message"].obj()?.str("toolCallId") ?: d.str("callId") ?: return ApplyResult.NONE
                val callAt = statPendingToolCalls.remove(callId)
                val resultAt = statTime(ev, d)
                if (callAt != null && resultAt != null) statToolMs += (resultAt - callAt).coerceAtLeast(0)
                val i = _items.indexOfFirst { it is ChatItem.ToolResult && it.callId == callId }
                if (i < 0) return ApplyResult.NONE
                val tr = _items[i] as ChatItem.ToolResult
                val failed = toolFailed(d)
                // 0.1 修工具结果丢失：原位回填真输出（message.content text 拼接）/meta/error
                val msg = d["message"].obj()
                _items = _items.set(i, tr.copy(
                    status = if (failed) ToolStatus.Error else ToolStatus.Done,
                    output = resultOutput(msg),
                    meta = resultMeta(d),
                    errorMessage = resultError(d),
                ))
                return ApplyResult.IMMEDIATE
            }

            // B1：per-step 计时端点（log-only 事件，不落 UI 项）
            "step/start" -> {
                statUseStepTiming = true
                statStepStartAt = statTime(ev, ev["data"].obj())
                statStepLastMsgAt = null
                return ApplyResult.NONE
            }
            "step/end" -> {
                val endAt = statTime(ev, ev["data"].obj())
                if (statUseStepTiming && endAt != null) {
                    statStepStartAt?.let { start -> statLlmMs += (endAt - start).coerceAtLeast(0) }
                }
                statStepStartAt = null
                statStepLastMsgAt = null
                return ApplyResult.NONE
            }

            "turn/start" -> {
                running = true
                val d = ev["data"].obj()
                val turnNo = d?.long("turn")
                turnNo?.let { lastSeenTurn = it }
                // 统计：去重轮数 + 纯事件时间起点（无壁钟兜底；缺时间则 llm 跳过该回合内步骤）
                if (turnNo != null) statTurnNumbers.add(turnNo) else statUntaggedTurns += 1
                statTurnStartAt = statTime(ev, d)
                turnUserSeen = false // 任务 1.3：新回合开始，重置 steering 判定
                // B6：epoch ms 计时起点（golden 实证 wire 的 turn/start 时间在事件级 time 字段
                // 而 data 无 time，故用 statTime 的事件级兜底；修复前回退壁钟会让 B3 折叠
                // 的 durationMs 与 runningSinceMs 依赖处理时刻，回放不确定）
                turnStartAt = statTime(ev, d) ?: System.currentTimeMillis()
                return ApplyResult.FRAME
            }
            "turn/end" -> {
                running = false
                draft.clear()
                // 统计：回合闭合后步骤不再归属该回合；per-step 未结算步骤按最后消息时间兜底
                if (statUseStepTiming) statStepStartAt?.let { start ->
                    val endFallback = statStepLastMsgAt ?: statTurnStartAt
                    endFallback?.let { statLlmMs += (it - start).coerceAtLeast(0) }
                }
                statStepStartAt = null
                statStepLastMsgAt = null
                statTurnStartAt = null
                turnUserSeen = false // 任务 1.3：回合闭合，steering 判定复位
                val d = ev["data"].obj()
                // golden 实证 turn/end 的时间同样在事件级 time（行为变化：durationMs 由
                // 抓包事件时间差推导，而非 reducer 处理的壁钟差——回放可复现）
                val endedAt = statTime(ev, d) ?: System.currentTimeMillis()
                // B3：本回合已完成工具行折叠为 ProcessGroup —— 结构事件走 Immediate 级发布；
                // 无可折叠行时维持 Frame（仅 running 标志变化）
                val turnNo = d?.long("turn") ?: lastSeenTurn
                val folded = if (turnNo != null) {
                    foldTurn(turnNo, endReason(d), turnStartAt?.let { (endedAt - it).coerceAtLeast(0) })
                } else false
                turnStartAt = null
                return if (folded) ApplyResult.IMMEDIATE else ApplyResult.FRAME
            }

            // ---- B4 命令行（log-only 事件，无 turn 包裹；对标 CommandNodeView）----
            "command/run" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val commandId = d.str("commandId") ?: return ApplyResult.NONE
                if (_items.any { it is ChatItem.CommandRow && it.key == "cmd$commandId" }) return ApplyResult.NONE
                _items = _items.add(ChatItem.CommandRow(
                    key = "cmd$commandId",
                    name = d.str("name") ?: "command",
                    args = d.str("args"),
                    running = true,
                ))
                return ApplyResult.IMMEDIATE
            }
            "command/done" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val commandId = d.str("commandId") ?: return ApplyResult.NONE
                val i = _items.indexOfFirst { it is ChatItem.CommandRow && it.key == "cmd$commandId" }
                if (i < 0) return ApplyResult.NONE // run 缺失（异常流）不落孤行
                val row = _items[i] as ChatItem.CommandRow
                _items = _items.set(i, row.copy(
                    running = false,
                    success = (d.str("kind") ?: "success") == "success",
                    outcomeText = d.str("text"),
                ))
                return ApplyResult.IMMEDIATE
            }

            // ---- B4 压缩摘要（log-only）：记入待配对表，等 compact-checkpoint 配对后落 CompactionMarker；
            // 卡2：若 checkpoint 先到已落无计数 marker，则原位回填（事件时间顺序无关）----
            "compaction/summary" -> {
                val d = ev["data"].obj() ?: return ApplyResult.NONE
                val compactionId = d.str("compactionId") ?: return ApplyResult.NONE
                val pc = parsePendingCompaction(d)
                if (backfillMarker(compactionId, pc)) return ApplyResult.IMMEDIATE
                pendingCompactions[compactionId] = pc
                return ApplyResult.NONE
            }

            "session/title" -> {
                ev["data"].obj()?.str("title")?.let { title = it; return ApplyResult.FRAME }
                return ApplyResult.NONE
            }

            // ---- 任务 1.3（阶段 1.3）：补 reducer 事件分支，实现在 SessionReducerEvents.kt ----
            "plan/mode" -> return onPlanMode(seq, ev["data"].obj())
            "todo/write" -> return onTodoWrite(ev["data"].obj())
            "goal/change" -> return onGoalChange(seq, ev["data"].obj())
            "system/message" -> return onSystemLikeMessage(seq, ev["data"].obj(), keyPrefix = "sys")
            "developer/message" -> return onSystemLikeMessage(seq, ev["data"].obj(), keyPrefix = "dev")
            "model/selection" -> return onModelSelection(seq, ev["data"].obj())
            "permission/preset" -> return onPermissionPreset(seq, ev["data"].obj())
            "approval/asked" -> return onApprovalAsked(seq, ev["data"].obj())
            "approval/decided" -> return onApprovalDecided(ev["data"].obj())
            "assistant/attempt" -> return onAssistantAttempt(seq, ev["data"].obj())
            "llm/retry" -> return onLlmRetry(seq, ev["data"].obj())
            "image/offload" -> return onImageOffload(seq, ev["data"].obj())
            "job/registered" -> return onJobRegistered(ev["data"].obj())
            "job/settled" -> return onJobSettled(ev["data"].obj())
            "schedule/change" -> return onScheduleChange(seq, ev["data"].obj())
            "subagent/catalog" -> return onSubagentCatalog(seq, ev["data"].obj())
            else -> return ApplyResult.NONE // 未识别事件（含良性注入）静默跳过
        }
    }

    /** 普通用户消息（source.kind=user）：气泡 + 图片 + 乐观项对账（原 user/message 分支，行为不变）。 */
    private fun onUserMessage(seq: Long, d: JsonObject): ApplyResult {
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
            _items = _items.add(
                if (steering) ChatItem.SteeringRow(key = "u$seq", text = text)
                else ChatItem.User(key = "u$seq", text = text),
            )
        }
        turnUserSeen = true
        // §8.2：follow 流确认同文本 → 移除乐观项（快照 records 与实时事件都经过这里）
        markCommitted(text)
        images.forEach { _items = _items.add(it) }
        return ApplyResult.IMMEDIATE
    }

    /**
     * B4 压缩检查点：user/message 且 source.kind=compact-checkpoint —— 不是普通用户消息，
     * 不得渲染成用户气泡（现状 bug）；与前面最近的 compaction/summary 按 compactionId 配对，
     * 配对成功落计数版 CompactionMarker，否则落「上下文已压缩」无计数版。
     */
    private fun onCompactionCheckpoint(seq: Long, d: JsonObject): ApplyResult {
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

    /** compaction/summary data → 待配对三元组（shadowedSeqs 条数/token 数/文本摘要）。 */
    private fun parsePendingCompaction(d: JsonObject): PendingCompaction {
        val summaryText = (d["summary"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .filter { it.str("type") == "text" }
            .map { it.str("text").orEmpty() }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        return PendingCompaction(
            itemCount = (d["shadowedSeqs"] as? kotlinx.serialization.json.JsonArray)?.size,
            tokenCount = d.long("shadowedTokenCount"),
            summaryText = summaryText.ifBlank { null },
        )
    }

    /**
     * 卡2 回填：compactionId 存在未配对 marker（markersAwaitingSummary 登记）→ 在 _items 里
     * 原位补计数/tokens/摘要并摘除登记；无登记或 marker 已不在（快照重置）返回 false。
     */
    private fun backfillMarker(compactionId: String, pc: PendingCompaction): Boolean {
        val awaitingSeq = markersAwaitingSummary.remove(compactionId) ?: return false
        val i = _items.indexOfFirst { it is ChatItem.CompactionMarker && it.key == "cp$awaitingSeq" }
        if (i < 0) return false
        val m = _items[i] as ChatItem.CompactionMarker
        _items = _items.set(i, m.copy(
            itemCount = pc.itemCount, tokenCount = pc.tokenCount, summaryText = pc.summaryText,
        ))
        return true
    }

    /**
     * B5 trigger 行（对标 chat/turn-trigger.ts）：非用户、非检查点的 user/message ——
     * 注入类 kind（runtime-context/skill-catalog/time-context）与映射表外的 kind 维持丢弃；
     * retry 且 content 空 → 不显示；其余按 kind 映射小行灰字。
     */
    private fun onTriggerMessage(seq: Long, d: JsonObject, sourceKind: String?): ApplyResult {
        if (sourceKind == null || sourceKind in droppedSourceKinds) return ApplyResult.NONE
        val source = d["source"].obj()
        val reason = source?.str("reason") ?: source?.str("stopReason")
        val label = triggerLabel(sourceKind, reason) ?: return ApplyResult.NONE
        if (sourceKind == "retry") {
            // retry 且 content 空 → 不显示（对标 turn-trigger.ts:46 continuation compact 行）
            val text = (d["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                .filterIsInstance<JsonObject>()
                .filter { it.str("type") == "text" }
                .joinToString("") { it.str("text").orEmpty() }
            if (text.isEmpty() && parseImageAttachments(d, seq).isEmpty()) return ApplyResult.NONE
        }
        _items = _items.add(ChatItem.TriggerRow(key = "tr$seq", label = label, kind = sourceKind, reason = reason))
        return ApplyResult.IMMEDIATE
    }

    /** 事件自带时间（turn/start|end 的 data 时间字段形态不一，多键兜底，缺省 null → 调用方用壁钟）。 */
    private fun eventTime(d: JsonObject?): Long? =
        d?.long("time") ?: d?.long("at") ?: d?.long("timestamp") ?: d?.long("endedAt") ?: d?.long("startedAt")

    /**
     * 统计专用纯事件时间（StatsPills 节点 timing 的事件流等价物）：data.time/at/timestamp 优先，
     * 事件级 time/at 兜底；拿不到返回 null → 调用方跳过该项统计。与 [eventTime] 分开的理由：
     * 绝不引入壁钟兜底，快照重放与延迟折叠的统计值保持稳定。
     */
    private fun statTime(ev: JsonObject, d: JsonObject?): Long? =
        d?.long("time") ?: d?.long("at") ?: d?.long("timestamp") ?: ev.long("time") ?: ev.long("at")

    /** turn/end 的 reason：兼容字符串与 {kind} 对象两种形态（原生 turn.end.data.reason.kind）。 */
    private fun endReason(d: JsonObject?): String? {
        if (d == null) return null
        val r = d["reason"] ?: return null
        return when (r) {
            is JsonPrimitive -> r.contentOrNull
            is JsonObject -> r.str("kind")
            else -> null
        }
    }

    /**
     * B3 回合折叠：把该回合（tool/call data.turn 相同值）的工具行从 items 中收起，在首个
     * 工具行原位落一个 ProcessGroup（Immediate 级结构事件）；行间非工具项（助手消息等）不动。
     * @return 是否发生了折叠（无可折叠行返回 false）。
     */
    private fun foldTurn(turnNo: Long, reason: String?, durationMs: Long?): Boolean {
        val idxs = _items.withIndex()
            .filter { (it.value as? ChatItem.ToolResult)?.turn == turnNo }
            .map { it.index }
        if (idxs.isEmpty()) return false
        val folded = idxs.map { _items[it] as ChatItem.ToolResult }
        val group = ChatItem.ProcessGroup(
            key = "pg$turnNo",
            turn = turnNo,
            title = processGroupTitle(folded.map { it.name }, reason, durationMs),
            durationMs = durationMs,
            items = folded,
            autoExpand = reason == "aborted" || reason == "interrupted" || reason == "error",
        )
        _items = _items.mutate { list ->
            // 审查修复 D-m14（防御）：回合号理论上单调，但若重放/异常路径导致同 key 组
            // 已存在，LazyColumn duplicate-key 会直接崩——先摘旧组再插新组
            val oldIdx = list.indexOfFirst { it is ChatItem.ProcessGroup && it.key == group.key }
            if (oldIdx >= 0) list.removeAt(oldIdx)
            for (i in idxs.asReversed()) list.removeAt(i)
            list.add(idxs.first(), group)
        }
        return true
    }

    private fun onStreamFrame(frame: JsonObject): ApplyResult {
        if (frame.str("type") != "chunk") return ApplyResult.NONE
        val chunk = frame["chunk"].obj() ?: return ApplyResult.NONE
        return when (chunk.str("type")) {
            "text-delta" -> { draftAppend(chunk, "text", chunk.str("text").orEmpty()); ApplyResult.FRAME }
            "reasoning-delta" -> { draftAppend(chunk, "reasoning", chunk.str("text").orEmpty()); ApplyResult.FRAME }
            "tool-call-delta" -> {
                val idx = (chunk.long("index") ?: 0L).toInt()
                val acc = draft.getOrPut(idx) { DraftAcc("tool") }
                chunk.str("id")?.let { acc.callId = it }
                chunk.str("name")?.let { acc.toolName = it }
                acc.sb.append(chunk.str("argumentsDelta").orEmpty())
                ApplyResult.FRAME
            }
            "usage" -> {
                chunk["usage"].obj()?.let { updateContext(it) }
                ApplyResult.FRAME
            }
            // block-start/block-end/finish：无需处理（finish 后 assistant/message 会来）
            else -> ApplyResult.NONE
        }
    }

    private fun draftAppend(chunk: JsonObject, kind: String, text: String) {
        val idx = (chunk.long("index") ?: 0L).toInt()
        val acc = draft.getOrPut(idx) { DraftAcc(kind) }
        if (acc.kind != kind) return
        acc.sb.append(text)
    }

    /** 最近一次请求的 prompt 规模（= 压力），口径同 ContextPressureProjection.pressureTokens。 */
    private fun updateContext(u: JsonObject) {
        val input = u.long("inputTokens") ?: 0L
        val read = u.long("cacheReadTokens") ?: 0L
        val write = u.long("cacheWriteTokens") ?: 0L
        if (input + read + write > 0) contextUsed = input + read + write
    }

    /**
     * tool 失败判定（fix）：message.isError==true 优先（覆盖布尔与字符串两种形态），
     * 兼容旧协议顶层 error 字段存在且非 JsonNull。
     */
    private fun toolFailed(d: JsonObject): Boolean =
        d["message"].obj()?.get("isError")?.jsonPrimitive?.booleanOrNull == true ||
            (d["error"] != null && d["error"] !is JsonNull)

    /**
     * 0.1 修工具结果丢失：tool/result payload → 真输出文本。
     * wire 结构（dsh-session/types.ts:383-393 + spike/golden 目录 jsonl 实抓）：
     * data.message.content 为内容块数组，取其中 type=text 块的 text 用换行拼接；
     * 无 message/无 content/无 text 块 → null（UI 显示「（无文本输出）」）。
     */
    private fun resultOutput(msg: JsonObject?): String? {
        val blocks = (msg?.get("content") as? kotlinx.serialization.json.JsonArray).orEmpty()
        val text = blocks.mapNotNull { b ->
            (b as? JsonObject)?.takeIf { it.str("type") == "text" }?.str("text")
        }.joinToString("\n")
        return text.ifBlank { null }
    }

    /** tool/result 顶层 error（name/code/reason，dsh-session/types.ts:390-392）拼成一句话；无则 null。 */
    private fun resultError(d: JsonObject): String? {
        val e = d["error"].obj() ?: return null
        val parts = listOfNotNull(
            e.str("name"),
            e.str("code")?.let { "[$it]" },
            e.str("reason"),
        )
        return parts.joinToString(" ").ifBlank { null }
    }

    /** tool/result 顶层 meta（工具私有表现层 payload）原样存 JSON 字符串；无则 null。 */
    private fun resultMeta(d: JsonObject): String? =
        (d["meta"] as? JsonObject)?.toString()
            ?: (d["meta"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.toString()
            ?: (d["meta"] as? kotlinx.serialization.json.JsonArray)?.toString()

    private fun parseContentBlocks(msg: JsonObject): List<ContentBlock> {
        val out = mutableListOf<ContentBlock>()
        for (e in (msg["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()) {
            val o = e as? JsonObject ?: continue
            when {
                o.str("type") == "text" -> out += ContentBlock.Text(o.str("text").orEmpty())
                o.str("type")?.contains("reason", ignoreCase = true) == true || o.containsKey("reasoning") ->
                    out += ContentBlock.Reasoning(o.str("reasoning") ?: o.str("text").orEmpty())
                o.str("type") == "tool-call" || o.containsKey("function") -> {
                    val f = o["function"].obj() ?: o
                    out += ContentBlock.ToolCall(
                        callId = o.str("id") ?: o.str("callId").orEmpty(),
                        name = f.str("name") ?: "tool",
                        arguments = f.str("arguments").orEmpty(),
                    )
                }
            }
        }
        return out
    }

    /**
     * S3.6 图片附件（修改计划-v2 §14.4 接收端）：assistant/message content 里出现
     * {type:"image", attachment:{attachmentId,mediaType,bytes,width,height,…}}（已提交消息的
     * 引用结构）或任意含 attachmentId 的对象时，生成 ContentBlock 之外的独立
     * ChatItem.AttachmentImage（key = img<seq>-<i>，i = content 数组下标）。
     * base64 本体不进 reducer，由 UI 层经 session/attachment 读回（PLAN-05）。
     */
    private fun parseImageAttachments(msg: JsonObject, seq: Long): List<ChatItem.AttachmentImage> {
        val out = mutableListOf<ChatItem.AttachmentImage>()
        (msg["content"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEachIndexed { i, e ->
            val o = e as? JsonObject ?: return@forEachIndexed
            if (o.str("type") != "image" && !o.containsKey("attachmentId")) return@forEachIndexed
            val ref = o["attachment"].obj() ?: o // 兼容内嵌 attachment 与扁平引用两种形态
            val id = ref.str("attachmentId") ?: return@forEachIndexed
            out += ChatItem.AttachmentImage(
                key = "img$seq-$i",
                attachmentId = id,
                mediaType = ref.str("mediaType") ?: "image/png",
                width = (ref.long("width") ?: 1L).toInt().coerceAtLeast(1),
                height = (ref.long("height") ?: 1L).toInt().coerceAtLeast(1),
                bytes = ref.long("bytes") ?: 0L,
            )
        }
        return out
    }
}

private fun <E> PersistentList<E>.add(e: E): PersistentList<E> = mutate { it.add(e) }
