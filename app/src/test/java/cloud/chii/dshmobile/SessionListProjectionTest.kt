package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.store.SessionListProjection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.1 单测：api-session 事件组 emit 事件 → 会话列表投影（SessionListProjection）。
 * wire 结构按原生实证构造（dsh-api-session-controller/src/index.ts:225-245 emit 点 +
 * types.ts:154 SessionSummary）：added args[0] 与 session/list items 同构；
 * removed args[0] = sessionId；status args = [sessionId, running]；activity args = [sessionId, updatedAt]。
 */
class SessionListProjectionTest {

    private val sessions = MutableStateFlow(
        listOf(
            summary("s1", updatedAt = 100L, running = true),
            summary("s2", updatedAt = 50L),
        ),
    )
    private val completedUnread = MutableStateFlow<Set<String>>(emptySet())
    private var current: String? = null
    private val p = SessionListProjection(sessions, completedUnread) { current }

    private fun summary(
        sid: String,
        updatedAt: Long = 10L,
        running: Boolean = false,
        title: String? = null,
    ) = SessionSummary(
        sessionId = sid, title = title, updatedAt = updatedAt, running = running,
        blank = false, usage = null, model = null,
    )

    private fun addedJson(sid: String, updatedAt: Long, running: Boolean = false, title: String? = "新会话") =
        Json.parseToJsonElement(
            // 与 session/list 条目同构（含 projections 投影块，parseSessionSummary 消费 title）
            """{"sessionId":"$sid","updatedAt":$updatedAt,"running":$running,"blank":false,"origin":"subagent","cwd":"/tmp/x","parentSessionId":"p1","projections":{"kind":"sequenced","asOfSeq":1,"values":{"title":${title?.let { "\"$it\"" } ?: "null"}}}}""",
        ).let { it as kotlinx.serialization.json.JsonObject }

    // ---- added：头插/同 id 原位更新，updatedAt 降序 ----

    @Test
    fun added_insertsAtTop_sortedByUpdatedAt() {
        p.onAdded(addedJson("s3", updatedAt = 200L))
        assertEquals(listOf("s3", "s1", "s2"), sessions.value.map { it.sessionId })
        assertEquals(200L, sessions.value.first().updatedAt)
        assertEquals("subagent", sessions.value.first().origin) // origin/parent 解析保留（A8/A3 依赖）
        assertEquals("p1", sessions.value.first().parentSessionId)
    }

    @Test
    fun added_sameId_replacesInPlace_thenResorts() {
        p.onAdded(addedJson("s2", updatedAt = 300L))
        assertEquals(1, sessions.value.count { it.sessionId == "s2" }) // 不产生重复行
        assertEquals(listOf("s2", "s1"), sessions.value.map { it.sessionId }) // 更新时刻更大 → 升到队首
    }

    // ---- removed：移除 + 清绿点；当前会话分支 ----

    @Test
    fun removed_dropsRow_andClearsCompletedUnread() {
        completedUnread.value = setOf("s2")
        assertFalse(p.onRemoved("s2")) // 非当前会话 → 返回 false（不提示）
        assertNull(sessions.value.firstOrNull { it.sessionId == "s2" })
        assertTrue(completedUnread.value.isEmpty())
    }

    @Test
    fun removed_currentSession_reportsTrue_forNotice() {
        current = "s1"
        assertTrue(p.onRemoved("s1")) // 当前打开会话被删 → 调用方置提示
        assertEquals(listOf("s2"), sessions.value.map { it.sessionId })
    }

    // ---- status：更新 running + A10 绿点口径 ----

    @Test
    fun status_updatesRunningField() {
        p.onStatus("s2", running = true)
        assertTrue(sessions.value.first { it.sessionId == "s2" }.running)
        p.onStatus("s2", running = false)
        assertFalse(sessions.value.first { it.sessionId == "s2" }.running)
    }

    @Test
    fun status_finished_nonCurrent_addsCompletedUnread() {
        p.onStatus("s1", running = false) // s1 原本 running，且非当前 → 绿点
        assertTrue("s1" in completedUnread.value)
        p.onStatus("s2", running = false) // 本来就没在跑 → 不记
        assertFalse("s2" in completedUnread.value)
    }

    @Test
    fun status_finished_currentSession_noUnread() {
        current = "s1"
        p.onStatus("s1", running = false)
        assertFalse("s1" in completedUnread.value) // A10：当前会话完成不记绿点（已看见）
    }

    @Test
    fun status_unknownSession_ignored() {
        p.onStatus("ghost", running = true)
        assertEquals(2, sessions.value.size) // 不在列表中的会话不凭空造行（等 session/list 对账）
    }

    // ---- activity：推进 updatedAt 并重排；只接受更新时刻 ----

    @Test
    fun activity_advancesTimestamp_andResorts() {
        p.onActivity("s2", updatedAt = 500L)
        assertEquals(listOf("s2", "s1"), sessions.value.map { it.sessionId })
        p.onActivity("s2", updatedAt = 400L) // 旧时刻不回退
        assertEquals(500L, sessions.value.first { it.sessionId == "s2" }.updatedAt)
    }

    @Test
    fun activity_unknownSession_ignored() {
        p.onActivity("ghost", updatedAt = 999L)
        assertEquals(2, sessions.value.size)
    }
}
