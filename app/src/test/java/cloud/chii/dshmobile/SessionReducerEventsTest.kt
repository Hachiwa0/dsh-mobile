package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.NodeKeys
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 1.3（审计方案 §5 阶段 1.3）：新增事件分支单测。
 * 手工构造 wire JSON（与 SessionReducerTest 同一喂法：applyFrame({type:"event",event:…})），
 * wire 结构依据见 domain/SessionReducerEvents.kt 头部注释（原生源码出处逐条列出）。
 * golden 实抓含 system/message 与 job/registered|settled（public-deflate-tool-follow.jsonl
 * seq 20/21），其余事件按原生 types 实现。
 */
class SessionReducerEventsTest {

    private val json = Json

    /** 构造 {type:"event", event:{type,type的data…}} 帧并喂给 reducer。 */
    private fun apply(r: SessionReducer, seq: Long, type: String, dataJson: String) {
        r.applyFrame(json.parseToJsonElement(
            """{"type":"event","event":{"type":"$type","seq":$seq,"time":1000${seq},"data":$dataJson}}""",
        ).jsonObject)
    }

    private fun turnStart(r: SessionReducer, seq: Long) = apply(r, seq, "turn/start", """{"turn":1}""")

    // ---- plan/mode ----

    @Test
    fun `plan mode 开关落 PlanModeRow`() {
        val r = SessionReducer("t")
        apply(r, 10, "plan/mode", """{"active":true}""")
        apply(r, 11, "plan/mode", """{"active":false}""")
        val rows = r.items().filterIsInstance<ChatItem.PlanModeRow>()
        assertEquals(listOf(true, false), rows.map { it.active })
        assertEquals(listOf("pm10", "pm11"), rows.map { it.key })
    }

    // ---- todo/write：同 key 覆盖（最新状态单卡）----

    @Test
    fun `todo write 整表快照单卡覆盖`() {
        val r = SessionReducer("t")
        apply(r, 10, "todo/write", """{"todos":[{"content":"写报告","status":"in_progress"},{"content":"跑测试","status":"pending"}]}""")
        apply(r, 11, "todo/write", """{"todos":[{"content":"写报告","status":"completed"},{"content":"跑测试","status":"in_progress"}]}""")
        val cards = r.items().filterIsInstance<ChatItem.TodoCard>()
        assertEquals(1, cards.size) // 同 key 覆盖，只剩最新一卡
        assertEquals("todo", cards.single().key)
        val card = cards.single()
        assertEquals(2, card.todos.size)
        assertEquals("completed", card.todos[0].status)
        assertEquals("in_progress", card.todos[1].status)
    }

    // ---- goal/change ----

    @Test
    fun `goal change create 落目标行`() {
        val r = SessionReducer("t")
        apply(r, 12, "goal/change",
            """{"version":1,"operation":"create","goal":{"id":"g1","revision":1,"objective":"完成审计","phase":"active","maxGoalRounds":10},"roundsStarted":1,"createdAt":1,"updatedAt":2}""")
        val row = r.items().filterIsInstance<ChatItem.GoalRow>().single()
        assertEquals("create", row.operation)
        assertEquals("完成审计", row.objective)
        assertEquals("gl12", row.key)
    }

    @Test
    fun `goal change clear 无 goal 文本`() {
        val r = SessionReducer("t")
        apply(r, 13, "goal/change", """{"version":1,"operation":"clear","cleared":{"id":"g1","revision":2},"clearedAt":3}""")
        val row = r.items().filterIsInstance<ChatItem.GoalRow>().single()
        assertEquals("clear", row.operation)
        assertNull(row.objective)
    }

    // ---- system/message、developer/message：复用 System 行（截断 160 字符）----

    @Test
    fun `system message 落 System 行且截断`() {
        val r = SessionReducer("t")
        val longText = "x".repeat(400)
        apply(r, 14, "system/message", """{"turn":1,"step":1,"message":{"role":"system","content":[{"type":"text","text":"$longText"}]}}""")
        val row = r.items().filterIsInstance<ChatItem.System>().single()
        assertEquals("sys14", row.key)
        assertEquals(160, row.text.length) // prompt 回显截断，不整段落面
    }

