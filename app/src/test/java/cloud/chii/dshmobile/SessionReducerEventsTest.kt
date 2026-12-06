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
 * 任务 1.3 新增事件分支单测（A8「自造节点降噪决策」+ A2「transcript 卡片化」后更新）。
 * 手工构造 wire JSON（与 SessionReducerTest 同一喂法：applyFrame({type:"event",event:…})），
 * wire 结构依据见 domain/SessionReducerEvents.kt 头部注释（原生源码出处逐条列出）。
 * A8 决策（登记 docs/COVERAGE.md）：甲类不再落 transcript 行（仅 meta/notice）、
 * plan/mode 与 todo/write 分支删除（store 层投影承载）、A2 四卡专用 payload 在此锁字段。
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

    // ---- plan/mode（A8 丙：分支删除，transcript 不落行；composer chip 由 store 层投影）----

    @Test
    fun `plan mode 不再落 transcript 行`() {
        val r = SessionReducer("t")
        apply(r, 10, "plan/mode", """{"active":true}""")
        apply(r, 11, "plan/mode", """{"active":false}""")
        assertTrue("plan/mode 应零产出（A8 丙迁移到 PlanModeStore chip）", r.items().isEmpty())
    }

    // ---- todo/write（A8 丙：分支删除，只留 TodoDock + todo_write 工具行）----

    @Test
    fun `todo write 不再落 transcript 卡`() {
        val r = SessionReducer("t")
        apply(r, 10, "todo/write", """{"todos":[{"content":"写报告","status":"in_progress"}]}""")
        assertTrue("todo/write 应零产出（A8 丙迁移到 TodoDock + 工具行）", r.items().isEmpty())
    }

    // ---- goal/change（A8 乙：降噪保留，落行；连续聚合在 ChatNodeFolder 投影层）----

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

    // ---- model/selection（A8 甲：只同步 meta，不回显）、permission/preset（甲：静默）----

    @Test
    fun `model selection 只同步 meta 不落行`() {
        val r = SessionReducer("t")
        apply(r, 16, "model/selection", """{"provider":"zai-coding-cn","model":"glm-5.4","reasoningEffort":"low"}""")
        assertTrue("model/selection 应零 transcript 行（A8 甲：自主动作不回显）", r.items().isEmpty())
        assertEquals("glm-5.4", r.meta().model)
        assertEquals("glm-5.4", r.meta().selection?.model)
    }

    @Test
    fun `permission preset 静默消费不落行`() {
        val r = SessionReducer("t")
        apply(r, 17, "permission/preset", """{"preset":"workspace-write"}""")
        assertTrue(r.items().isEmpty())
    }

    // ---- approval/asked → decided（A8 乙：降噪保留——谁批准了什么）----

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

    // ---- A2.1 assistant/attempt、llm/retry：同 turn 聚合 RetryCard ----

    @Test
    fun `同 turn 重试聚合为单卡并可收束`() {
        val r = SessionReducer("t")
        turnStart(r, 21)
        apply(r, 22, "assistant/attempt", """{"turn":1,"step":2,"stream":[]}""")
        apply(r, 23, "llm/retry",
            """{"retryId":"rt1","turn":1,"step":1,"provider":"zai-coding-cn","mode":"normal","policyKey":"p","retry":2,"maxRetries":5,"delayMs":1500,"failure":{"message":"rate limited","code":"rate-limit","status":429}}""")
        // 两次尝试聚合为一张 RetryCard（key=retry<turn>），原因取 wire failure.message
        val cards = r.items().filterIsInstance<ChatItem.RetryCard>()
        assertEquals(1, cards.size)
        assertEquals("retry1", cards.single().key)
        assertEquals(2, cards.single().attempts.size)
        assertEquals("rate limited", cards.single().attempts[1].reason)
        assertEquals(1500L, cards.single().attempts[1].delayMs)
        assertNull(cards.single().settled) // 重试进行中
        // 助手消息提交（无 usage/无内容的最小形态不触发，这里直接用 settleRetries 的公开路径：
        // turn/end 闭合收束为失败）
        apply(r, 24, "turn/end", """{"turn":1,"reason":{"kind":"stop"}}""")
        val settled = r.items().filterIsInstance<ChatItem.RetryCard>().single()
        assertEquals(false, settled.settled)
    }

    @Test
    fun `不同 turn 重试各自成卡`() {
        val r = SessionReducer("t")
        apply(r, 30, "llm/retry",
            """{"retryId":"a","turn":1,"step":1,"provider":"p","mode":"normal","policyKey":"k","retry":1,"maxRetries":3,"delayMs":100,"failure":{"message":"m1","code":"c"}}""")
        apply(r, 31, "llm/retry",
            """{"retryId":"b","turn":2,"step":1,"provider":"p","mode":"normal","policyKey":"k","retry":1,"maxRetries":3,"delayMs":100,"failure":{"message":"m2","code":"c"}}""")
        val cards = r.items().filterIsInstance<ChatItem.RetryCard>()
        assertEquals(listOf("retry1", "retry2"), cards.map { it.key })
        assertEquals(listOf("m1", "m2"), cards.map { it.attempts.single().reason })
    }

    // ---- image/offload（A8 甲：一次性 notice，不占 transcript 行）----

    @Test
    fun `image offload 走一次性 notice 不落行`() {
        val r = SessionReducer("t")
        apply(r, 23, "image/offload", """{"targets":[{"seq":5,"occurrences":[0]},{"seq":6,"occurrences":[1]}]}""")
        assertTrue("image/offload 应零 transcript 行（A8 甲）", r.items().isEmpty())
        assertEquals("已转存 2 张图片（不再随请求发送）", r.transientNotice.value)
    }

    // ---- A2.2 job/registered → settled：实卡同 key 原位结算（golden public-deflate seq20/21 同构）----

    @Test
    fun `job registered settled 结算 JobCard`() {
        val r = SessionReducer("t")
        apply(r, 20, "job/registered",
            """{"jobId":"bash-abc","owner":"s1","kind":"bash","label":"ls -la","startedAt":1,"toolCall":{"callId":"c1","rootCallId":"c1"}}""")
        apply(r, 21, "job/settled",
            """{"jobId":"bash-abc","owner":"s1","kind":"bash","label":"ls -la","startedAt":1,"finishedAt":2,"status":"completed","cause":"producer","producerReported":true,"detail":"exit code: 0"}""")
        val cards = r.items().filterIsInstance<ChatItem.JobCard>()
        assertEquals(1, cards.size)
        val card = cards.single()
        assertEquals("jobbash-abc", card.key)
        assertEquals("ls -la", card.label)
        assertEquals("bash", card.kind)
        assertEquals("completed", card.status)
        assertEquals("exit code: 0", card.detail)
        assertEquals(1L, card.startedAt)
        assertEquals(2L, card.finishedAt)
    }

    @Test
    fun `job settled 缺 registered 不落孤行`() {
        val r = SessionReducer("t")
        apply(r, 21, "job/settled",
            """{"jobId":"x","status":"completed","finishedAt":2}""")
        assertTrue(r.items().isEmpty())
    }

    // ---- A2.4 schedule/change：实卡（create 携带 schedule 原样 JSON）----

    @Test
    fun `schedule change 落 ScheduleCard 含记录 JSON`() {
        val r = SessionReducer("t")
        apply(r, 24, "schedule/change",
            """{"version":1,"operation":"create","schedule":{"id":"s1","title":"提醒","kind":"daily","time":"09:30","status":"active","scheduledAt":"2026-12-08T01:30:00Z"}}""")
        val card = r.items().filterIsInstance<ChatItem.ScheduleCard>().single()
        assertEquals("sc24", card.key)
        assertEquals("create", card.operation)
        assertTrue(card.scheduleJson!!.contains("daily"))
        // dispatch/delete 无记录字段，仅 op 文案（renderer 兜底）
        apply(r, 25, "schedule/change", """{"version":1,"operation":"dispatch","id":"s1"}""")
        apply(r, 26, "schedule/change", """{"version":1,"operation":"delete","id":"s1"}""")
        val cards = r.items().filterIsInstance<ChatItem.ScheduleCard>()
        assertEquals(listOf("create", "dispatch", "delete"), cards.map { it.operation })
        assertTrue(cards.drop(1).all { it.scheduleJson == null })
    }

    // ---- A2.3 subagent/catalog：目录实卡（reducer 侧整表聚合，同 childId 覆盖）----

    @Test
    fun `subagent catalog 聚合为目录卡同 childId 覆盖`() {
        val r = SessionReducer("t")
        apply(r, 27, "subagent/catalog",
            """{"childId":"sess-1","childCreatedAt":1,"version":3,"name":"checker","mode":"continuable","label":"审查"}""")
        apply(r, 28, "subagent/catalog",
            """{"childId":"sess-2","childCreatedAt":2,"version":3,"name":"worker","mode":"one-shot"}""")
        apply(r, 29, "subagent/catalog",
            """{"childId":"sess-1","childCreatedAt":1,"version":3,"name":"checker-2","mode":"continuable","label":"审查2"}""")
        val card = r.items().filterIsInstance<ChatItem.SubagentCatalogCard>().single()
        assertEquals("subagents", card.key)
        assertEquals(2, card.children.size) // sess-1 同 id 覆盖，不重复
        assertEquals("checker-2", card.children.first { it.childId == "sess-1" }.name)
        assertEquals("one-shot", card.children.first { it.childId == "sess-2" }.mode)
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

    // ---- 快照重放：job 实卡结算在 records 重放下结果一致（幂等/覆盖语义）----

    @Test
    fun `快照 records 重放 job 结果一致`() {
        val r = SessionReducer("t")
        r.applyFrame(json.parseToJsonElement("""{"type":"snapshot","records":[
            {"event":{"type":"job/registered","seq":20,"data":{"jobId":"bash-abc","kind":"bash","label":"ls -la"}}}
        ]}""").jsonObject)
        assertEquals(1, r.items().size)
        assertFalse(r.meta().running)
    }
}
