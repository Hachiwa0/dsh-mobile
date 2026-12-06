package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 1.4（审计方案 §5 阶段 1.4 修流式协议）单测。
 *
 * golden 实抓（spike/golden 目录 jsonl）已含 assistant-stream 的 start/end 帧（各 1 帧、
 * chunk 29 帧），由 GoldenReplayTest 全量回放覆盖主链路；本文件手工构造 wire JSON
 * 覆盖 golden 未覆盖的异常分支：乱序/旧 revision 丢弃、attemptId 分代守卫、
 * end 缺失新 start 废弃旧草稿、abandoned 结算、snapshot.assistantStream 恢复。
 *
 * wire 结构依据：dsh-api-session-controller/src/types.ts:500-556（帧与 baseline）、
 * dsh-llm lib/types/assistant-stream.ts（紧凑记录 text-chunks/reasoning-chunks/
 * tool-call-chunks/chunk 的展开形态，已用原生 expandAssistantStream 实证）。
 */
class SessionReducerStreamTest {

    private val json = Json
    private fun frame(s: String) = json.parseToJsonElement(s).let { it as kotlinx.serialization.json.JsonObject }

    /** 组一个 assistant-stream 外层帧（mux item）。 */
    private fun streamFrame(inner: String) =
        frame("""{"type":"assistant-stream","frame":$inner}""")

    private fun start(attemptId: String, revision: Long = 1, turn: Int = 1) = streamFrame(
        """{"type":"start","attemptId":"$attemptId","revision":$revision,"startedAfterSeq":10,"turn":$turn,"step":1}""",
    )

    private fun chunk(attemptId: String, revision: Long, index: Long, inner: String) = streamFrame(
        """{"type":"chunk","attemptId":"$attemptId","revision":$revision,"index":$index,"time":1000,"chunk":$inner}""",
    )

    private fun textDelta(text: String, index: Int = 0) =
        """{"type":"text-delta","index":$index,"text":"$text"}"""

    private fun end(attemptId: String, revision: Long, outcome: String) = streamFrame(
        """{"type":"end","attemptId":"$attemptId","revision":$revision,"index":5,"outcome":$outcome}""",
    )

    private val committed = """{"kind":"committed","eventType":"assistant/message","seq":18}"""
    private val abandoned = """{"kind":"abandoned"}"""

    private fun draftText(r: SessionReducer): String? =
        r.tailState()?.blocks?.filterIsInstance<ContentBlock.Text>()?.joinToString("") { it.text }

