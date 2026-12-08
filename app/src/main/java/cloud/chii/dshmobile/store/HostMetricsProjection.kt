package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.domain.ContextBreakdownView
import cloud.chii.dshmobile.domain.SessionStatsView
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Session projections excluded from session/list summaries; follow and control carry exact values. */
internal class HostMetricsProjection {
    var stats: SessionStatsView? = null
        private set
    var breakdown: ContextBreakdownView? = null
        private set
    private var statsSeq = -1L
    private var breakdownSeq = -1L

    fun reset() {
        stats = null
        breakdown = null
        statsSeq = -1
        breakdownSeq = -1
    }

    fun followSnapshot(frame: JsonObject) {
        if (frame.str("type") != "snapshot") return
        val block = frame["projections"].obj() ?: return
        baseline(block)
    }

    fun controlFrame(frame: JsonObject, sessionId: String) {
        when (frame.str("type")) {
            "baseline" -> frame["value"].obj()?.get("projections").obj()
                ?.get(sessionId).obj()?.let(::baseline)
            "projection" -> {
                if (frame.str("sessionId") != sessionId) return
                val seq = frame.long("seq") ?: return
                for (entry in (frame["changes"] as? JsonArray).orEmpty()) {
                    val change = entry as? JsonObject ?: continue
                    apply(change.str("key"), change["val"].obj(), seq)
                }
            }
        }
    }

    private fun baseline(block: JsonObject) {
        val seq = block.long("asOfSeq") ?: return
        val values = block["values"].obj() ?: return
        apply("sessionStats", values["sessionStats"].obj(), seq)
        apply("contextBreakdown", values["contextBreakdown"].obj(), seq)
    }

    private fun apply(key: String?, value: JsonObject?, seq: Long) {
        when (key) {
            "sessionStats" -> {
                if (seq < statsSeq) return
                val parsed = value?.let(::parseStats) ?: return
                stats = parsed
                statsSeq = seq
            }
            "contextBreakdown" -> {
                if (seq < breakdownSeq) return
                val parsed = value?.let(::parseBreakdown) ?: return
                breakdown = parsed
                breakdownSeq = seq
            }
        }
    }

    private fun parseStats(v: JsonObject): SessionStatsView? {
        val turns = v.long("turns")?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt() ?: return null
        val steps = v.long("steps")?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt() ?: return null
        val llmMs = v.long("llmMs")?.takeIf { it >= 0 } ?: return null
        val toolMs = v.long("toolMs")?.takeIf { it >= 0 } ?: return null
        val decodeTokens = v.long("decodeTokens")?.takeIf { it >= 0 } ?: return null
        val ttftMs = v.long("ttftMs")?.takeIf { it >= 0 } ?: return null
        val ttftSteps = v.long("ttftSteps")?.takeIf { it >= 0 && it <= Int.MAX_VALUE }?.toInt() ?: return null
        val decodeMs = v.long("decodeMs")?.takeIf { it >= 0 } ?: return null
        return SessionStatsView(turns, steps, llmMs, toolMs, decodeTokens, ttftMs, ttftSteps, decodeMs)
    }

    private fun parseBreakdown(v: JsonObject): ContextBreakdownView? {
        val system = v.long("systemTokens")?.takeIf { it >= 0 } ?: return null
        val tools = v.long("toolsTokens")?.takeIf { it >= 0 } ?: return null
        val messages = v.long("messageTokens")?.takeIf { it >= 0 } ?: return null
        return ContextBreakdownView(system, tools, messages)
    }
}

