package cloud.chii.dshmobile.model

import androidx.compose.runtime.Immutable

/**
 * 用量模型。真源与语义（均经 05-projections.mjs 探针核实，0.2.2-rc.5）：
 *  - 累计 = follow 快照 projections.values.tokenUsage（全量日志基线，asOfSeq）
 *          + 其后每条 assistant/message 事件的 data.usage 折叠（seq > asOfSeq，不重复）。
 *  - 字段：uncachedInputTokens / cacheReadTokens / cacheWriteTokens / outputTokens。
 *  - 缓存命中率 = cacheRead / (uncachedInput + cacheRead)，口径同 Web 端 formatCacheHitPercent。
 */
@Immutable
data class Usage(
    val uncachedInput: Long = 0,
    val cacheRead: Long = 0,
    val cacheWrite: Long = 0,
    val output: Long = 0,
) {
    val promptTokens: Long get() = uncachedInput + cacheRead + cacheWrite
    val totalTokens: Long get() = promptTokens + output

    /** 无 prompt 输入时为 null（Web 端返回 null 同款） */
    val cacheHitPercent: Double?
        get() = (uncachedInput + cacheRead).takeIf { it > 0 }?.let { cacheRead * 100.0 / it }

    operator fun plus(o: Usage) = Usage(
        uncachedInput + o.uncachedInput,
        cacheRead + o.cacheRead,
        cacheWrite + o.cacheWrite,
        output + o.output,
    )

    companion object {
        val ZERO = Usage()

        /** 单次请求用量（assistant/message data.usage / 流式 usage chunk：{inputTokens, outputTokens, totalTokens, cacheReadTokens}） */
        fun fromRequest(input: Long, output: Long, cacheRead: Long, cacheWrite: Long = 0) =
            Usage(uncachedInput = input, cacheRead = cacheRead, cacheWrite = cacheWrite, output = output)
    }
}

/**
 * 上下文占用（token-meter ContextPressureProjection 投影：{pressureTokens, projectedTokens, contextWindow}）。
 * 显示口径用"下一次请求预计占用"（projectedTokens），与 Web 端一致；window 缺失时只显示绝对值。
 */
@Immutable
data class ContextPressure(val used: Long, val window: Long?) {
    val percent: Double? get() = window?.takeIf { it > 0 }?.let { used * 100.0 / it }
}