    private fun committedText(a: ChatItem.Assistant): String =
        a.blocks.filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }

    // ==================== start/chunk/end 主链路 ====================

    @Test
    fun `start 后 chunk 累积草稿 end committed 收束`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("你好")))
        r.applyFrame(chunk("att-1", 3, 1, textDelta("，世界")))
        assertEquals("你好，世界", draftText(r))
        assertTrue("流式期间 meta.running 应为真", r.meta().running)
        // end（committed）：草稿收束，正式项由 assistant/message 事件落盘
        r.applyFrame(end("att-1", 4, committed))
        assertEquals("end 后草稿应清空", null, r.tailState())
    }

    @Test
    fun `end committed 后 assistant message 正常提交不双计`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("草稿")))
        r.applyFrame(end("att-1", 3, committed))
        // 正式提交事件（既有路径，结构同 golden 抓包 seq 18）
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"assistant/message","seq":18,"data":{"usage":null,"message":{"content":[{"type":"text","text":"正式消息"}]}}}}""",
        ))
        val assistants = r.items().filterIsInstance<ChatItem.Assistant>()
        assertEquals("正式消息只应提交一条", 1, assistants.size)
        assertEquals("正式消息", committedText(assistants.single()))
    }

    // ==================== 分代守卫 ====================

    @Test
    fun `乱序旧 revision chunk 帧丢弃不重复追加`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("第一")))
        // 旧 revision（乱序/重放）：revision=1 小于已推进的 2 → 必须丢弃
        r.applyFrame(chunk("att-1", 1, 1, textDelta("重复")))
        assertEquals("旧 revision 帧不应追加", "第一", draftText(r))
        // 新帧继续正常追加
        r.applyFrame(chunk("att-1", 3, 1, textDelta("第二")))
        assertEquals("第一第二", draftText(r))
    }

    @Test
    fun `attemptId 不匹配的 chunk 帧丢弃`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        // 另一尝试的 chunk（未见过其 start）：丢弃
        r.applyFrame(chunk("att-2", 2, 0, textDelta("别的尝试")))
        assertEquals("他代 chunk 不应进当前草稿", null, r.tailState())
    }

    @Test
    fun `稠密位置不对齐的 chunk 帧丢弃`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("甲")))
        // 中间丢帧：index=2 越过期望的 1 → 丢弃
        r.applyFrame(chunk("att-1", 3, 2, textDelta("越帧")))
        assertEquals("甲", draftText(r))
    }

    @Test
    fun `end 缺失新 start 到来旧草稿废弃`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("旧草稿")))
        // end 缺失（断线），新回合 start 直接到
        r.applyFrame(start("att-2", revision = 1, turn = 2))
        r.applyFrame(chunk("att-2", 2, 0, textDelta("新草稿")))
        assertEquals("旧代草稿应随新 start 废弃", "新草稿", draftText(r))
    }

    @Test
    fun `end abandoned 草稿收束不落幻影`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("中断前的部分")))
        r.applyFrame(end("att-1", 3, abandoned))
        assertEquals("abandoned 后草稿应清空", null, r.tailState())
        assertFalse(r.meta().running)
    }

    @Test
    fun `旧尝试迟到的 end 不误清新代草稿`() {
        val r = SessionReducer("s")
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("旧")))
        r.applyFrame(start("att-2", turn = 2))
        r.applyFrame(chunk("att-2", 2, 0, textDelta("新")))
        // att-1 的迟到 end：不得清掉 att-2 的草稿
        r.applyFrame(end("att-1", 9, abandoned))
        assertEquals("新", draftText(r))
    }

    /** 旧 wire 兼容：无 attemptId 的 chunk 帧（既有单测/旧抓包形态）不受守卫影响。 */
    @Test
    fun `无 attemptId 的旧 wire chunk 帧仍走兼容路径`() {
        val r = SessionReducer("s")
        r.applyFrame(frame("""{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"text-delta","index":0,"text":"旧格式"}}}"""))
        assertEquals("旧格式", draftText(r))
    }

    // ==================== snapshot.assistantStream 恢复（中途进入不空白） ====================

    /** 构造含 assistantStream baseline 的 snapshot mux 帧（结构对照 types.ts:500-518）。 */
    private fun snapshotWithBaseline(attemptId: String, streamRecords: String): kotlinx.serialization.json.JsonObject {
        val baseline = """
            {"type":"snapshot","cursor":3,"hasMore":false,
             "assistantStream":{"revision":42,"activeAttempt":{
                "attemptId":"$attemptId","startedAfterSeq":14,"turn":1,"step":2,
                "nextIndex":7,"stream":$streamRecords}},
             "projections":{"asOfSeq":14,"values":{}},
             "records":[]}
        """.trimIndent().replace('\n', ' ')
        return frame(baseline)
    }

    @Test
    fun `snapshot 含 activeAttempt 时立即恢复流式草稿`() {
        val r = SessionReducer("s")
        r.applyFrame(snapshotWithBaseline(
            "att-9",
            // 紧凑记录：text-chunks（两段打包）+ tool-call-chunks（args 两段打包）——
            // 展开形态已用原生 expandAssistantStream 实证（texts/args 逐条拼接、块号同 index）
            """
            [{"type":"text-chunks","time0":100,"index":0,"dt":[5],"texts":["已生成的","部分文本"]},
             {"type":"tool-call-chunks","time0":200,"index":1,"dt":[5],"id":"t1","name":"bash","args":["{\"command\":","\"ls\"}"]}]
            """.trimIndent().replace('\n', ' '),
        ))
        val tail = r.tailState()
        assertNotNull("中途进入应有流式草稿（不再空白）", tail)
        val text = tail!!.blocks.filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }
        assertEquals("已生成的部分文本", text)
        val tool = tail.blocks.filterIsInstance<ContentBlock.ToolCall>().single()
        assertEquals("bash", tool.name)
        assertEquals("{\"command\":\"ls\"}", tool.arguments)
        assertTrue("恢复的草稿应处于流式态", r.meta().running)
    }

    @Test
    fun `snapshot 恢复后实时 chunk 按 nextIndex 接续追加`() {
        val r = SessionReducer("s")
        r.applyFrame(snapshotWithBaseline(
            "att-9",
            """[{"type":"text-chunks","time0":100,"index":0,"dt":[],"texts":["已生成"]}]""",
        ))
        // baseline.nextIndex=7 → 实时帧从 index=7 接续；index=6（补发旧帧）应被丢弃
        r.applyFrame(chunk("att-9", 43, 6, textDelta("旧帧")))
        assertEquals("已生成", draftText(r))
        r.applyFrame(chunk("att-9", 44, 7, textDelta("接续")))
        assertEquals("已生成接续", draftText(r))
    }

    @Test
    fun `snapshot 无 activeAttempt 不留残根`() {
        val r = SessionReducer("s")
        // 先喂出一点草稿，再收无 baseline 的快照（会话已空闲）
        r.applyFrame(start("att-1"))
        r.applyFrame(chunk("att-1", 2, 0, textDelta("残留")))
        r.applyFrame(frame(
            """
            {"type":"snapshot","cursor":9,"hasMore":false,
             "assistantStream":null,
             "projections":{"asOfSeq":20,"values":{}},"records":[]}
            """.trimIndent().replace('\n', ' '),
        ))
        assertEquals("空闲快照后不得残留草稿", null, r.tailState())
        // 旧尝试的迟到 chunk 也不得复活草稿
        r.applyFrame(chunk("att-1", 3, 1, textDelta("幽灵")))
        assertEquals(null, r.tailState())
    }

    @Test
    fun `snapshot 紧凑 chunk 记录透传 usage 进上下文压力`() {
        val r = SessionReducer("s")
        r.applyFrame(snapshotWithBaseline(
            "att-9",
            """[{"type":"chunk","time":300,"chunk":{"type":"usage","usage":{"inputTokens":11,"cacheReadTokens":0,"cacheWriteTokens":0,"outputTokens":2}}}]""",
        ))
        assertEquals("usage 记录应更新上下文压力", 11L, r.usageView().used)
    }
}