    @Test
    fun `developer message 落 System 行`() {
        val r = SessionReducer("t")
        apply(r, 15, "developer/message",
            """{"turn":1,"step":1,"message":{"role":"developer","content":[{"type":"text","text":"增量说明"}]}}""")
        val row = r.items().filterIsInstance<ChatItem.System>().single()
        assertEquals("dev15", row.key)
        assertEquals("增量说明", row.text)
    }

    // ---- model/selection：小行 + meta 同步 ----

    @Test
    fun `model selection 落小行并同步 modelLabel`() {
        val r = SessionReducer("t")
        apply(r, 16, "model/selection", """{"provider":"zai-coding-cn","model":"glm-5.4","reasoningEffort":"low"}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.MODEL_SELECTION, note.nodeKind)
        assertEquals("模型切换为 glm-5.4", note.text)
        assertEquals("glm-5.4", r.meta().model)
        assertEquals("glm-5.4", r.meta().selection?.model)
    }

    // ---- permission/preset ----

    @Test
    fun `permission preset 落小行`() {
        val r = SessionReducer("t")
        apply(r, 17, "permission/preset", """{"preset":"workspace-write"}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.PERMISSION_PRESET, note.nodeKind)
        assertEquals("权限预设切换为 workspace-write", note.text)
    }

    // ---- approval/asked → decided：同 id 原位结算 ----

    @Test
    fun `approval asked decided 同 id 结算为一行`() {
        val r = SessionReducer("t")
        apply(r, 18, "approval/asked", """{"id":"ap1","toolName":"bash","callId":"c1","reason":"需要执行命令"}""")
        apply(r, 19, "approval/decided", """{"id":"ap1","outcome":"allowed-once"}""")
        val notes = r.items().filterIsInstance<ChatItem.NoteRow>().filter { it.nodeKind == NodeKeys.APPROVAL }
        assertEquals(1, notes.size) // decided 不另起一行，原位追加结果
        assertEquals("审批请求：bash（需要执行命令） → 已允许（一次）", notes.single().text)
    }

    @Test
    fun `approval decided 缺 asked 不落孤行`() {
        val r = SessionReducer("t")
        apply(r, 20, "approval/decided", """{"id":"apX","outcome":"rejected"}""")
        assertTrue(r.items().isEmpty())
    }

    // ---- assistant/attempt、llm/retry：重试小行 ----

    @Test
    fun `assistant attempt 落重试行`() {
        val r = SessionReducer("t")
        apply(r, 21, "assistant/attempt", """{"turn":1,"step":2,"stream":[]}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.MODEL_RETRY, note.nodeKind)
        assertTrue(note.text.contains("重试中"))
    }

    @Test
    fun `llm retry 落第 N 次小行`() {
        val r = SessionReducer("t")
        apply(r, 22, "llm/retry",
            """{"retryId":"rt1","turn":1,"step":1,"provider":"zai-coding-cn","mode":"normal","policyKey":"p","retry":2,"maxRetries":5,"delayMs":1500,"failure":{"kind":"rate-limit"}}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.MODEL_RETRY, note.nodeKind)
        assertEquals("重试中（第 2/5 次，1500ms 后）", note.text)
    }

    // ---- image/offload ----

