package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull

/**
 * 任务 1.4（审计方案 §5 阶段 1.4 修流式协议）：assistant-stream 的 start/end/chunk
 * 分代处理与 snapshot.assistantStream 恢复 —— 以 [SessionReducer] 扩展函数实现
 * （类体已超行数红线，新逻辑拆到这里，做法同 SessionReducerEvents.kt）。
 *
 * wire 结构依据（原生源码实证）：
 *  - 帧类型     dsh-api-session-controller/src/types.ts:523-556
 *      start : {type:'start', attemptId, revision, startedAfterSeq, turn, step}
 *      chunk : {type:'chunk', attemptId, revision, index, time, chunk:{…}}
 *      end   : {type:'end', attemptId, revision, index, outcome:
 *               {kind:'committed', eventType:'assistant/message'|'assistant/attempt', seq}
 *               | {kind:'abandoned'}}
 *  - baseline   dsh-api-session-controller/src/types.ts:500-518
 *      assistantStream: {revision, activeAttempt?: {attemptId, startedAfterSeq, turn,
 *        step, nextIndex, stream: JsonValue[]（紧凑记录，见下方展开规则）}}
 *  - 消费顺序参照 native client dsh-api-session-controller/src/client/sessions/
 *    assistant-stream.ts 的 acceptFrame/replace：start 开启尝试；chunk 必须命中
 *    当前尝试且 index 等于 nextIndex，否则丢弃；end 结算。
 *
 * 紧凑记录展开规则（dsh-llm lib/types/assistant-stream.ts AssistantStreamRecord，
 * 已用 expandAssistantStream 实证输出形态；时间字段对草稿显示无意义，不展开）：
 *  - text-chunks      {time0, index, dt, texts[]}      → texts 逐条 text-delta（块号同 index）
 *  - reasoning-chunks 同上                              → reasoning-delta
 *  - tool-call-chunks {time0, index, dt, id, name?, args[]}
 *        → args 逐条 tool-call-delta（id/name 随每条重复）
 *  - chunk            {time, chunk:{…}}                → 原样透传单个原始 chunk
 */

// ==================== 分代守卫规则（任务 1.4 验收要点） ====================
// 1. chunk 帧带 attemptId 时：必须等于当前 streamAttemptId —— 不等（含尚未见到 start、
//    或 end 后迟到的旧尝试帧）一律丢弃；attemptId 缺失的旧 wire 兼容帧走无守卫旧路径。
// 2. revision 严格递增：frame.revision 小于当前 streamRevision 即乱序/重复帧，丢弃；
//    接受后推进 streamRevision。
// 3. 稠密位置对齐：frame.index 必须等于 streamNextIndex（snapshot 恢复时取 activeAttempt
//    的 nextIndex，start 时从 0 起），不等于即中间有帧丢失，丢弃（native 为 rebaseline，
//    移动端无重开连接手段，降级为丢弃该帧，等待后续帧继续错位丢弃，end 到来时结算）。
// 4. end 缺失但新 start 到来：start 无条件开启新代（旧草稿废弃清空），等价 native 的
//    「start 仅在无活跃尝试时接受，否则重开基线」的收束语义。
// 5. 结算落盘路径保持不变：committed 的正式提交仍由 assistant/message 事件分支完成
//    （SessionReducer.onEvent 既有逻辑：清草稿、落 ChatItem.Assistant），end 帧只负责
//    清草稿收束（abandoned 时 assistant/message 不会来，由 end 兜底清空，不再显示幻影草稿）。

/** assistant-stream 帧入口（SessionReducer.applyFrame 的 "assistant-stream" 分支委托至此）。 */
internal fun SessionReducer.onStreamFrame(frame: JsonObject): ApplyResult {
    val attemptId = frame.str("attemptId")
    return when (frame.str("type")) {
        "start" -> onStreamStart(attemptId, frame)
        "end" -> onStreamEnd(attemptId, frame)
        "chunk" -> {
            if (!chunkPassesGenerationGuard(attemptId, frame)) return ApplyResult.NONE
            val chunk = frame["chunk"].obj() ?: return ApplyResult.NONE
            applyStreamChunk(chunk)
        }
        else -> ApplyResult.NONE
    }
}

/** start：开启新流式代。旧草稿（end 缺失的上一尝试）无条件废弃清空。 */
private fun SessionReducer.onStreamStart(attemptId: String?, frame: JsonObject): ApplyResult {
    if (attemptId == null) return ApplyResult.NONE
    if (draft.isNotEmpty()) draft.clear() // end 缺失但有新 start：旧草稿废弃
    streamAttemptId = attemptId
    streamRevision = frame.long("revision") ?: -1L
    streamNextIndex = 0L // chunk 帧稠密位置从 0 起（native nextIndex 初值）
    return ApplyResult.FRAME
}

/** end：结算收束。草稿提交由 assistant/message 事件负责（committed），此处只清草稿与分代状态。 */
private fun SessionReducer.onStreamEnd(attemptId: String?, frame: JsonObject): ApplyResult {
    // attemptId 不匹配（旧尝试的迟到 end）不误清新代草稿
    if (attemptId == null || attemptId != streamAttemptId) return ApplyResult.NONE
    draft.clear()
    clearStreamGeneration()
    // outcome.committed.seq 的正式项由 assistant/message 事件落盘（既有路径，不在此重复提交）
    return ApplyResult.FRAME
}

