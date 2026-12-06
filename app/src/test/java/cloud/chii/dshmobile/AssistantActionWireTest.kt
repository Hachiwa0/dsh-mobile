package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.AssistantActionWire
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.model.ContentBlock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.8「消息动作栏」wire 单测：feedback（messageFeedback/list|put|delete）与
 * fork（session/fork）的请求信封/回值解析、助手消息 id 捕获、复制文本抽取。
 * 基准逐字对照原生 dsh-client-ui-message-feedback/src/client/controller.ts:190-229
 * 与 dsh-api-session-controller/src/types.ts:310-322。
 */
class AssistantActionWireTest {

    // ---- feedback 请求构造 ----

    @Test
    fun feedbackList_envelope() {
        assertEquals("""{"sessionId":"s1"}""", AssistantActionWire.feedbackList("s1").toString())
        // 信封由 spec 包 `request`（与原生 typert 单参 request 命名一致）
        assertEquals(
            """{"request":{"sessionId":"s1"}}""",
            RemoteSpec.MESSAGE_FEEDBACK_LIST.wrap(AssistantActionWire.feedbackList("s1")).toString(),
        )
    }

    @Test
    fun feedbackPut_wire_fields() {
        // 负向 + 理由：{sessionId, messageId, rating:"negative", note, ifVersion}
        val withNote = AssistantActionWire.feedbackPut("s1", "m1", positive = false, note = " 太长 ", ifVersion = "v-1")
        assertEquals("""{"sessionId":"s1","messageId":"m1","rating":"negative","note":"太长","ifVersion":"v-1"}""", withNote.toString())
        // 正向无理由：note 不携带（controller.ts:193-196 `entry.text === undefined ? {} : {note}`）
        val noNote = AssistantActionWire.feedbackPut("s1", "m1", positive = true, note = null, ifVersion = null)
        assertEquals(
            """{"sessionId":"s1","messageId":"m1","rating":"positive","ifVersion":null}""",
            noNote.toString(),
        )
        // 空白理由等价无理由（trim 后不携带）
        val blank = AssistantActionWire.feedbackPut("s1", "m1", positive = true, note = "   ", ifVersion = null)
        assertTrue(JsonNull == blank["ifVersion"])
        assertNull(blank.jsonObject["note"])
        // 信封
        assertEquals(
            """{"request":${noNote}}""",
            RemoteSpec.MESSAGE_FEEDBACK_PUT.wrap(noNote).toString(),
        )
    }

    @Test
    fun feedbackDelete_wire_fields() {
        val del = AssistantActionWire.feedbackDelete("s1", "m1", ifVersion = "v-9")
        assertEquals("""{"sessionId":"s1","messageId":"m1","ifVersion":"v-9"}""", del.toString())
        assertEquals(
            """{"request":$del}""",
            RemoteSpec.MESSAGE_FEEDBACK_DELETE.wrap(del).toString(),
        )
    }

    @Test
    fun parseFeedbackList_mapsByMessageId_andSkipsMalformed() {
        val value = buildJsonObject {
            put("items", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("messageId", "m1"); put("rating", "positive")
                    put("note", "不错"); put("version", "v-1"); put("createdAt", 1); put("updatedAt", 2)
                })
                add(buildJsonObject { put("messageId", "m2") }) // 缺 rating/version → 跳过
            })
        }
        val map = AssistantActionWire.parseFeedbackList(value)
        assertEquals(1, map.size)
        assertEquals("positive", map["m1"]?.rating)
        assertEquals("v-1", map["m1"]?.version)
        assertEquals("不错", map["m1"]?.note)
        assertEquals(emptyMap<String, AssistantActionWire.FeedbackEntry>(), AssistantActionWire.parseFeedbackList(null))
    }

    @Test
    fun parseFeedbackItem_readsCommittedItem() {
        val item = AssistantActionWire.parseFeedbackItem(
            buildJsonObject {
                put("messageId", "m3"); put("rating", "negative"); put("version", "v-2")
            },
        )
        assertEquals("negative", item?.rating)
        assertEquals("v-2", item?.version)
        assertNull(item?.note)
        assertNull(AssistantActionWire.parseFeedbackItem(null))
    }

    // ---- fork 请求构造与回值解析 ----

    @Test
    fun forkRequest_withAndWithoutAtSeq() {
        assertEquals("""{"sessionId":"s1","atSeq":42}""", AssistantActionWire.forkRequest("s1", 42L).toString())
        // 缺省 atSeq = 最近完成回合前缀（types.ts:313 注释口径）
        assertEquals("""{"sessionId":"s1"}""", AssistantActionWire.forkRequest("s1", null).toString())
        // 信封包 `request`（与既有 session/* 端点一致）
        assertEquals(
            """{"request":{"sessionId":"s1","atSeq":42}}""",
            RemoteSpec.SESSION_FORK.wrap(AssistantActionWire.forkRequest("s1", 42L)).toString(),
        )
    }

    @Test
    fun parseForkSessionId_readsNewSession() {
        assertEquals("s-new", AssistantActionWire.parseForkSessionId(buildJsonObject { put("sessionId", "s-new") }))
        assertNull(AssistantActionWire.parseForkSessionId(null))
        assertNull(AssistantActionWire.parseForkSessionId(buildJsonObject { }))
    }

    // ---- 助手消息 id 捕获（event / snapshot 帧）----

    @Test
    fun extractMessageIds_fromEventFrame() {
        val frame = buildJsonObject {
            put("type", "event")
            putJsonObject("event") {
                put("type", "assistant/message"); put("seq", 7)
                putJsonObject("data") { putJsonObject("message") { put("id", "msg-7") } }
            }
        }
        assertEquals(listOf(7L to "msg-7"), AssistantActionWire.extractAssistantMessageIds(frame))
    }

    @Test
    fun extractMessageIds_fromSnapshotRecords_andSkipsOthers() {
        val snapshot = buildJsonObject {
            put("type", "snapshot")
            put("records", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    putJsonObject("event") {
                        put("type", "assistant/message"); put("seq", 3)
                        putJsonObject("data") { putJsonObject("message") { put("id", "msg-3") } }
                    }
                })
                add(buildJsonObject { putJsonObject("event") { put("type", "user/message"); put("seq", 2) } })
            })
        }
        assertEquals(listOf(3L to "msg-3"), AssistantActionWire.extractAssistantMessageIds(snapshot))
        // delta 帧与其他事件不产出
        assertTrue(AssistantActionWire.extractAssistantMessageIds(buildJsonObject { put("type", "assistant-stream") }).isEmpty())
        assertTrue(AssistantActionWire.extractAssistantMessageIds(buildJsonObject {
            put("type", "event"); putJsonObject("event") { put("type", "turn/end"); put("seq", 4) }
        }).isEmpty())
    }

    // ---- 复制文本抽取 ----

    @Test
    fun finalTextOf_joinsTextBlocksAfterReasoning() {
        val text = AssistantActionWire.finalTextOf(
            listOf(
                ContentBlock.Reasoning("思考过程"),
                ContentBlock.Text("第一段"),
                ContentBlock.ToolCall("c1", "bash", "{}"),
                ContentBlock.Text("第二段"),
            ),
        )
        assertEquals("第一段\n\n第二段", text)
        assertEquals("", AssistantActionWire.finalTextOf(emptyList()))
    }
}
