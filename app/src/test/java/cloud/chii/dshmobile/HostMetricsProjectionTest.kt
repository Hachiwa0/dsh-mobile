package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.HostMetricsProjection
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
}
