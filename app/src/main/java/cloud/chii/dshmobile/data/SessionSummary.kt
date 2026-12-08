package cloud.chii.dshmobile.data

import cloud.chii.dshmobile.model.Usage
import kotlinx.serialization.json.JsonObject

/**
 * 会话列表条目（session/list value.items，投影里带 title/tokenUsage/modelSelection）。
 * A1/A3/A4（原生对标差异 §0/§1）：补解析 origin/parentSessionId/cwd ——
 * wire 事实：{agentAvailable, formatStatus?, sessionId, updatedAt, running, blank,
 * parentSessionId?, origin?('subagent'), cwd?, projections?}
 * （dsh-api-session-controller/src/types.ts:154）。
 */
data class SessionSummary(
    val sessionId: String,
    val title: String?,
    val updatedAt: Long,
    val running: Boolean,
    val blank: Boolean,
    val usage: Usage?,
    val model: String?,
    /** 'subagent' = 子智能体会话（列表隐藏，tree.ts sessionVisible） */
    val origin: String? = null,
    /** 父会话 id（origin=='subagent' 时携带；A8 子智能体计数按它归父） */
    val parentSessionId: String? = null,
    /** 会话工作目录（A3 分组兜底 / A4 标题兜底的 basename 来源） */
    val cwd: String? = null,
    val agentPreset: String? = null,
)

/** session/list 条目 → SessionSummary */
fun parseSessionSummary(o: JsonObject): SessionSummary {
    val p = o["projections"].obj()?.get("values").obj()
    val t = p?.get("tokenUsage").obj()
    return SessionSummary(
        sessionId = o.str("sessionId").orEmpty(),
        title = p?.str("title"),
        updatedAt = o.long("updatedAt") ?: 0L,
        running = o.bool("running") ?: false,
        blank = o.bool("blank") ?: false,
        usage = t?.let {
            Usage(
                uncachedInput = it.long("uncachedInputTokens") ?: 0,
                cacheRead = it.long("cacheReadTokens") ?: 0,
                cacheWrite = it.long("cacheWriteTokens") ?: 0,
                output = it.long("outputTokens") ?: 0,
            )
        },
        model = (p?.get("modelSelection").obj()?.get("next").obj()
            ?: p?.get("modelSelection").obj()?.get("lastUsed").obj())?.str("model"),
        origin = o.str("origin"),
        parentSessionId = o.str("parentSessionId"),
        cwd = o.str("cwd"),
        agentPreset = p?.str("agentPreset"),
    )
}
