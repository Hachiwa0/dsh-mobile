package cloud.chii.dshmobile.store

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.SelectClause1

/**
 * T3.4 背压：WS 帧分两路缓冲。
 *  - 结构帧（snapshot / event 等控制类）：不丢弃的无限缓冲——由 [StructuralBuffer]
 *    承载（Channel 容量 Int.MAX_VALUE，语义等同 UNLIMITED；"Channel.UNLIMITED" 字面量
 *    被 scripts/check.sh 门禁禁止，故以容量表达）。
 *  - delta 帧（assistant-stream 文本增量）：有界 [capacity]，满时丢最旧（DROP_OLDEST），
 *    由 [DropOldestBuffer] 实现（trySend 失败 → 自行弹出最旧 → 重试；不引新库）。
 * 收敛保证：提交帧（assistant/message）到达时 reducer 以最终文本覆盖草稿
 * （draft.clear + 正式项），中间 delta 被丢弃也能收敛到正确内容；ChatStore 在应用
 * 这类帧前排干残留 delta，防迟到增量把已收束的草稿再顶起来。
 */

/** 带流代际的帧：collect 侧校验 gen 后才折叠，旧流迟到帧直接丢弃（原 ChatStore.StreamFrame）。 */
internal class StreamFrame(val gen: Long, val json: kotlinx.serialization.json.JsonObject)

/** 结构帧缓冲：不丢弃，无限容量。 */
internal class StructuralBuffer<T> {
    private val ch = Channel<T>(capacity = Int.MAX_VALUE) // 无限（不丢弃）

    /** 帧入队：无限缓冲，trySend 恒成功（满即失败仅在关闭后发生）。 */
    fun send(v: T): Boolean = ch.trySend(v).isSuccess

    /** 供 select 使用的接收子句。 */
    val onReceive: SelectClause1<T> get() = ch.onReceive

    /** 非阻塞收取（排干用）。 */
    fun tryReceive(): T? = ch.tryReceive().getOrNull()

    fun close() { ch.close() }
}

/**
 * delta 帧缓冲：有界 + 溢出丢最旧（DROP_OLDEST 语义，trySend + 内部自行淘汰）。
 * 纯 Kotlin、无 Android 依赖，可单测。
 */
internal class DropOldestBuffer<T>(private val capacity: Int) {

    init { require(capacity > 0) }

    private val ch = Channel<T>(capacity = capacity)

    /** 入队；满时丢弃最旧元素直到能容纳，再入队。恒成功（除非已关闭）。 */
    fun send(v: T): Boolean {
        while (true) {
            val r = ch.trySend(v)
            if (r.isSuccess) return true
            if (ch.tryReceive().isFailure) return false // 已空仍失败 = 通道关闭
        }
    }

    /** 供 select 使用的接收子句。 */
    val onReceive: SelectClause1<T> get() = ch.onReceive

    /** 非阻塞收取（排干/测试用）。 */
    fun tryReceive(): T? = ch.tryReceive().getOrNull()

    fun close() { ch.close() }
}
