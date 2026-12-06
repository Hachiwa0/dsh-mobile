package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.applyStateFrame
import cloud.chii.dshmobile.store.parseSessionStateValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 指导书 B4 测试：session/observeState 帧解析纯函数 + 代际丢弃（旧代帧不落状态）。
 * 帧语义：mux item value 即原生 SessionState 全量替换本体
 * （dsh-api-session-controller/src/state/controller.ts:45-48）。
 */
class ObserveStateParseTest {

    private val sid = "sess-1"

    // ---- parseSessionStateValue：帧解析 ----

    @Test
    fun `解析全量 SessionState 帧`() {
        val el = Json.parseToJsonElement(
            """{"cursor":3,"active":true,"running":true,"queue":null,"pendingInput":["approval","question"]}""",
        ).jsonObject
        val s = parseSessionStateValue(el, sid)
        assertNotNull(s)
        assertEquals(sid, s!!.sessionId)
        assertEquals(true, s.running)
        assertEquals(listOf("approval", "question"), s.pendingInput)
    }

    @Test
    fun `空闲状态 pendingInput 为空列表`() {
        val el = Json.parseToJsonElement(
            """{"cursor":0,"active":false,"running":false,"queue":null,"pendingInput":[]}""",
        ).jsonObject
        val s = parseSessionStateValue(el, sid)!!
        assertEquals(false, s.running)
        assertEquals(emptyList<String>(), s.pendingInput)
    }

    @Test
    fun `缺 running 字段返回 null`() {
        val el = Json.parseToJsonElement("""{"cursor":1,"pendingInput":[]}""").jsonObject
        assertNull(parseSessionStateValue(el, sid))
    }

    @Test
    fun `pendingInput 非 JSON 元素被忽略`() {
        val el = Json.parseToJsonElement(
            """{"running":false,"pendingInput":["approval",7,null,"other"]}""",
        ).jsonObject
        // JsonNull（contentOrNull=null）被丢弃；JsonPrimitive（含数字字面量）保留其 content
        val s = parseSessionStateValue(el, sid)!!
        assertEquals(listOf("approval", "7", "other"), s.pendingInput)
    }

    // ---- applyStateFrame：代际丢弃 ----

    private val base = mapOf(
        sid to parseSessionStateValue(
            Json.parseToJsonElement("""{"running":false,"pendingInput":[]}""").jsonObject, sid,
        )!!,
    )

    @Test
    fun `当前代际帧落状态`() {
        val frame = parseSessionStateValue(
            Json.parseToJsonElement("""{"running":true,"pendingInput":["approval"]}""").jsonObject, sid,
        )!!
        val next = applyStateFrame(base, frameGen = 1, liveGen = 1, gatewayMatches = true, state = frame)
        assertNotNull(next)
        assertEquals(true, next!![sid]!!.running)
        assertEquals(listOf("approval"), next[sid]!!.pendingInput)
    }

    @Test
    fun `旧代帧不落状态`() {
        val frame = parseSessionStateValue(
            Json.parseToJsonElement("""{"running":true,"pendingInput":["approval"]}""").jsonObject, sid,
        )!!
        // 帧代际 0 < 当前代际 1（切会话/重连后旧流迟到帧）
        assertNull(applyStateFrame(base, frameGen = 0, liveGen = 1, gatewayMatches = true, state = frame))
    }

    @Test
    fun `网关已切换时帧不落状态`() {
        val frame = parseSessionStateValue(
            Json.parseToJsonElement("""{"running":true,"pendingInput":[]}""").jsonObject, sid,
        )!!
        assertNull(applyStateFrame(base, frameGen = 1, liveGen = 1, gatewayMatches = false, state = frame))
    }
}
