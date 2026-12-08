package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.DeliverablesFold
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.deliverablePath
import cloud.chii.dshmobile.domain.turnMutationPaths
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.7「turn 尾变更文件卡」纯逻辑单测（聚合口径见 domain/SessionReducerDeliverables.kt
 * 文件头注释；原生参照 dsh-client-ui-deliverables/src/client/turn-deliverables.ts）。
 */
class DeliverablesCardLogicTest {

    private fun obj(s: String) = Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject

    // ---- deliverablePath：单调用路径提取 ----

    @Test
    fun `write 需要字符串 content 才算变更`() {
        assertEquals(
            "/ws/a.txt",
            deliverablePath("write", """{"file_path":"/ws/a.txt","content":"hi"}""", null),
        )
        // 无 content（畸形调用）→ 不算变更（原生 write 校验同款）
        assertNull(deliverablePath("write", """{"file_path":"/ws/a.txt"}""", null))
    }

    @Test
    fun `edit 要求 old_string 非空且与 new_string 不同`() {
        assertEquals(
            "/ws/b.kt",
            deliverablePath("edit", """{"file_path":"/ws/b.kt","old_string":"a","new_string":"b"}""", null),
        )
        assertNull(deliverablePath("edit", """{"file_path":"/ws/b.kt","old_string":"a","new_string":"a"}""", null))
        assertNull(deliverablePath("edit", """{"file_path":"/ws/b.kt"}""", null))
    }

    @Test
    fun `apply_patch 取 file_path 或 path`() {
        assertEquals("/ws/c.md", deliverablePath("apply_patch", """{"path":"/ws/c.md"}""", null))
        assertEquals("/ws/c.md", deliverablePath("apply_patch", """{"file_path":"/ws/c.md"}""", null))
    }

    @Test
    fun `meta_path 优先于入参路径且非变更工具不提取`() {
        // meta.path（宿主记录的绝对路径）优先（原生 mutationResultPath 同序）
        assertEquals(
            "/abs/d.txt",
            deliverablePath(
                "write",
                """{"file_path":"d.txt","content":"x"}""",
                """{"path":"/abs/d.txt"}""",
            ),
        )
        // read / bash 等非变更工具一律 null
        assertNull(deliverablePath("read", """{"file_path":"/ws/a.txt"}""", null))
        assertNull(deliverablePath("bash", """{"command":"ls"}""", null))
        // 畸形 JSON 防御：null 不抛
        assertNull(deliverablePath("write", "not-json", null))
    }

    // ---- turnMutationPaths：回合聚合（first-seen 去重保序、失败不计）----

    private fun tool(
        callId: String,
        name: String,
        turn: Long,
        status: ToolStatus = ToolStatus.Done,
        arguments: String? = null,
        meta: String? = null,
    ) = ChatItem.ToolResult(
        key = "tc$callId", callId = callId, name = name, status = status,
        summary = "", turn = turn, arguments = arguments, meta = meta,
    )

    @Test
    fun `聚合保序去重且只计本回合成功变更`() {
        val items = listOf(
            tool("1", "read", 1, arguments = """{"file_path":"/ws/a.txt"}"""),
            tool("2", "write", 1, arguments = """{"file_path":"/ws/w.txt","content":"x"}"""),
            tool("3", "edit", 1, arguments = """{"file_path":"/ws/w.txt","old_string":"x","new_string":"y"}"""), // 同文件重改 → 去重
            tool("4", "bash", 1, arguments = """{"command":"ls"}"""),
            tool("5", "write", 1, status = ToolStatus.Error, arguments = """{"file_path":"/ws/bad.txt","content":"x"}"""), // 失败不计
            tool("6", "write", 2, arguments = """{"file_path":"/ws/other.txt","content":"x"}"""), // 别的回合不计
        )
        assertEquals(listOf("/ws/w.txt"), turnMutationPaths(items, 1))
        assertEquals(listOf("/ws/other.txt"), turnMutationPaths(items, 2))
    }

    @Test
    fun `折叠进回合组的工具行同样参与聚合`() {
        val group = ChatItem.ProcessGroup(
            key = "pg1", turn = 1, title = "t", durationMs = null,
            members = listOf(ChatItem.ProcessMember.Tool(tool("2", "write", 1, arguments = """{"file_path":"/ws/w.txt","content":"x"}"""))),
        )
        assertEquals(listOf("/ws/w.txt"), turnMutationPaths(listOf(group), 1))
    }

    // ---- DeliverablesFold：四行后折叠计数（方案口径）----

    @Test
    fun `四行内不折叠_超出折叠计数`() {
        assertEquals(listOf("a", "b", "c", "d") to 0, DeliverablesFold.fold(listOf("a", "b", "c", "d")))
        val (visible, hidden) = DeliverablesFold.fold(listOf("1", "2", "3", "4", "5", "6"))
        assertEquals(listOf("1", "2", "3", "4"), visible)
        assertEquals(2, hidden)
    }

    // ---- reducer 集成：turn/end 落卡 / 无变更不落卡 ----

    /** 喂一条合成事件帧（与 SessionReducerTest 同款信封）。 */
    private fun eventFrame(type: String, data: kotlinx.serialization.json.JsonElement) =
        buildJsonObject {
            put("type", "event")
            put("event", buildJsonObject {
                put("type", type)
                put("seq", seqCounter++)
                put("data", data)
            })
        }

    private var seqCounter = 1L

    @Test
    fun `turn_end 落本轮变更文件卡_无变更不落卡`() {
        val r = SessionReducer("s1")
        val turnData = buildJsonObject { put("turn", 1L) }
        r.applyFrame(eventFrame("turn/start", turnData))
        r.applyFrame(eventFrame("tool/call", buildJsonObject {
            put("callId", "c1"); put("name", "write"); put("turn", 1L)
            put("arguments", """{"file_path":"/ws/w.txt","content":"x"}""")
        }))
        r.applyFrame(eventFrame("tool/result", buildJsonObject {
            put("callId", "c1")
            put("message", buildJsonObject { put("toolCallId", "c1") })
        }))
        r.applyFrame(eventFrame("turn/end", turnData))
        val card = r.items().filterIsInstance<ChatItem.DeliverablesCard>().single()
        assertEquals("tt1", card.key)
        assertEquals(listOf("/ws/w.txt"), card.paths)
        assertTrue(r.nodes.value.any { it.key == "tt1" && it.kind == "turn-tail" })

        // 只有 bash 的回合：无变更路径 → 不落卡
        val r2 = SessionReducer("s2")
        r2.applyFrame(eventFrame("turn/start", turnData))
        r2.applyFrame(eventFrame("tool/call", buildJsonObject {
            put("callId", "c2"); put("name", "bash"); put("turn", 1L)
            put("arguments", """{"command":"ls"}""")
        }))
        r2.applyFrame(eventFrame("tool/result", buildJsonObject {
            put("callId", "c2")
            put("message", buildJsonObject { put("toolCallId", "c2") })
        }))
        r2.applyFrame(eventFrame("turn/end", turnData))
        assertTrue(r2.items().none { it is ChatItem.DeliverablesCard })
    }
}
