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
import kotlinx.serialization.json.JsonObject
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
    // 任务 1.5：internal 化 —— SessionReducerTurn.kt 的 onUserMessage 扩展要读 running（steering 判定）
    internal var running = false
    private var baselineUsage: Usage? = null
    private var extraUsage = Usage.ZERO
    private var baselineAsOf = -1L
    private var window: Long? = null
    // internal（批 3 A6 行数红线）：唯一写点 updateContext 外迁 SessionReducerStream.kt
    //（extension 需访问），语义不变
    internal var contextUsed: Long? = null

    /** 已应用的最后事件 seq（去重：重连重放/快照 records 不重复折叠）。 */
    private var lastSeq = -1L

    // ---- 历史分页水位（§8.3）：快照 hasMore → 是否还有更早；oldestSeq → session/page 的 beforeSeq ----
    // 任务 1.5：internal 化 —— addOlder 外迁至 SessionReducerHistory.kt（扩展函数需读写水位）
    internal var hasMoreOlder = false
    internal var oldestSeq = -1L

    // ---- 乐观发送（§8.2）：与 items 并行的发送管线，事件确认后移除（见 domain/Outgoing.kt）----
    // internal（批 3 行数红线）：restoreOutgoings 外迁 Outgoing.kt（扩展需访问），语义不变
    internal var outgoings: PersistentList<OutgoingMessage> = persistentListOf()

    // ---- 流式草稿（TailState）----
    // 任务 1.4：internal 化 —— assistant-stream 的 start/end/chunk 分代守卫与 snapshot
    // 恢复逻辑拆到 domain/SessionReducerStream.kt 扩展文件（做法同 SessionReducerEvents.kt）
    internal class DraftAcc(val kind: String) {
        val sb = StringBuilder()
        var toolName = ""
        var callId = ""
    }
    internal val draft = LinkedHashMap<Int, DraftAcc>()

    // ---- 任务 1.4 流式分代状态（守卫逻辑见 SessionReducerStream.kt）----
    // 当前流式尝试（wire 帧 attemptId，dsh-api-session-controller/src/types.ts:523 起）；
    // streamRevision 是该尝试最新已接受帧的 revision（严格递增，旧帧丢弃）；
    // streamNextIndex 是下一个 chunk 帧的稠密位置（native client/sessions/assistant-stream.ts
    // 的 nextIndex 口径，frame.index 不等于它即乱序丢弃）。
    internal var streamAttemptId: String? = null
    internal var streamRevision = -1L
    internal var streamNextIndex = 0L

    // ---- B3 回合归属/计时：turn/start 记 epoch ms（B6 runningSinceMs），turn/end 折叠本回合工具行 ----
    private var turnStartAt: Long? = null
    private var lastSeenTurn: Long? = null

    // ---- 卡4（p92-steps）：两个存值设置的折叠决策入参（ChatStore 从 store.UiPrefs 映射写入；
    // domain 不 import store 层，默认值 = AfterReply/All 即 golden 回放的既有行为，快照不变）----
    /** 工作步骤收起时机（ui_step_collapse），见 [CollapseMode] 注释的原生对照。 */
    var collapseMode: CollapseMode = CollapseMode.AfterReply
    /** 收起后显示的回复（ui_step_reply_filter），见 [ReplyFilterMode] 注释的原生对照。 */
    var replyFilter: ReplyFilterMode = ReplyFilterMode.All

    /**
     * 反馈修复卡 3（对标原生 presentation-policy.ts foldCompletedTurns）：
     * 简洁/标准档 foldCompletedTurns=true——已完成的回合其全部过程行（bash/skill/read/
     * search 等工具行）都是 turn-process 组成员，回合末收组且组收起（成员行整体隐藏，
     * 只显示组标题 + 最终回复）；展开组才可见工具行。Detailed（原生 stepGrouping='history'）
     * 同样折叠历史回合。此开关开启时覆盖 ui_step_collapse=Manual 的「保留展开」行为
     * （Manual 语义让位于原生的「已完成回合必须收起」）。
     */
    var foldCompletedTurns: Boolean = true

    /**
     * 卡4：turn → 该回合 assistant/message 的 seq 表（foldTurn 按 replyFilter 搬移助手回复
     * 用）。原生 assistant/message 事件带 data.turn（dsh-client-ui-chat turn-process.ts:43
     * eventTurn 即读它）；缺失时回落 lastSeenTurn。reset/快照重置时清空。
     */
    internal val assistantSeqsByTurn = mutableMapOf<Long, MutableList<Long>>()

    /**
     * 任务 1.3：本回合是否已有用户消息落面（steering 判定用）——turn 进行中再次到来的
     * source.kind=user 消息是插话（对标原生 message.ts:96-117 的 steering 推导：
     * 同一 turn 内第一条用户消息是普通 user，其余是 steering）。
     */
    internal var turnUserSeen = false

    // ---- A8/A2（指导书批 3）：自造节点降噪与实卡聚合状态 ----
    // 甲类（IMAGE_OFFLOAD）：不落 transcript 行，一次性提示经本流桥接（ChatStore → chatNotice）。
    val transientNotice = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    // A2.1：同 turn 重试链聚合表（turn → 尝试列表），读写见 SessionReducerEvents.kt。
    internal val pendingRetries = LinkedHashMap<Long, MutableList<ChatItem.RetryAttempt>>()

    // A5：workspace/changes 待拉取坐标表（turn → 事件 seq）与已落权威卡的 turn 集合，
    // 读写见 SessionReducerChanges.kt（事件只带 {turn}，清单由 ChatStore 旁路经
    // api/changes.summary 拉回后 applyChangesSummary 落权威卡）。
    internal val pendingChangesAnnouncements = LinkedHashMap<Long, Long>()
    internal val authoritativeTurns: MutableSet<Long> = mutableSetOf()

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
    // 元素类型 PendingCompaction 外迁至 SessionReducerParsers.kt（任务 1.5 纯函数外迁）；
    // internal（任务 1.5）：配对/回填逻辑在 SessionReducerTurn.kt 与 SessionReducerHistory.kt
    internal val pendingCompactions = LinkedHashMap<String, PendingCompaction>()

    /**
     * 卡2：checkpoint 先到、summary 晚到时的「待回填 marker」登记表（compactionId → marker seq）。
     * summary 到达时若存在未配对 marker，原位回填计数/tokens/摘要（事件时间顺序无关）。
     * internal（任务 1.5）：回填逻辑外迁 SessionReducerTurn.kt，历史页配对在 SessionReducerHistory.kt。
     */
    internal val markersAwaitingSummary = LinkedHashMap<String, Long>()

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

    /** _items 变更后同步投影（双写）。internal（任务 1.5）：addOlder 外迁后由扩展文件收口调用。 */
    internal fun syncNodes() {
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
        runningSinceMs = turnStartAt,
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
        assistantSeqsByTurn.clear() // 卡4：助手 seq 表随整段重置清空
        clearStats()
        pendingCompactions.clear()
        markersAwaitingSummary.clear()
        // 乐观项随整段重置清空；重连由 VM 走新实例 + restoreOutgoings 搬运（§8.3 不丢已显示消息）
        outgoings = persistentListOf()
        draft.clear()
        clearStreamGeneration() // 任务 1.4：分代状态随整段重置清空
        syncNodes() // 任务 1.1 双写：整段清空后投影同步为空
    }

    /** 任务 1.4：清空流式分代状态（reset 与 end 帧结算共用，实现见 SessionReducerStream.kt）。 */
    internal fun clearStreamGeneration() {
        streamAttemptId = null
        streamRevision = -1L
        streamNextIndex = 0L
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

    /** mux item value：{type:'snapshot'|'event'|'assistant-stream', …} */
    fun applyFrame(value: JsonObject): ApplyResult {
        val result = when (value["type"]?.jsonPrimitive?.contentOrNull) {
            "snapshot" -> applySnapshot(value)
            "event" -> (value["event"] as? JsonObject)?.let { onEvent(it) } ?: ApplyResult.NONE
            "assistant-stream" -> (value["frame"] as? JsonObject)?.let { onStreamFrame(it) } ?: ApplyResult.NONE
            // 任务 1.4：start/end/chunk 分代守卫实现移至 SessionReducerStream.kt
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
        assistantSeqsByTurn.clear() // 卡4：助手 seq 表随快照重放清空
        pendingRetries.clear() // A2.1：重试聚合表随整段重置清空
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
        // 任务 1.4：消费 snapshot.assistantStream（{revision, activeAttempt:{stream,…}}）——
        // 中途进入正在生成的会话时立即恢复流式草稿（含已生成部分内容块），
        // 实现见 SessionReducerStream.kt；放在 records 折叠之后（record 里的
        // assistant/message 若已提交本尝试，则 activeAttempt 为空，自然无恢复）
        restoreStreamFromSnapshot(frame["assistantStream"].obj())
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
                    else -> onTriggerMessage(seq, d, sourceKind, statTime(ev, d)) // B5：trigger 行 / 注入类维持丢弃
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
                settleRetries(success = true) // A2.1：消息已提交 → 本 turn 重试链以「成功」收束
                statTime(ev, d)?.let { doneAt ->
                    if (statUseStepTiming) {
                        statStepLastMsgAt = doneAt // per-step：assistant/message 只记落点，step/end 结算
                    } else {
                        statTurnStartAt?.let { startedAt -> statLlmMs += (doneAt - startedAt).coerceAtLeast(0) }
                    }
                }
                val msg = d["message"].obj() ?: return ApplyResult.NONE
                // 卡4：登记本回合助手消息 seq（foldTurn 按 replyFilter 搬移非最终回复用；
                // wire 缺 turn 时回落 lastSeenTurn，两处皆缺则跳过登记）
                val at = d.long("turn") ?: lastSeenTurn
                at?.let { assistantSeqsByTurn.getOrPut(it) { mutableListOf() }.add(seq) }
                val blocks = parseContentBlocks(msg)
                // S3.6 §14.4：content 里的图片引用生成独立 AttachmentImage 项（不进 ContentBlock）
                val images = parseImageAttachments(msg, seq)
                if (blocks.isNotEmpty() || images.isNotEmpty() || draft.isNotEmpty()) {
                    val hadDraft = draft.isNotEmpty()
                    draft.clear()
                    // 图片-only 提交不落空 Assistant 项（hadDraft 时仍落一项以收束流式草稿）
                    if (blocks.isNotEmpty() || hadDraft) {
                        _items = _items.add(ChatItem.Assistant(key = "a$seq", blocks = blocks, turn = at))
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
                // A6 计划正文卡：exit_plan_mode 提交的计划全文落卡（正文持久源 = 入参 plan 字段，
                // 与原生 plan.ts submittedPlan 同口径；同 callId 幂等，快照重放不重复落卡）
                if (d.str("name") == "exit_plan_mode" && _items.none { it.key == "plan$callId" }) {
                    parseSubmittedPlan(callId, turn, d.str("arguments"))?.let { plan ->
                        _items = _items.add(plan)
                    }
                }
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
                // 卡4：ui_step_collapse=立即（Immediate）——每步完成即收进组，不等整回合
                //（对标原生运行中组 closed=false 的收组形态；安卓口径见 CollapseMode 注释）。
                // reason/durationMs 传 null：标题只出 done-title，不带「用时」（回合未结束）。
                if (collapseMode == CollapseMode.Immediate) {
                    tr.turn?.let { foldTurn(it, reason = null, durationMs = null) }
                }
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
                settleRetries(success = false) // A2.1：回合闭合仍有未收束重试链 → 以「失败」收束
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
                // 无可折叠行时维持 Frame（仅 running 标志变化）。
                // 卡4：ui_step_collapse 接线——Manual 档不自动收起，仍落组但 autoExpand=true
                //（保留展开，组头即手动折叠按钮）；AfterReply/Immediate 档维持回合末折叠
                //（Immediate 档的每步折叠在 tool/result 分支已先行收组）。
                val turnNo = d?.long("turn") ?: lastSeenTurn
                val folded = if (turnNo != null) {
                    foldTurn(turnNo, endReason(d), turnStartAt?.let { (endedAt - it).coerceAtLeast(0) })
                } else false
                // 任务 4.7：turn 尾变更文件卡（聚合口径见 SessionReducerDeliverables.kt；
                // 安卓无 turn-tail 挂载点 → reducer 在回合结束时产出，无可落路径不落卡）
                if (turnNo != null) emitTurnDeliverables(turnNo)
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

            // ---- 任务 1.3 分支（实现在 SessionReducerEvents.kt）。A8 决策后差异
            //（登记 docs/COVERAGE.md）：plan/mode、todo/write 分支删除（store 层投影承载）；
            // model/selection、permission/preset 仅同步 meta/静默；image/offload 改 notice。
            "goal/change" -> return onGoalChange(seq, ev["data"].obj())
            "system/message" -> return onSystemLikeMessage(seq, ev["data"].obj(), keyPrefix = "sys")
            "developer/message" -> return onSystemLikeMessage(seq, ev["data"].obj(), keyPrefix = "dev")
            "model/selection" -> return onModelSelection(seq, ev["data"].obj())
            "permission/preset" -> return onPermissionPreset(ev["data"].obj())
            "approval/asked" -> return onApprovalAsked(seq, ev["data"].obj())
            "approval/decided" -> return onApprovalDecided(ev["data"].obj())
            "assistant/attempt" -> return onAssistantAttempt(seq, ev["data"].obj())
            "llm/retry" -> return onLlmRetry(seq, ev["data"].obj())
            "image/offload" -> return onImageOffload(ev["data"].obj())
            "job/registered" -> return onJobRegistered(ev["data"].obj())
            "job/settled" -> return onJobSettled(ev["data"].obj())
            "schedule/change" -> return onScheduleChange(seq, ev["data"].obj())
            "subagent/catalog" -> return onSubagentCatalog(ev["data"].obj())
            // A5：workspace/changes 权威源——只登记坐标，清单由 ChatStore 旁路拉 summary
            "workspace/changes" -> return onWorkspaceChanges(seq, ev["data"].obj())
            else -> return ApplyResult.NONE // 未识别事件（含良性注入）静默跳过
        }
    }

    // 任务 1.4：onStreamFrame/draftAppend 移至 SessionReducerStream.kt（start/end 分代守卫）；
    // 批 3：updateContext（压力投影唯一写点）同主题外迁 SessionReducerStream.kt（usage 扩展）
}
