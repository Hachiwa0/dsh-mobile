package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.ApplyResult
import cloud.chii.dshmobile.domain.addOlder
import cloud.chii.dshmobile.domain.ProcessActivity
import cloud.chii.dshmobile.domain.Publication
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.SessionStatsView
import cloud.chii.dshmobile.domain.liveToolDetail
import cloud.chii.dshmobile.domain.normalizeProcessDetail
import cloud.chii.dshmobile.domain.processActivityOf
import cloud.chii.dshmobile.domain.processDoneTitle
import cloud.chii.dshmobile.domain.processGroupTitle
import cloud.chii.dshmobile.domain.reasoningTailDetail
import cloud.chii.dshmobile.domain.triggerLabel
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.toolItems
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S0 测试骨架：纯 JVM 回放 reducer（计划 §4：domain 不依赖 Android）。
 * golden 原始帧存档见 spike/golden/raw-scratch.jsonl（spike/08-capture.mjs 采集）。
 */
class SessionReducerTest {

    private val json = Json

    private fun frame(s: String) = json.parseToJsonElement(s).jsonObject

    private fun snapshot(vararg events: String): kotlinx.serialization.json.JsonObject {
        val records = events.map { ev ->
            kotlinx.serialization.json.buildJsonObject {
                put("type", "event")
                put("event", json.parseToJsonElement(ev.replace('\n', ' ')))
            }
        }
        return kotlinx.serialization.json.buildJsonObject {
            put("type", "snapshot")
            put("cursor", 1)
            put("hasMore", false)
            putJsonObject("projections") {
                put("asOfSeq", 10)
                putJsonObject("values") {
                    put("title", "测试会话")
                    putJsonObject("tokenUsage") {
                        put("uncachedInputTokens", 100); put("cacheReadTokens", 300)
                        put("cacheWriteTokens", 0); put("outputTokens", 50)
                    }
                    putJsonObject("contextPressure") {
                        put("pressureTokens", 450); put("projectedTokens", 460); put("contextWindow", 131072)
                    }
                    putJsonObject("modelSelection") {
                        putJsonObject("lastUsed") { put("provider", "p"); put("model", "m1"); put("reasoningEffort", "high") }
                        put("next", kotlinx.serialization.json.JsonNull)
                    }
                }
            }
            put("records", kotlinx.serialization.json.JsonArray(records))
        }
    }

    private fun userEvent(seq: Int, text: String) =
        """{"type":"user/message","seq":$seq,"data":{"source":{"kind":"user"},
            "content":[{"type":"text","text":"$text"}]}}"""

    /** 组装 session/page 的 records 形态（元素为 {type:"event",event:{…}}）。 */
    private fun records(vararg events: String): JsonArray = JsonArray(events.map { ev ->
        buildJsonObject {
            put("type", "event")
            put("event", json.parseToJsonElement(ev.replace('\n', ' ')))
        }
    })

    // ==================== 会话统计（StatsDock 活动胶囊数据源；对标 StatsPills.deriveStats） ====================

    /** 裸事件 → applyFrame 的 event 包裹帧（helper 产出裸事件；snapshot() 亦收裸事件，自带包裹）。 */
    private fun eventFrame(ev: String) = frame("""{"type":"event","event":$ev}""")

    private fun turnStart(seq: Int, turn: Int, time: Long) =
        """{"type":"turn/start","seq":$seq,"data":{"turn":$turn,"time":$time}}"""

    private fun turnEnd(seq: Int, turn: Int, time: Long) =
        """{"type":"turn/end","seq":$seq,"data":{"turn":$turn,"reason":"completed","time":$time}}"""

    /** assistant/message：data.time + usage.outputTokens（llmMs 终点 + decodeTokens 近似分子）。 */
    private fun assistantMsg(seq: Int, time: Long, output: Long) =
        """{"type":"assistant/message","seq":$seq,"data":{"time":$time,
            "message":{"role":"assistant","content":[{"type":"text","text":"m$seq"}]},
            "usage":{"inputTokens":10,"outputTokens":$output,"cacheReadTokens":0,"cacheWriteTokens":0}}}"""

    private fun toolCall(seq: Int, callId: String, time: Long) =
        """{"type":"tool/call","seq":$seq,"data":{"turn":1,"callId":"$callId","name":"bash","arguments":"{}","time":$time}}"""

    private fun toolResult(seq: Int, callId: String, time: Long) =
        """{"type":"tool/result","seq":$seq,"data":{"time":$time,"message":{"toolCallId":"$callId","isError":false}}}"""

    /** stats 累计：turns 去重、steps、llmMs（消息−turn起点）、toolMs（配对差）、decodeTokens。 */
    @Test
    fun `stats 累计 turns steps llmMs toolMs decodeTokens`() {
        val r = SessionReducer("s1")
        assertEquals(SessionStatsView(0, 0, 0, 0, 0), r.stats()) // 空会话全零
        r.applyFrame(snapshot())
        r.applyFrame(eventFrame(turnStart(20, 1, 1_000)))
        r.applyFrame(eventFrame(assistantMsg(21, 3_000, 50))) // llm 2000 · decode 50
        r.applyFrame(eventFrame(turnEnd(22, 1, 3_100)))
        r.applyFrame(eventFrame(turnStart(23, 2, 4_000)))
        r.applyFrame(eventFrame(toolCall(24, "c9", 5_000)))
        r.applyFrame(eventFrame(toolResult(25, "c9", 6_500))) // toolMs 1500
        r.applyFrame(eventFrame(assistantMsg(26, 7_000, 30))) // llm 3000 · decode 30
        r.applyFrame(eventFrame(turnEnd(27, 2, 7_100)))
        // 重复 turn 号不重复计数（去重口径同 StatsPills 的 Set<number>）
        r.applyFrame(eventFrame(turnStart(28, 2, 8_000)))
        r.applyFrame(eventFrame(turnEnd(29, 2, 8_100)))
        val s = r.stats()
        assertEquals(2, s.turns)
        assertEquals(2, s.steps)
        assertEquals(5_000L, s.llmMs)
        assertEquals(1_500L, s.toolMs)
        assertEquals(80L, s.decodeTokens)
    }

