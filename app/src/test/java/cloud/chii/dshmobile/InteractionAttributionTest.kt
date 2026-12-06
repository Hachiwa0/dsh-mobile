package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.PendingInteraction
import cloud.chii.dshmobile.domain.mergePendingKindBySession
import cloud.chii.dshmobile.domain.pendingKindBySession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 任务 0.2（修审批归属）归属逻辑测试：
 * 原生实证（~/.local/dsh-global/…/@deepseek-ai/dsh-agent/src/types.ts:18
 * `readonly id: SessionId`）——$events waterfall 帧顶层的 agentId 就是会话 id；
 * InteractionStore.attributionSessionId 直接采用它，不再做启发式回退。
 * dsh-api-session-controller state/controller.ts pendingInput 也按
 * agentId===sessionId 比对（同一身份口径）。
 */
class InteractionAttributionTest {

    /** 两条不同 agentId 的 approval/request 各自归属正确会话（不串会话、不丢归属）。 */
    @Test
    fun `两条不同 agentId 的审批事件各归其会话`() {
        val pending = mapOf(
            "ev-a" to PendingInteraction(
                eventId = "ev-a",
                kind = "approval/request",
                agentId = "session-alpha",
                payload = null,
                sessionId = "session-alpha", // upsert 处：sessionId = attributionSessionId(agentId)
            ),
            "ev-b" to PendingInteraction(
                eventId = "ev-b",
                kind = "approval/request",
                agentId = "session-beta",
                payload = null,
                sessionId = "session-beta",
            ),
        )
        val bySession = pendingKindBySession(pending)
        assertEquals("approval", bySession["session-alpha"])
        assertEquals("approval", bySession["session-beta"])
        assertEquals(2, bySession.size) // 互不覆盖
    }

    /** agentId 缺失 → 归属为 null（徽标缺省，不误标、不猜测运行中会话）。 */
    @Test
    fun `agentId 缺失时归属为 null 不再启发式兜底`() {
        val p = PendingInteraction(
            eventId = "ev-x",
            kind = "approval/request",
            agentId = null,
            payload = null,
            sessionId = null,
        )
        val bySession = pendingKindBySession(mapOf("ev-x" to p))
        assertEquals(emptyMap<String, String>(), bySession)
    }

    /** waterfall 实时归属优先，session/state 权威 pendingInput 只补齐未覆盖的会话。 */
    @Test
    fun `session_state 权威徽标只补齐 waterfall 未覆盖的会话`() {
        val waterfall = mapOf("session-alpha" to "approval")
        val remote = mapOf(
            "session-alpha" to listOf("question"), // 已被 waterfall 覆盖 → 不覆盖既有 kind
            "session-gamma" to listOf("question"),
            "session-delta" to listOf("other"),    // other 不映射徽标
            "session-eps" to emptyList(),          // 空 → 不映射
        )
        val merged = mergePendingKindBySession(waterfall, remote)
        assertEquals("approval", merged["session-alpha"]) // waterfall 优先
        assertEquals("question", merged["session-gamma"]) // 权威补齐
        assertNull(merged["session-delta"])
        assertNull(merged["session-eps"])
    }
}
