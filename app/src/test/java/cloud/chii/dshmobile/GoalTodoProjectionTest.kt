package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.GoalTodoProjection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.2/3.3 单测：Todo/Goal 宿主投影状态推导（GoalTodoProjection）。
 * wire 结构按原生 1.3 已核实形态构造：todo/write {todos:[{content,status}]}、
 * goal/change 快照 {version,operation,goal:{id,revision,objective,phase}} / clear {operation:'clear',cleared}。
 */
class GoalTodoProjectionTest {

    private val p = GoalTodoProjection()

    private fun event(type: String, dataJson: String) {
        p.observeEvent(type, Json.parseToJsonElement(dataJson).jsonObject)
    }

    // ---- todo/write：整表快照 last-write-wins ----

    @Test
    fun todoWrite_thenRewrite_replacesWholeList() {
        event("todo/write", """{"todos":[{"content":"查资料","status":"completed"},{"content":"写代码","status":"in_progress"}]}""")
        assertEquals(2, p.currentTodos.value?.size)
        assertEquals("in_progress", p.currentTodos.value?.get(1)?.status)
        // 第二次 write：整表替换（含条数减少），不是追加
        event("todo/write", """{"todos":[{"content":"只剩一条","status":"pending"}]}""")
        assertEquals(listOf("只剩一条"), p.currentTodos.value?.map { it.content })
    }

    @Test
    fun todoWrite_emptyList_clearsToEmpty() {
        event("todo/write", """{"todos":[{"content":"a","status":"pending"}]}""")
        event("todo/write", """{"todos":[]}""")
        assertTrue(p.currentTodos.value?.isEmpty() == true) // 空表 = 清空（dock 不占位）
    }

    @Test
    fun todoWrite_unknownStatusKept_missingContentSkipped() {
        event("todo/write", """{"todos":[{"content":"x","status":"weird"},{"status":"pending"}]}""")
        assertEquals(1, p.currentTodos.value?.size)
        assertEquals("weird", p.currentTodos.value?.first()?.status)
    }

    @Test
    fun authoritativeSnapshotRestoresCardsWithoutHistoryAndExplicitNullClearsThem() {
        p.observeSnapshotValues(Json.parseToJsonElement("""{
            "todos":[{"content":"保留任务","status":"completed"}],
            "goal":{"goal":{"id":"g1","revision":2,"objective":"保留目标","phase":"active"}}
        }""").jsonObject)
        assertEquals("保留任务", p.currentTodos.value?.single()?.content)
        assertEquals("保留目标", p.currentGoal.value?.objective)
        p.observeSnapshotValues(Json.parseToJsonElement("{}").jsonObject)
        assertEquals(2L, p.currentGoal.value?.revision)
        p.observeSnapshotValues(Json.parseToJsonElement("""{"todos":null,"goal":null}""").jsonObject)
        assertNull(p.currentTodos.value)
        assertNull(p.currentGoal.value)
    }

    @Test
    fun todoPersistsUntilNextTurnStarts() {
        event("todo/write", """{"todos":[{"content":"任务","status":"completed"}]}""")
        event("turn/end", "{}")
        assertEquals(1, p.currentTodos.value?.size)
        event("turn/start", "{}")
        assertNull(p.currentTodos.value)
    }

    // ---- goal/change：快照 mutation 与 clear ----

    @Test
    fun goalCreate_thenEdit_tracksLatestSnapshot() {
        event("goal/change", """
            {"version":1,"operation":"create","goal":{"id":"g1","revision":1,"objective":"完成重构","phase":"active","maxGoalRounds":10},"roundsStarted":0,"createdAt":1,"updatedAt":1}
        """.trimIndent())
        assertEquals("完成重构", p.currentGoal.value?.objective)
        assertEquals(1L, p.currentGoal.value?.revision)
        event("goal/change", """
            {"version":1,"operation":"edit","goal":{"id":"g1","revision":2,"objective":"完成重构并测试","phase":"active","maxGoalRounds":10},"roundsStarted":1,"createdAt":1,"updatedAt":2}
        """.trimIndent())
        assertEquals("完成重构并测试", p.currentGoal.value?.objective)
        assertEquals(2L, p.currentGoal.value?.revision)
    }

    @Test
    fun goalPauseResume_phaseFollowsSnapshot() {
        event("goal/change", """
            {"version":1,"operation":"create","goal":{"id":"g1","revision":1,"objective":"t","phase":"active","maxGoalRounds":5},"roundsStarted":0,"createdAt":1,"updatedAt":1}
        """.trimIndent())
        event("goal/change", """
            {"version":1,"operation":"pause","goal":{"id":"g1","revision":2,"objective":"t","phase":"paused","maxGoalRounds":5},"roundsStarted":0,"createdAt":1,"updatedAt":2}
        """.trimIndent())
        assertEquals("paused", p.currentGoal.value?.phase)
        event("goal/change", """
            {"version":1,"operation":"resume","goal":{"id":"g1","revision":3,"objective":"t","phase":"active","maxGoalRounds":5},"roundsStarted":0,"createdAt":1,"updatedAt":3}
        """.trimIndent())
        assertEquals("active", p.currentGoal.value?.phase)
    }

    @Test
    fun goalClear_nullsCurrentGoal() {
        event("goal/change", """
            {"version":1,"operation":"create","goal":{"id":"g1","revision":1,"objective":"t","phase":"active","maxGoalRounds":5},"roundsStarted":0,"createdAt":1,"updatedAt":1}
        """.trimIndent())
        event("goal/change", """{"version":1,"operation":"clear","cleared":{"id":"g1","revision":1},"clearedAt":2}""")
        assertNull(p.currentGoal.value)
    }

    @Test
    fun completePhase_markedInvisible() {
        event("goal/change", """
            {"version":1,"operation":"complete","goal":{"id":"g1","revision":2,"objective":"t","phase":"complete","maxGoalRounds":5},"roundsStarted":1,"createdAt":1,"updatedAt":2}
        """.trimIndent())
        assertEquals("complete", p.currentGoal.value?.phase)
        assertEquals(false, p.currentGoal.value?.visible) // complete 不渲染条（原生口径）
    }

    // ---- 其他事件 / 畸形数据：静默跳过 ----

    @Test
    fun unrelatedEvents_ignored() {
        event("assistant/message", """{"turn":1}""")
        assertNull(p.currentTodos.value)
        assertNull(p.currentGoal.value)
    }

    @Test
    fun todoWrite_missingTodosField_yieldsEmptyList() {
        // 畸形 todo/write（无 todos 字段）：折叠为空清单（dock 隐藏），不落脏状态
        event("todo/write", """{}""")
        assertTrue(p.currentTodos.value?.isEmpty() == true)
        assertNull(p.currentGoal.value)
    }

    @Test
    fun malformedGoalChange_ignored() {
        event("goal/change", """{"operation":"edit"}""") // 缺 goal 字段
        event("goal/change", """{"operation":"edit","goal":{"objective":"no id"}}""")
        assertNull(p.currentGoal.value)
    }
}