    @Test
    fun `image offload 落转存小行`() {
        val r = SessionReducer("t")
        apply(r, 23, "image/offload", """{"targets":[{"seq":5,"occurrences":[0]},{"seq":6,"occurrences":[1]}]}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.IMAGE_OFFLOAD, note.nodeKind)
        assertEquals("图片已转存（2 张不再随请求发送）", note.text)
    }

    // ---- job/registered → settled：同 key 原位结算（golden public-deflate seq20/21 同构）----

    @Test
    fun `job registered settled 同 key 结算`() {
        val r = SessionReducer("t")
        apply(r, 20, "job/registered",
            """{"jobId":"bash-abc","owner":"s1","kind":"bash","label":"ls -la","startedAt":1,"toolCall":{"callId":"c1","rootCallId":"c1"}}""")
        apply(r, 21, "job/settled",
            """{"jobId":"bash-abc","owner":"s1","kind":"bash","label":"ls -la","startedAt":1,"finishedAt":2,"status":"completed","cause":"producer","producerReported":true,"detail":"exit code: 0"}""")
        val notes = r.items().filterIsInstance<ChatItem.NoteRow>().filter { it.nodeKind == NodeKeys.JOB }
        assertEquals(1, notes.size)
        assertEquals("jobbash-abc", notes.single().key)
        assertEquals("后台任务：ls -la [bash] → 已完成（exit code: 0）", notes.single().text)
    }

    // ---- schedule/change ----

    @Test
    fun `schedule change 三种 operation 落小行`() {
        val r = SessionReducer("t")
        apply(r, 24, "schedule/change", """{"version":1,"operation":"create","schedule":{"prompt":"提醒"}}""")
        apply(r, 25, "schedule/change", """{"version":1,"operation":"dispatch","id":"s1"}""")
        apply(r, 26, "schedule/change", """{"version":1,"operation":"delete","id":"s1"}""")
        val texts = r.items().filterIsInstance<ChatItem.NoteRow>().map { it.text }
        assertEquals(listOf("定时任务已创建", "定时任务已触发", "定时任务已删除"), texts)
        assertTrue(r.items().filterIsInstance<ChatItem.NoteRow>().all { it.nodeKind == NodeKeys.SCHEDULE })
    }

    // ---- subagent/catalog：同 childId 覆盖 ----

    @Test
    fun `subagent catalog 登记小行`() {
        val r = SessionReducer("t")
        apply(r, 27, "subagent/catalog",
            """{"childId":"sess-1","childCreatedAt":1,"version":3,"name":"checker","mode":"continuable","label":"审查"}""")
        val note = r.items().filterIsInstance<ChatItem.NoteRow>().single()
        assertEquals(NodeKeys.SUBAGENT_CATALOG, note.nodeKind)
        assertTrue(note.text.contains("checker"))
        assertTrue(note.text.contains("continuable"))
    }

    // ---- steering：turn 内第二条用户消息 → SteeringRow（同 key 前缀 u）----

    @Test
    fun `turn 内第二条用户消息是插话行`() {
        val r = SessionReducer("t")
        turnStart(r, 30)
        apply(r, 31, "user/message",
            """{"content":[{"type":"text","text":"第一条"}],"source":{"kind":"user","rpcId":"a"}}""")
        apply(r, 32, "user/message",
            """{"content":[{"type":"text","text":"插话内容"}],"source":{"kind":"user","rpcId":"b"}}""")
        assertEquals(1, r.items().filterIsInstance<ChatItem.User>().size)
        val steer = r.items().filterIsInstance<ChatItem.SteeringRow>().single()
        assertEquals("u32", steer.key)
        assertEquals("插话内容", steer.text)
        // turn 结束后新的用户消息恢复普通气泡
        apply(r, 33, "turn/end", """{"turn":1,"reason":{"kind":"stop"}}""")
        apply(r, 34, "user/message",
            """{"content":[{"type":"text","text":"回合外"}],"source":{"kind":"user","rpcId":"c"}}""")
        assertTrue(r.items().filterIsInstance<ChatItem.SteeringRow>().size == 1)
        assertEquals("回合外", r.items().filterIsInstance<ChatItem.User>().last().text)
    }

    // ---- 快照重放：todo 卡与 job 结算在 records 重放下结果一致（幂等/覆盖语义）----

    @Test
    fun `快照 records 重放 job 与 todo 结果一致`() {
        val r = SessionReducer("t")
        r.applyFrame(json.parseToJsonElement("""{"type":"snapshot","records":[
            {"event":{"type":"job/registered","seq":20,"data":{"jobId":"bash-abc","kind":"bash","label":"ls -la"}}},
            {"event":{"type":"todo/write","seq":21,"data":{"todos":[{"content":"a","status":"pending"}]}}}
        ]}""").jsonObject)
        assertEquals(2, r.items().size)
        assertFalse(r.meta().running)
    }
}
