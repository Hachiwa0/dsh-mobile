package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.SessionReducer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostTurnClockTest {
    private fun frame(raw: String) = Json.parseToJsonElement(raw) as JsonObject

    @Test fun `running clock uses turn start event time and survives follow snapshot`() {
        val r = SessionReducer("s")
        r.applyFrame(frame("""{"type":"snapshot","hasMore":false,"projections":{"asOfSeq":2,"values":{}},"records":[{"type":"event","event":{"seq":1,"type":"turn/start","time":1733655200000,"data":{"turn":7}}}]}"""))
        assertEquals(1733655200000L, r.meta().runningSinceMs)
        r.applyFrame(frame("""{"type":"event","event":{"seq":2,"type":"turn/end","time":1733655203000,"data":{"turn":7}}}"""))
        assertNull(r.meta().runningSinceMs)
    }

    /** U7/E4：(a) 契约锁定——turn/start 事件级 time 即权威计时起点，壁钟只在缺 time 时兜底。 */
    @Test fun `turn start data level time is also honored as authoritative clock`() {
        val r = SessionReducer("s")
        r.applyFrame(frame("""{"type":"event","event":{"seq":1,"type":"turn/start","data":{"turn":3,"time":1733655199000}}}"""))
        assertEquals(1733655199000L, r.meta().runningSinceMs)
    }
}