/**
 * chunk 分代守卫：通过返回 true（并推进 revision/nextIndex 水位），不通过返回 false。
 * attemptId 缺失 = 旧 wire 兼容帧，无条件通过（既有单测与旧抓包回放不受影响）。
 */
private fun SessionReducer.chunkPassesGenerationGuard(attemptId: String?, frame: JsonObject): Boolean {
    if (attemptId == null) return true
    // 规则 1：尝试不匹配（未 start / 已 end / 旧尝试）→ 丢弃
    if (attemptId != streamAttemptId) return false
    // 规则 2：revision 单调 —— 旧 revision 乱序帧丢弃；接受后推进
    val rev = frame.long("revision")
    if (rev != null) {
        if (rev < streamRevision) return false
        streamRevision = rev
    }
    // 规则 3：稠密位置对齐 —— frame.index 不等于期望位置即丢帧
    val idx = frame.long("index")
    if (idx != null) {
        if (idx != streamNextIndex) return false
        streamNextIndex = idx + 1
    }
    return true
}

/** 单个流式 chunk（内层 payload）折叠进草稿 —— 与改造前的 chunk 分支语义一致。 */
private fun SessionReducer.applyStreamChunk(chunk: JsonObject): ApplyResult {
    return when (chunk.str("type")) {
        "text-delta" -> { draftAppend(chunk, "text", chunk.str("text").orEmpty()); ApplyResult.FRAME }
        "reasoning-delta" -> { draftAppend(chunk, "reasoning", chunk.str("text").orEmpty()); ApplyResult.FRAME }
        "tool-call-delta" -> {
            val idx = (chunk.long("index") ?: 0L).toInt()
            val acc = draft.getOrPut(idx)  { SessionReducer.DraftAcc("tool") }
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

/**
 * 最近一次请求的 prompt 规模（= 压力），口径同 ContextPressureProjection.pressureTokens。
 * 批 3 自 SessionReducer.kt 原样外迁（同主题 usage 折叠；`contextUsed` 字段随写点 internal 化，
 * 行为逐字一致，纯移动零逻辑改动）。
 */
internal fun SessionReducer.updateContext(u: JsonObject) {
    val input = u.long("inputTokens") ?: 0L
    val read = u.long("cacheReadTokens") ?: 0L
    val write = u.long("cacheWriteTokens") ?: 0L
    if (input + read + write > 0) contextUsed = input + read + write
}

private fun SessionReducer.draftAppend(chunk: JsonObject, kind: String, text: String) {
    val idx = (chunk.long("index") ?: 0L).toInt()
    val acc = draft.getOrPut(idx)  { SessionReducer.DraftAcc(kind) }
    if (acc.kind != kind) return
    acc.sb.append(text)
}

// ==================== snapshot.assistantStream 恢复（中途进入不再空白） ====================

/**
 * 消费 follow 首帧 snapshot 的 assistantStream baseline：若含 activeAttempt（对端仍有
 * 正在生成的尝试），把已生成的紧凑 stream 记录展开进草稿 —— 进入会话立即可见已生成
 * 部分；后续实时 chunk 帧经分代守卫（attemptId 匹配、revision/nextIndex 接续）继续追加。
 * baseline 缺失或无 activeAttempt 时不动分代状态（保持既有行为）。
 */
internal fun SessionReducer.restoreStreamFromSnapshot(baseline: JsonObject?) {
    // 快照权威：先清分代水位（无 activeAttempt 的快照意味着无活跃尝试，旧水位不得残留）
    clearStreamGeneration()
    if (baseline == null) return
    val attempt = baseline["activeAttempt"].obj() ?: return
    val attemptId = attempt.str("attemptId") ?: return
    draft.clear()
    streamAttemptId = attemptId
    streamRevision = baseline.long("revision") ?: -1L
    streamNextIndex = attempt.long("nextIndex") ?: 0L
    for (rec in (attempt["stream"] as? JsonArray).orEmpty()) {
        val o = rec as? JsonObject ?: continue
        expandStreamRecord(o)
    }
}

/** 单条紧凑记录展开进草稿（形态实证见文件头注释）。 */
private fun SessionReducer.expandStreamRecord(rec: JsonObject) {
    when (rec.str("type")) {
        "text-chunks" -> {
            val idx = (rec.long("index") ?: 0L).toInt()
            val acc = draft.getOrPut(idx)  { SessionReducer.DraftAcc("text") }
            for (t in rec.stringList("texts")) acc.sb.append(t)
        }
        "reasoning-chunks" -> {
            val idx = (rec.long("index") ?: 0L).toInt()
            val acc = draft.getOrPut(idx)  { SessionReducer.DraftAcc("reasoning") }
            for (t in rec.stringList("texts")) acc.sb.append(t)
        }
        "tool-call-chunks" -> {
            val idx = (rec.long("index") ?: 0L).toInt()
            val acc = draft.getOrPut(idx)  { SessionReducer.DraftAcc("tool") }
            rec.str("id")?.let { acc.callId = it }
            rec.str("name")?.let { acc.toolName = it }
            for (a in rec.stringList("args")) acc.sb.append(a)
        }
        "chunk" -> rec["chunk"].obj()?.let { applyStreamChunk(it) } // 原始单 chunk 透传
        else -> { /* 未知记录形态静默跳过（快照恢复尽力而为） */ }
    }
}

/** JsonArray 的字符串成员列表（缺失/非字符串成员跳过）。 */
private fun JsonObject.stringList(name: String): List<String> =
    (this[name] as? JsonArray).orEmpty().mapNotNull { e ->
        (e as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    }
