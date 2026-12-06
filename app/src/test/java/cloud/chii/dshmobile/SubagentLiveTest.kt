package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.domain.canContinueSubagent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.6「子智能体从只读改活」纯逻辑单测：
 *  - 可续聊判定 canContinueSubagent（external=false 才可能活，且 mode=continuable）；
 *  - Stop 两次点击防误触状态机 StopConfirmGate（Armed 窗口 / 超窗回落 / 确认后复位）。
 */
class SubagentLiveTest {

    // ---- 可续聊判定（external=false 才活）----

    @Test
    fun `continuable 非 external 可续聊`() {
        assertTrue(canContinueSubagent(external = false, mode = "continuable"))
    }

    @Test
    fun `external 一律不可续聊（含 continuable 模式残留）`() {
        assertFalse(canContinueSubagent(external = true, mode = "continuable"))
        assertFalse(canContinueSubagent(external = true, mode = null))
        assertFalse(canContinueSubagent(external = true, mode = "unknown"))
    }

    @Test
    fun `one-shot 与 unknown 与 null 模式不可续聊`() {
        assertFalse(canContinueSubagent(external = false, mode = "one-shot"))
        assertFalse(canContinueSubagent(external = false, mode = "unknown"))
        assertFalse(canContinueSubagent(external = false, mode = null))
    }

    // ---- Stop 两次点击防误触状态机 ----

    private fun gate(now: LongArray) = StopConfirmGate(nowMs = { now[0] }, armWindowMs = 3000)

    @Test
    fun `首次点按只武装不发送`() {
        val now = longArrayOf(1_000L)
        val g = gate(now)
        assertFalse(g.tap())
        assertTrue(g.armed)
    }

    @Test
    fun `窗口期内第二次点按确认发送并解除武装`() {
        val now = longArrayOf(1_000L)
        val g = gate(now)
        assertFalse(g.tap()) // 武装
        now[0] = 2_500L      // 1.5s 后
        assertTrue(g.tap())  // 确认
        assertFalse(g.armed)
    }

    @Test
    fun `超窗后点按视为重新武装不发送`() {
        val now = longArrayOf(1_000L)
        val g = gate(now)
        assertFalse(g.tap())
        now[0] = 4_500L      // 3.5s 后：超出 3s 窗口
        assertFalse(g.armed) // armed 判定已回落
        assertFalse(g.tap()) // 重新武装，不发送
        assertTrue(g.armed)
        now[0] = 5_000L
        assertTrue(g.tap())  // 新窗口内确认
    }

    @Test
    fun `reset 强制解除武装`() {
        val now = longArrayOf(1_000L)
        val g = gate(now)
        g.tap()
        assertTrue(g.armed)
        g.reset()
        assertFalse(g.armed)
        assertFalse(g.tap()) // reset 后首点仍是武装而非发送
    }

    @Test
    fun `连续确认可多次发送`() {
        val now = longArrayOf(1_000L)
        val g = gate(now)
        g.tap(); now[0] = 1_500L
        assertTrue(g.tap())
        g.tap(); now[0] = 2_000L
        assertTrue(g.tap())
        assertEquals(3_000L, StopConfirmGate.DEFAULT_ARM_WINDOW_MS)
    }
}
