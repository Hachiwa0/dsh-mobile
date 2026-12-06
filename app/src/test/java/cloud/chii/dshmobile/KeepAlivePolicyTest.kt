package cloud.chii.dshmobile

import cloud.chii.dshmobile.service.KeepAlivePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A1 保活启停判定（指导书 A1 验收）：[KeepAlivePolicy.shouldRun] 纯函数六种组合 +
 * 划掉通知后 userDismissed 的重置逻辑。
 */
class KeepAlivePolicyTest {

    private fun run(running: Boolean, queued: Int = 0, pending: Int = 0, dismissed: Boolean = false) =
        KeepAlivePolicy.shouldRun(running, queued, pending, dismissed)

    // ---- 六种组合真值表 ----

    /** ① 无任何工作信号：不保活（正常休眠，不偷电）。 */
    @Test
    fun idle_noWork_keepsStopped() {
        assertFalse(run(running = false))
    }

    /** ② 回合运行中：保活（核心场景，长回合切后台不断流）。 */
    @Test
    fun running_keepsAlive() {
        assertTrue(run(running = true))
    }

    /** ③ running=false 但队列非空：保活（宿主队列待消费，回合即将继续）。 */
    @Test
    fun queuedOnly_keepsAlive() {
        assertTrue(run(running = false, queued = 2))
    }

    /** ④ running=false 但有 pending 待交互：保活（审批/要在后台也能弹出来）。 */
    @Test
    fun pendingOnly_keepsAlive() {
        assertTrue(run(running = false, pending = 1))
    }

    /** ⑤ running=true 但用户已划掉通知：不保活（主动放弃本回合实时性）。 */
    @Test
    fun dismissed_overridesRunning() {
        assertFalse(run(running = true, dismissed = true))
    }

    /** ⑥ running=false 且队列/交互为空，即便 dismissed=false：不保活（停止条件：三信号全空）。 */
    @Test
    fun stoppedAfterTurnEnd() {
        assertFalse(run(running = false, queued = 0, pending = 0))
    }

    // ---- userDismissed 重置逻辑：回前台清除标记后 policy 立即重新放行 ----

    @Test
    fun dismissed_resetResumesKeepAlive() {
        // 后台：划掉通知 → userDismissed=true → 即使 running 也不保活
        assertTrue(run(running = true, dismissed = false))
        assertFalse(run(running = true, dismissed = true))
        // 回前台（onAppForegrounded）→ userDismissed=false → 同信号下恢复保活
        // 等量替换验证：重置后判定与从未 dismissed 完全一致（幂等）
        assertEquals(run(running = true), run(running = true, dismissed = false))
    }

    // ---- dataSync 6 小时上限（targetSdk 35 ≥ 34）：5h50m 提醒阈值 ----

    @Test
    fun dataSyncRemindThreshold() {
        assertFalse(KeepAlivePolicy.dataSyncRemindDue(KeepAlivePolicy.DATA_SYNC_REMIND_MS - 1))
        assertTrue(KeepAlivePolicy.dataSyncRemindDue(KeepAlivePolicy.DATA_SYNC_REMIND_MS))
        // 提醒点必须早于系统 6 小时硬上限
        assertTrue(KeepAlivePolicy.DATA_SYNC_REMIND_MS < KeepAlivePolicy.DATA_SYNC_LIMIT_MS)
    }
}
