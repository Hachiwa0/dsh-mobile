package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.HostMetricsProjection
import cloud.chii.dshmobile.store.StatsSource
import cloud.chii.dshmobile.store.resolvedStats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostMetricsProjectionTest {
    private fun frame(raw: String) = Json.parseToJsonElement(raw) as JsonObject
    private val stats = """{"turns":2,"steps":3,"llmMs":4100,"toolMs":100,"ttftMs":400,"ttftSteps":2,"decodeMs":3100,"decodeTokens":300}"""
    private val breakdown = """{"systemTokens":100,"toolsTokens":40,"messageTokens":200}"""

    @Test fun `follow snapshot seeds host values and control changes replace them`() {
        val m = HostMetricsProjection()
        m.followSnapshot(frame("""{"type":"snapshot","projections":{"asOfSeq":10,"values":{"sessionStats":$stats,"contextBreakdown":$breakdown}}}"""))
        assertEquals(2, m.stats?.turns)
        assertEquals(2, m.stats?.ttftSteps)
        assertEquals(3100L, m.stats?.decodeMs)
        assertEquals(40L, m.breakdown?.toolsTokens)
        m.controlFrame(frame("""{"type":"projection","sessionId":"s","seq":11,"changes":[{"key":"sessionStats","val":{"turns":3,"steps":4,"llmMs":5000,"toolMs":300,"ttftMs":500,"ttftSteps":3,"decodeMs":4000,"decodeTokens":400}}]}"""), "s")
        assertEquals(3, m.stats?.turns)
        assertEquals(40L, m.breakdown?.toolsTokens)
    }

    @Test fun `older control baseline cannot override newer follow snapshot`() {
        val m = HostMetricsProjection()
        m.followSnapshot(frame("""{"type":"snapshot","projections":{"asOfSeq":20,"values":{"sessionStats":$stats,"contextBreakdown":$breakdown}}}"""))
        m.controlFrame(frame("""{"type":"baseline","value":{"projections":{"s":{"asOfSeq":10,"values":{"sessionStats":{"turns":0,"steps":0,"llmMs":0,"toolMs":0,"ttftMs":0,"ttftSteps":0,"decodeMs":0,"decodeTokens":0}}}}}}"""), "s")
        assertEquals(2, m.stats?.turns)
        m.controlFrame(frame("""{"type":"projection","sessionId":"other","seq":21,"changes":[{"key":"contextBreakdown","val":{"systemTokens":1,"toolsTokens":2,"messageTokens":3}}]}"""), "s")
        assertEquals(40L, m.breakdown?.toolsTokens)
        m.reset()
        assertNull(m.stats)
        assertNull(m.breakdown)
    }

    @Test fun `malformed values do not replace valid projections`() {
        val m = HostMetricsProjection()
        m.followSnapshot(frame("""{"type":"snapshot","projections":{"asOfSeq":1,"values":{"sessionStats":$stats}}}"""))
        m.controlFrame(frame("""{"type":"projection","sessionId":"s","seq":2,"changes":[{"key":"sessionStats","val":{"turns":-1}},{"key":"contextBreakdown","val":{"systemTokens":4}}]}"""), "s")
        assertEquals(2, m.stats?.turns)
        assertNull(m.breakdown)
    }

    // ---- U7：seq 去重 ----

    @Test fun `stale seq changes are dropped but same-seq replay overwrites`() {
        val m = HostMetricsProjection()
        m.followSnapshot(frame("""{"type":"snapshot","projections":{"asOfSeq":10,"values":{"sessionStats":$stats}}}"""))
        // 更旧 seq 的迟到帧 → 丢弃（seq 去重：< statsSeq 一律拒绝）
        m.controlFrame(frame("""{"type":"projection","sessionId":"s","seq":5,"changes":[{"key":"sessionStats","val":{"turns":1,"steps":1,"llmMs":1,"toolMs":1,"ttftMs":1,"ttftSteps":1,"decodeMs":1,"decodeTokens":1}}]}"""), "s")
        assertEquals(2, m.stats?.turns)
        // 同 seq 重放 → 允许覆盖（现行语义：同 seq 后写胜出，值以最新投递为准，不累加）
        m.controlFrame(frame("""{"type":"projection","sessionId":"s","seq":10,"changes":[{"key":"sessionStats","val":{"turns":9,"steps":9,"llmMs":9,"toolMs":9,"ttftMs":9,"ttftSteps":9,"decodeMs":9,"decodeTokens":9}}]}"""), "s")
        assertEquals(9, m.stats?.turns)
        // 更新 seq → 正常生效
        m.controlFrame(frame("""{"type":"projection","sessionId":"s","seq":11,"changes":[{"key":"sessionStats","val":{"turns":4,"steps":5,"llmMs":6,"toolMs":7,"ttftMs":8,"ttftSteps":9,"decodeMs":10,"decodeTokens":11}}]}"""), "s")
        assertEquals(4, m.stats?.turns)
    }

    // ---- U7：来源显式化（resolvedStats 纯函数：host → local → host 切换） ----

    private val localStats = cloud.chii.dshmobile.domain.SessionStatsView(1, 1, 100, 0, 10, 0, 0, 100)

    @Test fun `resolved stats reports local fallback while host is absent`() {
        val (stats, source) = resolvedStats(null, localStats)
        assertEquals(StatsSource.LocalFallback, source)
        assertEquals(1, stats?.turns)
        assertNull(resolvedStats(null, null).second) // 两者皆空 → 无来源
    }

    @Test fun `resolved stats flips host - local - host and always prefers host values`() {
        val host = Json.parseToJsonElement(stats).let { it as JsonObject }.let {
            cloud.chii.dshmobile.domain.SessionStatsView(
                turns = 2, steps = 3, llmMs = 4100, toolMs = 100,
                decodeTokens = 300, ttftMs = 400, ttftSteps = 2, decodeMs = 3100,
            )
        }
        // 宿主接通 → Host，数值口径不变（宿主优先）
        val (s1, src1) = resolvedStats(host, localStats)
        assertEquals(cloud.chii.dshmobile.store.StatsSource.Host, src1)
        assertEquals(2, s1?.turns)
        // 宿主断开（reset）→ 本地兜底
        val (s2, src2) = resolvedStats(null, localStats)
        assertEquals(StatsSource.LocalFallback, src2)
        assertEquals(1, s2?.turns)
        // 宿主恢复 → 回到 Host
        val (s3, src3) = resolvedStats(host, localStats)
        assertEquals(cloud.chii.dshmobile.store.StatsSource.Host, src3)
        assertEquals(3, s3?.steps)
    }
}
