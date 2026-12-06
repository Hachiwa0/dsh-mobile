package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.store.JobsFolder
import cloud.chii.dshmobile.store.JobLifecycle
import cloud.chii.dshmobile.store.JobRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.4「jobs 抽屉」纯逻辑单测：
 *  - job/list rows 帧整集替换 + 排序（原生 JobListAction.ordered 同口径）；
 *  - job/registered→settled 状态机（共享数据源的回退面，transcript 行保持现状）；
 *  - job/follow 帧增量；
 *  - kill 两次点击门 = 复用 domain/StopConfirmGate（public，同款 3s 武装窗口）。
 */
class JobsPanelLogicTest {

    private fun obj(s: String) = Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject

    // ---- JobView 解析 ----

    @Test
    fun `解析 JobView 行字段`() {
        val row = JobsFolder.parseJob(obj(
            """{"id":"bash-1","kind":"bash","label":"ls -la","status":"running",
                "progress":"3/10","startedAt":100,"output":{"total":42}}""",
        ))!!
        assertEquals("bash-1", row.jobId)
        assertEquals("bash", row.kind)
        assertEquals("ls -la", row.label)
        assertEquals(JobLifecycle.Running, row.status)
        assertEquals("3/10", row.detail)
        assertEquals(42, row.outputTotal)
        assertTrue(row.live)
    }

    @Test
    fun `缺 id 行丢弃_未知状态回落终态`() {
        assertNull(JobsFolder.parseJob(obj("""{"kind":"bash"}""")))
        val row = JobsFolder.parseJob(obj("""{"id":"x","status":"???"}"""))!!
        assertEquals(JobLifecycle.Failed, row.status)
        assertFalse(row.live)
    }

    // ---- job/list rows 帧：整集替换 + 排序 ----

    @Test
    fun `rows 帧整集替换且活任务在前`() {
        val frame = buildJsonObject {
            put("type", "rows")
            put("jobs", kotlinx.serialization.json.buildJsonArray {
                add(obj("""{"id":"done-1","kind":"bash","label":"old","status":"completed",
                    "startedAt":10,"finishedAt":50,"output":{"total":0}}"""))
                add(obj("""{"id":"run-2","kind":"bash","label":"new","status":"running","startedAt":20}"""))
            })
        }
        val rows = JobsFolder.parseRowsFrame(frame)!!
        assertEquals(listOf("run-2", "done-1"), rows.map { it.jobId }) // 活任务在前
        // 非 rows 帧 / 畸形帧 → null（控制器忽略）
        assertNull(JobsFolder.parseRowsFrame(buildJsonObject { put("type", "output") }))
    }

    @Test
    fun `已结束按完成时间新到旧排序`() {
        val rows = listOf(
            JobRow("a", "bash", "a", JobLifecycle.Completed, null, 1, 100),
            JobRow("b", "bash", "b", JobLifecycle.Completed, null, 1, 200),
        )
        assertEquals(listOf("b", "a"), JobsFolder.ordered(rows).map { it.jobId })
    }

    // ---- registered→settled 状态机（共享数据源回退面）----

    @Test
    fun `registered 落运行行_settled 原位结算_重复 registered 幂等`() {
        var rows = emptyList<JobRow>()
        rows = JobsFolder.applyLifecycle(rows, "job/registered", obj(
            """{"jobId":"j1","kind":"bash","label":"sleep 100","startedAt":1}""",
        ))
        assertEquals(1, rows.size)
        assertEquals(JobLifecycle.Running, rows[0].status)
        // registered 重放（重连场景）不重置
        rows = JobsFolder.applyLifecycle(rows, "job/registered", obj(
            """{"jobId":"j1","kind":"bash","label":"sleep 100","startedAt":1}""",
        ))
        assertEquals(1, rows.size)
        // settled：completed 原位结算 + detail
        rows = JobsFolder.applyLifecycle(rows, "job/settled", obj(
            """{"jobId":"j1","status":"completed","detail":"exit code: 0","finishedAt":9}""",
        ))
        assertEquals(JobLifecycle.Completed, rows[0].status)
        assertEquals("exit code: 0", rows[0].detail)
        assertEquals(9L, rows[0].finishedAt)
        assertFalse(rows[0].live)
        // settled 无 registered（异常流）不落孤行
        val untouched = JobsFolder.applyLifecycle(rows, "job/settled", obj(
            """{"jobId":"ghost","status":"failed"}""",
        ))
        assertEquals(1, untouched.size)
        // 无 jobId / 未知类型原样返回
        assertEquals(rows, JobsFolder.applyLifecycle(rows, "job/settled", obj("""{"x":1}""")))
        assertEquals(rows, JobsFolder.applyLifecycle(rows, "job/progress", obj("""{"jobId":"j1"}""")))
    }

    // ---- job/follow 帧 ----

    @Test
    fun `follow 帧 opened_output_status 增量`() {
        var row = JobRow("j1", "bash", "l", JobLifecycle.Running, null, 1, null)
        row = JobsFolder.applyFollowFrame(row, obj("""{"type":"opened","from":0}"""))!!
        assertFalse(row.followDone)
        row = JobsFolder.applyFollowFrame(row, obj(
            """{"type":"output","next":6,"chunks":[{"at":0,"text":"hello "},{"at":6,"text":"world"}]}""",
        ))!!
        assertEquals("hello world", row.outputText)
        row = JobsFolder.applyFollowFrame(row, obj("""{"type":"status"}"""))!!
        assertTrue(row.followDone)
        assertEquals("hello world", row.outputText) // 结算不清已收文本
    }

    // ---- kill 两次点击门：复用 StopConfirmGate ----

    @Test
    fun `kill 门两次点击确认_超窗重新武装`() {
        var now = 0L
        val gate = StopConfirmGate(nowMs = { now }, armWindowMs = StopConfirmGate.DEFAULT_ARM_WINDOW_MS)
        // 第一次点按：仅武装，不发送
        assertFalse(gate.tap())
        assertTrue(gate.armed)
        // 窗口内第二次点按：确认发送
        now = 1_000L
        assertTrue(gate.tap())
        assertFalse(gate.armed) // 发送后解除武装
        // 再走一轮：超窗（>3s）→ 第二次点击不发送（重新武装）
        assertFalse(gate.tap())
        now = 10_000L
        assertFalse(gate.tap())
        // 外部复位后回到未武装
        gate.reset()
        assertFalse(gate.armed)
    }
}
