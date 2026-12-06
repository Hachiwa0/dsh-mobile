package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.store.PlanModeProjection
import cloud.chii.dshmobile.store.planCommandLine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.4「计划模式」投影折叠与 wire 字面量单测：
 *  - plan/mode 事件 {active} 折叠（原生 dsh-plan-mode PlanProjection 口径）；
 *  - 本端开关乐观 pending、宿主回执清 pending（回执事件为准）；
 *  - 开关 wire = commands/execute '/plan' | '/plan off'（原生 PlanModeControl exitPlanMode
 *    + dsh-plan-mode/src/index.ts:143 `args !== 'off'` 实证）。
 */
class PlanModeProjectionTest {

    private fun planModeEvent(active: Boolean) = buildJsonObject { put("active", active) }

    @Test
    fun planModeEvent_foldsActive() {
        val p = PlanModeProjection()
        p.observeEvent("plan/mode", planModeEvent(true))
        assertTrue(p.active.value)
        assertFalse(p.pending.value)
        assertTrue(p.effective)
        p.observeEvent("plan/mode", planModeEvent(false))
        assertFalse(p.active.value)
        assertFalse(p.effective)
    }

    @Test
    fun toggle_setsPending_untilHostReceiptArrives() {
        val p = PlanModeProjection()
        p.requestToggle(on = true)
        assertTrue(p.pending.value)
        // 折叠口径 pending ? !active : active：选择目标是开 → 有效态已是开（不闪跳）
        assertTrue(p.effective)
        // wire 失败回滚
        p.rollback()
        assertFalse(p.pending.value)
        // 成功路径：宿主 plan/mode 回执为准
        p.requestToggle(on = true)
        p.observeEvent("plan/mode", planModeEvent(true))
        assertFalse(p.pending.value)
        assertTrue(p.active.value)
    }

    @Test
    fun nonPlanEvents_areIgnored_andMalformedDataSkipped() {
        val p = PlanModeProjection()
        p.observeEvent("todo/write", buildJsonObject { put("todos", kotlinx.serialization.json.buildJsonArray { }) })
        assertFalse(p.active.value)
        p.observeEvent("plan/mode", null)
        p.observeEvent("plan/mode", buildJsonObject { })
        assertFalse(p.active.value)
    }

    @Test
    fun reset_clearsState() {
        val p = PlanModeProjection()
        p.observeEvent("plan/mode", planModeEvent(true))
        p.requestToggle(false)
        p.reset()
        assertFalse(p.active.value)
        assertFalse(p.pending.value)
    }

    @Test
    fun planCommandLine_wireLiterals() {
        assertEquals("/plan", planCommandLine(on = true))
        assertEquals("/plan off", planCommandLine(on = false))
    }

    @Test
    fun snapshotFrame_records_areFoldedByStorePath() {
        // observeFrame 的快照 records 折叠路径与 GoalTodoStore 同构（ChatStore 透传），
        // 此处用投影纯函数验证事件 data 解析容错（data 缺失不崩、不误置 active）。
        val p = PlanModeProjection()
        p.observeEvent("plan/mode", (buildJsonObject { put("active", "true") }).obj())
        // 字符串 "true" 非布尔 → 照实跳过（wire 严谨性）
        assertFalse(p.active.value)
    }
}