    /** stats 降级：任一侧缺时间即跳过该项（不引入壁钟）；步数与 decodeTokens 不受影响。 */
    @Test
    fun `stats 缺时间字段时跳过对应累计`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        // turn/start 无 time → 该回合内步骤无 llm 起点
        r.applyFrame(eventFrame("""{"type":"turn/start","seq":30,"data":{"turn":5}}"""))
        r.applyFrame(eventFrame(assistantMsg(31, 9_000, 10))) // 有终点无起点 → llmMs 不计
        // 无 time 的 assistant/message → 步数仍计；usage 缺失 → decodeTokens 不计
        r.applyFrame(eventFrame(
            """{"type":"assistant/message","seq":32,"data":{
                "message":{"role":"assistant","content":[{"type":"text","text":"x"}]},
                "usage":{"inputTokens":1,"outputTokens":7}}}""",
        ))
        r.applyFrame(eventFrame(
            """{"type":"assistant/message","seq":33,"data":{
                "message":{"role":"assistant","content":[{"type":"text","text":"y"}]}}}""",
        ))
        assertEquals(1, r.stats().turns)
        assertEquals(3, r.stats().steps)
        assertEquals(0L, r.stats().llmMs)
        assertEquals(17L, r.stats().decodeTokens) // seq31 输出 10 + seq32 输出 7；seq33 无 usage 不计
        // tool 缺任一侧时间 → toolMs 不计
        r.applyFrame(eventFrame("""{"type":"tool/call","seq":34,"data":{"callId":"c10","name":"read","arguments":"{}"}}"""))
        r.applyFrame(eventFrame(toolResult(35, "c10", 99_000)))
        assertEquals(0L, r.stats().toolMs)
        // turn/end 后消息不再归属该回合（无起点 → 不计 llm）
        r.applyFrame(eventFrame(turnEnd(36, 5, 99_100)))
        r.applyFrame(eventFrame(assistantMsg(37, 100_000, 5)))
        assertEquals(0L, r.stats().llmMs)
    }

    /** stats 防重：同 seq 事件重放（重连重放/快照 records）不重复累计。 */
    @Test
    fun `stats 事件重放不重复累计`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(eventFrame(turnStart(40, 1, 0)))
        r.applyFrame(eventFrame(assistantMsg(41, 2_000, 20)))
        r.applyFrame(eventFrame(toolCall(42, "c11", 3_000)))
        r.applyFrame(eventFrame(toolResult(43, "c11", 3_500)))
        assertEquals(1, r.stats().turns)
        assertEquals(1, r.stats().steps)
        assertEquals(500L, r.stats().toolMs)
        // 同 seq 重放 → seq 去重，统计不变
        r.applyFrame(eventFrame(assistantMsg(41, 2_000, 20)))
        r.applyFrame(eventFrame(toolResult(43, "c11", 3_500)))
        assertEquals(1, r.stats().steps)
        assertEquals(20L, r.stats().decodeTokens)
        assertEquals(500L, r.stats().toolMs)
    }

    /** stats 清理：快照权威——先清零再折 records（重放恰一次）；reset 全零。 */
    @Test
    fun `stats 快照重放先清零且 reset 归零`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(eventFrame(turnStart(50, 1, 0)))
        r.applyFrame(eventFrame(assistantMsg(51, 1_000, 10)))
        assertEquals(1, r.stats().steps)
        // 新 snapshot 内嵌 5 个事件 → 清零后重放，统计恰好一次：
        // turns 1 / steps 2 / llm (2000-1000)+(4000-1000)=4000 / tool 900 / decode 45
        r.applyFrame(snapshot(
            turnStart(50, 1, 1_000),
            assistantMsg(51, 2_000, 20),
            assistantMsg(52, 4_000, 25),
            toolCall(53, "c7", 5_000),
            toolResult(54, "c7", 5_900),
        ))
        assertEquals(SessionStatsView(1, 2, 4_000L, 900L, 45L), r.stats())
        // reset → 全零
        r.reset()
        assertEquals(SessionStatsView(0, 0, 0, 0, 0), r.stats())
    }

    @Test
    fun `snapshot 折叠 records 并发布 Immediate`() {
        val r = SessionReducer("s1")
        val res = r.applyFrame(snapshot(userEvent(1, "你好")))
        assertEquals(Publication.Immediate, res.publication)
        assertTrue(res.changed)
        assertEquals(1, r.items().size)
        assertEquals("测试会话", r.meta().title)
        assertEquals("m1", r.meta().selection?.model)
        assertEquals(460L, r.usageView().used)
        assertEquals(131072L, r.usageView().window)
        assertEquals(400L, r.usageView().usage!!.promptTokens) // 100+300+0
    }

    @Test
    fun `文本增量走 Frame 且按 seq 去重`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(1, "q")))
        val delta = frame("""{"type":"event","event":${userEvent(2, "第二条")}}""")
        assertEquals(Publication.Immediate, r.applyFrame(delta).publication)
        // 同一 seq 重放（重连重放场景）→ None
        assertEquals(ApplyResult.NONE, r.applyFrame(delta))
        assertEquals(2, r.items().size)
    }

    @Test
    fun `流式 delta 进 Frame 闸 提交事件清空草稿`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(1, "q")))
        r.applyFrame(frame("""{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"text-delta","index":0,"text":"he"}}}"""))
        r.applyFrame(frame("""{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"text-delta","index":0,"text":"llo"}}}"""))
        assertEquals(Publication.Frame, r.applyFrame(
            frame("""{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"text-delta","index":0,"text":" world"}}}"""),
        ).publication)
        val tail = r.tailState()
        assertEquals("hello world", (tail!!.blocks[0] as cloud.chii.dshmobile.model.ContentBlock.Text).text)
        // 提交
        val commit = frame(
            """{"type":"event","event":{"type":"assistant/message","seq":20,"data":{
                "message":{"role":"assistant","content":[{"type":"text","text":"hello world"}]},
                "usage":{"inputTokens":10,"outputTokens":5,"cacheReadTokens":0,"cacheWriteTokens":0}}}}""",
        )
        assertEquals(Publication.Immediate, r.applyFrame(commit).publication)
        assertNull(r.tailState())
        assertEquals(2, r.items().size) // user + assistant
    }

    @Test
    fun `usage chunk 刷新上下文但不进累计`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        val before = r.usageView().usage!!.totalTokens
        r.applyFrame(frame("""{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"usage","usage":{"inputTokens":5,"outputTokens":1,"cacheReadTokens":0}}}}"""))
        assertEquals(5L, r.usageView().used)
        assertEquals(before, r.usageView().usage!!.totalTokens) // 累计不变（防重复计算）
    }

    @Test
    fun `reset 清空一切（重连重同步）`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(1, "q")))
        r.reset()
        assertEquals(0, r.items().size)
        assertNull(r.meta().title)
        // reset 后 seq 从 -1 起算：重放 seq=1 重新折叠（重连由 snapshot 全量重置，这里的重放是被允许的）
        assertEquals(Publication.Immediate, r.applyFrame(frame("""{"type":"event","event":${userEvent(1, "q")}}""")).publication)
        assertEquals(1, r.items().size)
    }

    @Test
    fun `注入上下文与未识别事件被忽略`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"runtime-context","seq":30,"data":{"source":{"kind":"runtime-context"},"content":[{"type":"text","text":"sys"}]}}}""",
        )))
        assertEquals(0, r.items().size)
    }

    /** S3.6 图片附件（修改计划-v2 §14.4 接收端）：assistant/message 里的图片引用 → 独立 AttachmentImage 项。 */
    @Test
    fun `assistant 消息里的图片引用生成 AttachmentImage 项`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(1, "看图")))
        val commit = frame(
            """{"type":"event","event":{"type":"assistant/message","seq":20,"data":{
                "message":{"role":"assistant","content":[
                    {"type":"text","text":"这是图"},
                    {"type":"image","attachment":{"attachmentId":"att-1","mediaType":"image/png","bytes":1234,"width":640,"height":480}}
                ]}}}}""",
        )
        assertEquals(Publication.Immediate, r.applyFrame(commit).publication)
        val items = r.items()
        assertEquals(3, items.size) // user + assistant + image
        val img = items[2] as cloud.chii.dshmobile.model.ChatItem.AttachmentImage
        assertEquals("img20-1", img.key)
        assertEquals("att-1", img.attachmentId)
        assertEquals("image/png", img.mediaType)
        assertEquals(640, img.width)
        assertEquals(480, img.height)
        assertEquals(1234L, img.bytes)
    }

    /** S3.6：扁平引用形态（对象直接带 attachmentId）同样识别。 */
    @Test
    fun `扁平 attachmentId 引用也生成 AttachmentImage`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"assistant/message","seq":5,"data":{
                "message":{"role":"assistant","content":[
                    {"attachmentId":"att-flat","mediaType":"image/jpeg","bytes":9,"width":32,"height":16}
                ]}}}}""",
        ))
        val img = r.items().single() as ChatItem.AttachmentImage
        assertEquals("img5-0", img.key)
        assertEquals("att-flat", img.attachmentId)
    }

    /** fix-10 ①：tool/call → tool/result 原位折叠；isError 与顶层 error 双路径判定失败。 */
    @Test
    fun `tool call result 折叠与 isError 判定`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":11,"data":{"callId":"c1","name":"bash","arguments":"{}"}}}""",
        ))
        val call = r.items().single() as ChatItem.ToolResult
        assertEquals("c1", call.callId)
        assertEquals(ToolStatus.Running, call.status)
        // isError:false → Done（原位折叠，不新增项）
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":12,"data":{"message":{"toolCallId":"c1","isError":false}}}}""",
        ))
        assertEquals(1, r.items().size)
        assertEquals(ToolStatus.Done, (r.items().single() as ChatItem.ToolResult).status)
        // isError:true → Error
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":13,"data":{"message":{"toolCallId":"c1","isError":true}}}}""",
        ))
        assertEquals(ToolStatus.Error, (r.items().single() as ChatItem.ToolResult).status)
        // 顶层 error 存在且非 JsonNull → 也判失败
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":14,"data":{"callId":"c1","error":{"name":"ExecError"}}}}""",
        ))
        assertEquals(ToolStatus.Error, (r.items().single() as ChatItem.ToolResult).status)
    }

    /**
     * 0.1 修工具结果丢失：tool/result 携带 message.content text 块 + meta + error 时，
     * reducer 应把真输出文本、原样 meta JSON、错误一句话回填到 ToolResult（wire 结构
     * 与 spike/golden 目录 jsonl 实抓一致：data.message.content=[{type:"text",text:…}]，data.meta 为对象）。
     */
    @Test
    fun `tool result 解析 output meta 与 error`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":11,"data":{"turn":1,"callId":"c1","name":"fs","arguments":"{\"path\":\"a.txt\"}"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":12,"data":{"turn":1,
                "message":{"toolCallId":"c1","isError":false,
                    "content":[{"type":"text","text":"第一行"},{"type":"text","text":"第二行"}]},
                "meta":{"diff":"--- a\\n+++ b"}}}}""",
        ))
        val tr = r.items().single() as ChatItem.ToolResult
        assertEquals(ToolStatus.Done, tr.status)
        // content text 块按序拼接为真输出
        assertEquals("第一行\n第二行", tr.output)
        // meta 原样保存（JSON 字符串，含工具私有字段；原始 JSON 里的 "\\n" 转义序列按字面保留）
        assertEquals("""{"diff":"--- a\\n+++ b"}""", tr.meta)
        assertNull(tr.errorMessage)
        // 入参单独存 arguments（不与输出/摘要互冒充）
        assertEquals("""{"path":"a.txt"}""", tr.arguments)
    }

    /** 0.1：无文本块的 result → output 为 null；顶层 error 拼成一句话入 errorMessage。 */
    @Test
    fun `tool result 无文本块时 output 为 null 且 error 拼接`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":11,"data":{"callId":"c2","name":"bash"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":12,"data":{
                "message":{"toolCallId":"c2","isError":true,"content":[]},
                "error":{"name":"ExecError","code":"E127","reason":"command not found"}}}}""",
        ))
        val tr = r.items().single() as ChatItem.ToolResult
        assertEquals(ToolStatus.Error, tr.status)
        assertNull(tr.output)
        assertEquals("ExecError [E127] command not found", tr.errorMessage)
    }

    /** fix-②：addOlder 头插保持时间升序、seq 水位去重、hasMore 水位写入。 */
    @Test
    fun `addOlder 头插顺序与水位去重`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(5, "新消息")))
        assertEquals(1, r.items().size)
        assertFalse(r.olderAvailable()) // snapshot hasMore=false
        // seq 5 与已有水位重复 → 丢弃；页内升序（服务端真实顺序）2、3 头插后仍保持时间升序
        val res = r.addOlder(
            records(userEvent(2, "早二"), userEvent(3, "早三"), userEvent(5, "重复")),
            hasMore = true,
        )
        assertEquals(Publication.Immediate, res.publication)
        val items = r.items()
        assertEquals(3, items.size)
        assertEquals("早二", (items[0] as ChatItem.User).text)
        assertEquals("早三", (items[1] as ChatItem.User).text)
        assertEquals("新消息", (items[2] as ChatItem.User).text)
        assertEquals(2L, r.oldestSeq()) // 水位下探到本页最旧
        assertTrue(r.olderAvailable()) // hasMore=true
        // 重放已收 seq → 全部被水位滤掉：NONE 且 hasMore 落回 false
        assertEquals(ApplyResult.NONE, r.addOlder(records(userEvent(3, "早三"), userEvent(2, "早二")), hasMore = false))
        assertEquals(3, r.items().size)
        assertFalse(r.olderAvailable())
    }

    /** The next page must use the new oldest sequence and stop only at hasMore=false. */
    @Test
    fun `history pagination loads successive pages from advancing exclusive cursor`() {
        val r = SessionReducer("s1")
        val initial = snapshot(userEvent(30, "new"))
        r.applyFrame(buildJsonObject {
            initial.forEach { (key, value) -> put(key, value) }
            put("hasMore", true)
        })
        assertEquals(30L, r.oldestSeq())
        assertTrue(r.olderAvailable())

        r.addOlder(records(userEvent(20, "middle"), userEvent(21, "middle two")), hasMore = true)
        assertEquals(20L, r.oldestSeq())
        assertTrue(r.olderAvailable())
        r.addOlder(records(userEvent(10, "old"), userEvent(11, "old two")), hasMore = false)
        assertEquals(10L, r.oldestSeq())
        assertFalse(r.olderAvailable())
        assertEquals(listOf("old", "old two", "middle", "middle two", "new"),
            r.items().filterIsInstance<ChatItem.User>().map { it.text })
        assertEquals(listOf("u10", "u11", "u20", "u21", "u30"), r.nodes.value.map { it.key })
    }

    @Test
    fun `non-renderable page advances paging cursor without adding rows`() {
        val r = SessionReducer("s1")
        val initial = snapshot(userEvent(30, "new"))
        r.applyFrame(buildJsonObject {
            initial.forEach { (key, value) -> put(key, value) }
            put("hasMore", true)
        })
        assertEquals(ApplyResult.NONE, r.addOlder(records(
            """{"type":"unknown/event","seq":20,"data":{}}""",
        ), hasMore = true))
        assertEquals(20L, r.oldestSeq())
        assertTrue(r.olderAvailable())
        assertEquals(1, r.items().size)
        r.addOlder(records(userEvent(10, "old")), hasMore = false)
        assertEquals(listOf("old", "new"), r.items().filterIsInstance<ChatItem.User>().map { it.text })
    }

    /** fix-⑧ ③：user/message 带图片 → User + AttachmentImage；纯图无文本不再整条丢弃。 */
    @Test
    fun `user 消息带图片生成 User 与 AttachmentImage 且纯图不丢`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":7,"data":{"source":{"kind":"user"},"content":[
                {"type":"image","attachment":{"attachmentId":"att-u1","mediaType":"image/jpeg","bytes":42,"width":100,"height":80}},
                {"type":"text","text":"带图消息"}]}}}""",
        ))
        var items = r.items()
        assertEquals(2, items.size)
        val u = items[0] as ChatItem.User
        assertEquals("u7", u.key)
        assertEquals("带图消息", u.text)
        val img = items[1] as ChatItem.AttachmentImage
        assertEquals("img7-0", img.key)
        assertEquals("att-u1", img.attachmentId)
        assertEquals("image/jpeg", img.mediaType)
        // 纯图无文本：不再整条丢弃（无文本不落空 User 项，只追加图片项）
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":8,"data":{"source":{"kind":"user"},"content":[
                {"type":"image","attachment":{"attachmentId":"att-u2","mediaType":"image/png","bytes":9,"width":10,"height":10}}]}}}""",
        ))
        items = r.items()
        assertEquals(3, items.size)
        assertEquals("img8-0", (items[2] as ChatItem.AttachmentImage).key)
        // 同 seq 重放（快照重放场景）→ 水位去重，不重复折叠
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":8,"data":{"source":{"kind":"user"},"content":[
                {"type":"image","attachment":{"attachmentId":"att-u2","mediaType":"image/png","bytes":9,"width":10,"height":10}}]}}}""",
        )))
        assertEquals(3, r.items().size)
    }

    // ==================== B1/B6：TailState 活动推导与运行计时 ====================

    /** B1/B6：draft 最后一个 tool 累积器 + 最后一个 reasoning 尾段 + turn/start 计时进 TailState。 */
    @Test
    fun `tailState 携带运行工具与 reasoning 尾段与计时起点`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":50,"data":{"turn":3}}}"""))
        r.applyFrame(frame(
            """{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"reasoning-delta","index":0,"text":"先看结构。\n\n打开目录列出文件。"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"tool-call-delta","index":1,"id":"t1","name":"bash","argumentsDelta":"{\"command\":\"ls -la\"}"}}}""",
        ))
        val tail = r.tailState()!!
        assertEquals("bash", tail.runningToolName)
        assertTrue(tail.runningToolArgsSoFar!!.contains("ls -la"))
        assertTrue(tail.lastReasoningTail!!.endsWith("打开目录列出文件。"))
        assertTrue(tail.runningSinceMs != null) // turn/start 记 epoch ms（B6）
        // turn/end 清空草稿与计时
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":51,"data":{"turn":3,"reason":"completed"}}}"""))
        assertNull(r.tailState())
    }

    // ==================== B3：回合折叠 ====================

    /** B3：tool/call 带 turn 归属；turn/end 把本回合已完成工具行折叠为 ProcessGroup（标题含 done-title 与用时）。 */
    @Test
    fun `turn end 折叠本回合工具行并生成 done-title`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"turn/start","seq":21,"data":{"turn":1,"time":1000}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":22,"data":{"turn":1,"step":0,"callId":"c1","name":"read","arguments":"{\"file_path\":\"a.txt\"}"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":23,"data":{"turn":1,"step":1,"callId":"c2","name":"bash","arguments":"{\"command\":\"ls\"}"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":24,"data":{"turn":1,"message":{"toolCallId":"c1","isError":false}}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":25,"data":{"turn":1,"message":{"toolCallId":"c2","isError":false}}}}""",
        ))
        assertEquals(2, r.items().size) // 折叠前：两个 ToolResult
        val res = r.applyFrame(frame(
            """{"type":"event","event":{"type":"turn/end","seq":26,"data":{"turn":1,"reason":"completed","time":5000}}}""",
        ))
        assertEquals(Publication.Immediate, res.publication) // 折叠是 Immediate 级结构事件
        assertEquals(1, r.items().size)
        val group = r.items().single() as ChatItem.ProcessGroup
        assertEquals("pg1", group.key)
        assertEquals(1L, group.turn)
        // 原生 TurnProcessNodeView 标签只有「已完成 + 用时」；活动摘要
        //（「已读取文件并执行了命令」）是展开后的组头，不进折叠行
        assertEquals("已完成，用时 4秒", group.title)
        assertEquals(4000L, group.durationMs)
        assertFalse(group.autoExpand)
        assertEquals(2, group.toolItems().size)
        assertEquals(ToolStatus.Done, group.toolItems()[0].status)
        assertEquals("c2", group.toolItems()[1].callId)
    }

    /** B3：aborted/interrupted → 「已停止」且默认展开；error → 「处理失败」；无工具行的回合不折叠。 */
    @Test
    fun `aborted 与 error 回合的折叠标题与默认展开`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":31,"data":{"turn":2,"time":0}}}"""))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":32,"data":{"turn":2,"callId":"c3","name":"grep","arguments":"{}"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"turn/end","seq":33,"data":{"turn":2,"reason":"aborted","time":900}}}""",
        ))
        val group = r.items().single() as ChatItem.ProcessGroup
        assertEquals("已停止", group.title)
        assertTrue(group.autoExpand)
        // error 回合（无工具行 → 不折叠，不落 ProcessGroup）
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":34,"data":{"turn":3,"time":0}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":35,"data":{"turn":3,"reason":"error","time":100}}}"""))
        assertEquals(1, r.items().size) // 仍只有 turn 2 的折叠组
        // error 标题单独验证（纯函数覆盖之外，走一遍 reducer 路径）
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":36,"data":{"turn":4,"time":0}}}"""))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":37,"data":{"turn":4,"callId":"c4","name":"bash","arguments":"{}"}}}""",
        ))
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":38,"data":{"turn":4,"reason":"error","time":100}}}"""))
        assertEquals(2, r.items().size)
        assertEquals("处理失败", (r.items()[1] as ChatItem.ProcessGroup).title)
    }

    // ==================== B4：命令行与压缩标记 ====================

    /** B4：command/run 起行、command/done 原位结算（成功带 text；失败标记 error）。 */
    @Test
    fun `command run done 生命周期原位更新`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"command/run","seq":40,"data":{"commandId":"cmd-1","name":"compact","args":"/compact","source":{"kind":"user"}}}}""",
        ))
        assertEquals(1, r.items().size)
        val running = r.items().single() as ChatItem.CommandRow
        assertEquals("cmdcmd-1", running.key)
        assertEquals("compact", running.name)
        assertEquals("/compact", running.args)
        assertTrue(running.running)
        // done success：原位更新，不新增项
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"command/done","seq":41,"data":{"commandId":"cmd-1","kind":"success","text":"已压缩上下文"}}}""",
        ))
        assertEquals(1, r.items().size)
        val done = r.items().single() as ChatItem.CommandRow
        assertFalse(done.running)
        assertEquals(true, done.success)
        assertEquals("已压缩上下文", done.outcomeText)
        // 第二条命令失败路径
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"command/run","seq":42,"data":{"commandId":"cmd-2","name":"compact"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"command/done","seq":43,"data":{"commandId":"cmd-2","kind":"error","text":"provider 超时"}}}""",
        ))
        assertEquals(2, r.items().size)
        val failed = r.items()[1] as ChatItem.CommandRow
        assertFalse(failed.running)
        assertEquals(false, failed.success)
        assertEquals("provider 超时", failed.outcomeText)
    }

    /** B4：compact-checkpoint 的 user/message 不得渲染成用户气泡（现状 bug 回归）；无 summary 配对 → 无计数版。 */
    @Test
    fun `checkpoint 不产生用户气泡且无配对时落无计数版`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":45,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp1"},
                "content":[{"type":"text","text":"[巨长压缩指令，绝不能渲染成用户气泡]"}]}}}""",
        ))
        assertEquals(1, r.items().size)
        val marker = r.items().single() as ChatItem.CompactionMarker
        assertEquals("cp45", marker.key)
        assertEquals("cmp1", marker.compactionId)
        assertNull(marker.itemCount) // 未配对 → 无计数版
        assertNull(marker.tokenCount)
        assertNull(marker.summaryText)
    }

    /** B4：compaction/summary（log-only 不落项）与 checkpoint 按 compactionId 配对 → 计数 + token + 摘要。 */
    @Test
    fun `marker 计数与 token 来自 summary 配对`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"compaction/summary","seq":46,"data":{"compactionId":"cmp2",
                "summary":[{"type":"text","text":"摘要一段"},{"type":"text","text":"摘要二段"}],
                "shadowedSeqs":[3,4,5],"shadowedTokenCount":4567,"provider":"p"}}}""",
        ))
        assertEquals(0, r.items().size) // log-only：summary 事件本身不落项
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":47,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp2"},
                "content":[{"type":"text","text":"checkpoint"}]}}}""",
        ))
        assertEquals(1, r.items().size)
        val marker = r.items().single() as ChatItem.CompactionMarker
        assertEquals(3, marker.itemCount) // shadowedSeqs.size
        assertEquals(4567L, marker.tokenCount)
        assertEquals("摘要一段\n\n摘要二段", marker.summaryText)
    }

    // ==================== 回放回归（快照重放/乱序） ====================

    /** 回归 a：跨页加载时 tool/result 乱序到达（call 已在当前 items）→ 原位替换不新增项；
     *  同页 call+result 成对 → 单条 Done 行，不产生 Running 残留。 */
    @Test
    fun `addOlder 跨页 result 乱序到达原位替换`() {
        val r = SessionReducer("s1")
        // 快照已含 seq20 的 tool/call（Running）——call 行先于更早页的 result 展示
        r.applyFrame(snapshot(
            """{"type":"tool/call","seq":20,"data":{"turn":2,"callId":"c-cross","name":"bash","arguments":"{}","time":5000}}""",
        ))
        assertEquals(ToolStatus.Running, (r.items().single() as ChatItem.ToolResult).status)
        // 更早页（seq 严格 < oldestSeq）只带 result，乱序补到 → 原位替换为 Done，不新增项
        val res = r.addOlder(records(
            """{"type":"tool/result","seq":19,"data":{"time":6000,"message":{"toolCallId":"c-cross","isError":false}}}""",
        ), hasMore = true)
        assertEquals(Publication.Immediate, res.publication)
        val items = r.items()
        assertEquals(1, items.size)
        assertEquals(ToolStatus.Done, (items.single() as ChatItem.ToolResult).status)
        // 第二页内 call+result 成对（result 紧随其后到达）→ 单条 Done，无 Running 残留
        r.addOlder(records(
            """{"type":"tool/call","seq":10,"data":{"turn":1,"callId":"c-page","name":"read","arguments":"{}","time":1000}}""",
            """{"type":"tool/result","seq":11,"data":{"time":1200,"message":{"toolCallId":"c-page","isError":false}}}""",
        ), hasMore = false)
        val all = r.items()
        assertEquals(2, all.size)
        assertEquals(ToolStatus.Done, (all[0] as ChatItem.ToolResult).status)
        assertEquals(ToolStatus.Done, (all[1] as ChatItem.ToolResult).status)
    }

    /** 回归 b：快照重放里 compaction/summary 先于 checkpoint 到达（乱序/重放序）→
     *  CompactionMarker 仍按 compactionId 配对成功，计数/token/摘要齐全，且只落一个 marker。 */
    @Test
    fun `快照重放 summary 先于 checkpoint 到达仍配对成功`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(
            """{"type":"compaction/summary","seq":60,"data":{"compactionId":"cmp-r",
                "summary":[{"type":"text","text":"重放摘要"}],"shadowedSeqs":[1,2,3,4],"shadowedTokenCount":8901}}""",
            """{"type":"user/message","seq":61,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp-r"},
                "content":[{"type":"text","text":"checkpoint"}]}}""",
        ))
        val items = r.items()
        assertEquals(1, items.size)
        val marker = items.single() as ChatItem.CompactionMarker
        assertEquals("cmp-r", marker.compactionId)
        assertEquals(4, marker.itemCount) // 不丢计数
        assertEquals(8901L, marker.tokenCount)
        assertEquals("重放摘要", marker.summaryText)
        // checkpoint 同 seq 重放（重连重放）→ 水位去重，不产生第二个 marker
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":61,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp-r"},
                "content":[{"type":"text","text":"checkpoint"}]}}}""",
        )))
        assertEquals(1, r.items().size)
    }

    /** 回归 c：同 turn 重复 turn/end 幂等——折叠组不重复、不重建，items 数量不变。 */
    @Test
    fun `同 turn 重复 turn end 幂等`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":70,"data":{"turn":9,"time":0}}}"""))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/call","seq":71,"data":{"turn":9,"callId":"c9","name":"bash","arguments":"{}"}}}""",
        ))
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"tool/result","seq":72,"data":{"message":{"toolCallId":"c9","isError":false}}}}""",
        ))
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":73,"data":{"turn":9,"reason":"completed","time":4000}}}"""))
        assertEquals(1, r.items().size)
        val group = r.items().single() as ChatItem.ProcessGroup
        assertEquals("pg9", group.key)
        // 同 turn、不同 seq 的重复 turn/end（重放/乱序）→ 不再折叠出第二个组，幂等
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":74,"data":{"turn":9,"reason":"completed","time":4500}}}"""))
        assertEquals(1, r.items().size)
        val again = r.items().single() as ChatItem.ProcessGroup
        assertEquals("pg9", again.key)
        assertEquals(1, again.toolItems().size) // 首次折叠结果原样保留，未被二次重建
    }

    @Test
    fun `completed turn preserves process runs around intermediate reply`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/start","seq":80,"data":{"turn":10,"time":0}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"tool/call","seq":81,"data":{"turn":10,"callId":"c1","name":"bash","arguments":"{}"}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"tool/result","seq":82,"data":{"message":{"toolCallId":"c1","isError":false}}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"assistant/message","seq":83,"data":{"turn":10,"message":{"content":[{"type":"text","text":"intermediate"}]}}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"tool/call","seq":84,"data":{"turn":10,"callId":"c2","name":"bash","arguments":"{}"}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"tool/result","seq":85,"data":{"message":{"toolCallId":"c2","isError":false}}}}"""))
        r.applyFrame(frame("""{"type":"event","event":{"type":"turn/end","seq":86,"data":{"turn":10,"reason":"completed","time":4000}}}"""))
        val group = r.items().filterIsInstance<ChatItem.ProcessGroup>().single()
        assertEquals(2, group.runs.size)
        assertEquals(listOf("c1", "c2"), group.runs.flatMap { it.members }
            .filterIsInstance<ChatItem.ProcessMember.Tool>().map { it.item.callId })
        assertEquals("a83", group.runs[1].afterReplyKey)
    }

    // ==================== B5：trigger 行 ====================

    /** B5：goal/schedule/subagent(+reason) 映射文案；retry 空 content 不显示；注入类与未知 kind 维持丢弃。 */
    @Test
    fun `task notifications retain host clock and expandable text`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(eventFrame("""{"type":"user/message","seq":51,"time":1796745600000,"data":{"source":{"kind":"agent-message"},"content":[{"type":"text","text":"任务正文"}]}}"""))
        r.applyFrame(eventFrame("""{"type":"user/message","seq":52,"data":{"source":{"kind":"subagent-settled","reason":"error","stopReason":"completed"},"content":[{"type":"text","text":"完成报告"}]}}"""))
        val rows = r.items().filterIsInstance<ChatItem.TriggerRow>()
        assertEquals("收到任务消息", rows[0].label)
        assertEquals(1796745600000L, rows[0].timeMs)
        assertEquals("任务正文", rows[0].body)
        assertEquals("子智能体已完成任务", rows[1].label)
        assertEquals("完成报告", rows[1].body)
    }

    @Test
    fun `trigger 行按 kind 映射且注入维持丢弃`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":51,"data":{"source":{"kind":"goal"},"content":[{"type":"text","text":"继续"}]}}}""",
        ))
        assertEquals("继续执行目标", (r.items().single() as ChatItem.TriggerRow).label)
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":52,"data":{"source":{"kind":"schedule"},"content":[]}}}""",
        ))
        assertEquals(2, r.items().size)
        assertEquals("自动化任务", (r.items()[1] as ChatItem.TriggerRow).label)
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":53,"data":{"source":{"kind":"subagent","reason":"completed"},"content":[]}}}""",
        ))
        assertEquals("子智能体已完成任务", (r.items()[2] as ChatItem.TriggerRow).label)
        // retry 且 content 空 → 不显示
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":54,"data":{"source":{"kind":"retry"},"content":[]}}}""",
        )))
        assertEquals(3, r.items().size)
        // 注入类（runtime-context）与未知 kind 维持丢弃
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":55,"data":{"source":{"kind":"runtime-context"},"content":[{"type":"text","text":"ctx"}]}}}""",
        )))
        assertEquals(ApplyResult.NONE, r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":56,"data":{"source":{"kind":"mystery"},"content":[{"type":"text","text":"?"}]}}}""",
        )))
        assertEquals(3, r.items().size)
    }

    // ==================== 纯函数：活动分类 / detail / done-title / trigger 文案 ====================

    /** B1：工具名 → 类别与原生 process-activity.ts activity() 完全一致。 */
    @Test
    fun `活动分类与原生一致`() {
        assertEquals(ProcessActivity.Read, processActivityOf("read"))
        assertEquals(ProcessActivity.ReadImage, processActivityOf("read_image"))
        assertEquals(ProcessActivity.Search, processActivityOf("grep"))
        assertEquals(ProcessActivity.Search, processActivityOf("glob"))
        assertEquals(ProcessActivity.Search, processActivityOf("session_inspect"))
        assertEquals(ProcessActivity.Write, processActivityOf("write"))
        assertEquals(ProcessActivity.Edit, processActivityOf("edit"))
        assertEquals(ProcessActivity.Edit, processActivityOf("apply_patch"))
        assertEquals(ProcessActivity.Commands, processActivityOf("bash"))
        assertEquals(ProcessActivity.Commands, processActivityOf("pwsh"))
        assertEquals(ProcessActivity.Commands, processActivityOf("exec_command"))
        assertEquals(ProcessActivity.Commands, processActivityOf("write_stdin"))
        assertEquals(ProcessActivity.Commands, processActivityOf("terminal_focus"))
        assertEquals(ProcessActivity.Code, processActivityOf("run_code"))
        assertEquals(ProcessActivity.WebSearch, processActivityOf("web_search"))
        assertEquals(ProcessActivity.WebFetch, processActivityOf("web_fetch"))
        assertEquals(ProcessActivity.Subagents, processActivityOf("subagent"))
        assertEquals(ProcessActivity.Subagents, processActivityOf("subagent_stop"))
        assertEquals(ProcessActivity.Plan, processActivityOf("todo_write"))
        assertEquals(ProcessActivity.Plan, processActivityOf("create_goal"))
        assertEquals(ProcessActivity.Plan, processActivityOf("update_goal"))
        assertEquals(ProcessActivity.Plan, processActivityOf("get_goal"))
        assertEquals(ProcessActivity.Questions, processActivityOf("ask_user_question"))
        assertEquals(ProcessActivity.Questions, processActivityOf("request_user_input"))
        assertEquals(ProcessActivity.Tools, processActivityOf("mystery_tool"))
    }

    /** B1：detail 键优先级、数组 join、160 截断、流式未闭合 JSON 的字符串扫描兜底、reasoning 尾段。 */
    @Test
    fun `detail 提取的键优先级与归一`() {
        // 键优先级：command 早于 file_path
        assertEquals("git status", liveToolDetail("""{"file_path":"a.txt","command":"git status"}"""))
        // 全字符串数组 join「，」（queries 早于 url）
        assertEquals("a，b", liveToolDetail("""{"url":"http://x","queries":["a","b"]}"""))
        // 160 字符截断加 …
        val long = "长".repeat(300)
        val d = liveToolDetail("""{"title":"$long"}""")
        assertEquals(160, d.length)
        assertTrue(d.endsWith("…"))
        assertEquals(normalizeProcessDetail(long), d)
        // 流式未闭合 JSON：原始文本扫描出字符串值
        assertEquals("git st", liveToolDetail("""{"command":"git st"""))
        // questions 对象数组取 question 字段
        assertEquals("问题一，问题二", liveToolDetail("""{"questions":[{"question":"问题一"},{"question":"问题二"}]}"""))
        // 空入参
        assertEquals("", liveToolDetail(null))
        assertEquals("", liveToolDetail(""))
        // reasoning 尾段：最后一段、去 **、压缩空白
        assertEquals("第二段 重点", reasoningTailDetail("第一段。\n\n第二段 **重点**"))
        assertEquals("", reasoningTailDetail(null))
    }

    /** B3：done-title 组合规则（两句「并」、共享「已」前缀去重、三句逗号、超三类加「等」）与折叠标题。 */
    @Test
    fun `done-title 与折叠标题规则`() {
        assertEquals("已读取文件并执行了命令", processDoneTitle(listOf("read", "bash")))
        // 双方都带「已」前缀 → 第二句去前缀
        assertEquals("已读取文件并搜索代码", processDoneTitle(listOf("read", "grep")))
        // 并列次数按首现顺序
        assertEquals("已读取文件，已搜索代码，已写入文件", processDoneTitle(listOf("read", "grep", "write")))
        // 超过三类 → 逗号连接 + 「等」
        assertEquals("已读取文件，已搜索代码，执行了命令等", processDoneTitle(listOf("read", "grep", "bash", "web_search")))
        // 折叠标题：aborted/interrupted/error 覆盖；正常无类别 → 已完成；用时 ≥1s 才带时长
        assertEquals("已停止", processGroupTitle(listOf("bash"), "aborted", 4000))
        assertEquals("已停止", processGroupTitle(emptyList(), "interrupted", null))
        assertEquals("处理失败", processGroupTitle(listOf("bash"), "error", 4000))
        assertEquals("已完成", processGroupTitle(emptyList(), "completed", 500))
        assertEquals("已完成，用时 2秒", processGroupTitle(emptyList(), "completed", 2500))
    }

    /** B5：trigger 文案映射（含 subagent reason 五态与其余回退）。 */
    @Test
    fun `trigger 文案映射`() {
        assertEquals("继续执行目标", triggerLabel("goal", null))
        assertEquals("自动化任务", triggerLabel("schedule", null))
        assertEquals("收到任务消息", triggerLabel("agent-message", null))
        assertEquals("收到团队消息", triggerLabel("team-message", null))
        assertEquals("后台任务状态更新", triggerLabel("job", null))
        assertEquals("子智能体已完成任务", triggerLabel("subagent", "completed"))
        assertEquals("子智能体任务已停止", triggerLabel("subagent", "aborted"))
        assertEquals("子智能体执行失败", triggerLabel("subagent", "error"))
        assertEquals("子智能体已达 token 上限", triggerLabel("subagent", "max-tokens"))
        assertEquals("子智能体拒绝执行", triggerLabel("subagent", "refusal"))
        assertEquals("子任务状态更新", triggerLabel("subagent", null))
        assertEquals("子任务状态更新", triggerLabel("subagent", "weird-reason"))
        assertNull(triggerLabel("runtime-context", null))
        assertNull(triggerLabel("mystery", null))
    }

    // ==================== 卡1/卡2：历史分页压缩标记 + summary 晚到回填 ====================

    /** 卡1：历史页 records 含 compaction/summary + compact-checkpoint → addOlder 落计数版 CompactionMarker（不再丢标记）。 */
    @Test
    fun `addOlder 历史页压缩标记与 summary 配对不丢`() {
        val r = SessionReducer("s1")
        // 快照含 seq30 的普通用户消息（建立水位 oldestSeq=30）
        r.applyFrame(snapshot(userEvent(30, "当前消息")))
        // 更早历史页：summary(seq10) → checkpoint(seq12)，同页按 seq 排序重放
        r.addOlder(records(
            """{"type":"compaction/summary","seq":10,"data":{"compactionId":"cmp-h",
                "summary":[{"type":"text","text":"历史摘要"}],"shadowedSeqs":[1,2,3],"shadowedTokenCount":1234}}""",
            """{"type":"user/message","seq":12,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp-h"},
                "content":[{"type":"text","text":"checkpoint"}]}}""",
        ), hasMore = false)
        val items = r.items()
        assertEquals(2, items.size) // marker + 快照里的用户消息
        val marker = items[0] as ChatItem.CompactionMarker
        assertEquals("cp12", marker.key)
        assertEquals("cmp-h", marker.compactionId)
        assertEquals(3, marker.itemCount)
        assertEquals(1234L, marker.tokenCount)
        assertEquals("历史摘要", marker.summaryText)
        // 检查点不得被渲染成用户气泡（历史页同样维持该语义）
        assertTrue(items.none { it is ChatItem.User && it.text == "checkpoint" })
    }

    /** 卡1 跨页：checkpoint 在更早页、summary 在更晚页（已提交 items）→ 跨页配对成功。 */
    @Test
    fun `addOlder 跨页 summary 先于 checkpoint 仍配对`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot(userEvent(30, "当前")))
        // 第一页更早历史：只有 checkpoint（summary 在更晚的页，尚未取到）→ 落无计数 marker
        r.addOlder(records(
            """{"type":"user/message","seq":12,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp-x"},
                "content":[{"type":"text","text":"checkpoint"}]}}""",
        ), hasMore = true)
        val m0 = r.items()[0] as ChatItem.CompactionMarker
        assertEquals(null, m0.itemCount)
        // 第二页（更早）：summary(seq10) → 回填已提交 items 里的未配对 marker
        r.addOlder(records(
            """{"type":"compaction/summary","seq":10,"data":{"compactionId":"cmp-x",
                "summary":[{"type":"text","text":"跨页摘要"}],"shadowedSeqs":[1,2],"shadowedTokenCount":777}}""",
        ), hasMore = false)
        val m1 = r.items()[0] as ChatItem.CompactionMarker // 回填原位（不新增、不移动 marker）
        assertEquals("cmp-x", m1.compactionId)
        assertEquals(2, m1.itemCount)
        assertEquals(777L, m1.tokenCount)
        assertEquals("跨页摘要", m1.summaryText)
    }

    /** 卡2（实时）：checkpoint 先到落无计数 marker 并登记；summary 晚到原位回填计数/tokens/摘要。 */
    @Test
    fun `实时流 summary 晚于 checkpoint 回填 marker`() {
        val r = SessionReducer("s1")
        r.applyFrame(snapshot())
        // checkpoint 先到（无配对 summary）→ 无计数版 marker
        r.applyFrame(frame(
            """{"type":"event","event":{"type":"user/message","seq":45,"data":{"source":{"kind":"compact-checkpoint","compactionId":"cmp-late"},
                "content":[{"type":"text","text":"checkpoint"}]}}}""",
        ))
        val m0 = r.items().single() as ChatItem.CompactionMarker
        assertEquals(null, m0.itemCount)
        assertEquals(null, m0.tokenCount)
        // summary 晚到 → 原位回填，不新增 marker
        assertEquals(Publication.Immediate, r.applyFrame(frame(
            """{"type":"event","event":{"type":"compaction/summary","seq":46,"data":{"compactionId":"cmp-late",
                "summary":[{"type":"text","text":"晚到摘要"}],"shadowedSeqs":[1,2,3],"shadowedTokenCount":555}}}""",
        )).publication)
        assertEquals(1, r.items().size)
        val m1 = r.items().single() as ChatItem.CompactionMarker
        assertEquals(3, m1.itemCount)
        assertEquals(555L, m1.tokenCount)
        assertEquals("晚到摘要", m1.summaryText)
    }
}
