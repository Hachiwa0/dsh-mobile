package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.classifyServerPayload
import cloud.chii.dshmobile.domain.ErrKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 0.3「wire 契约层」单测：对每个 RemoteSpec 断言 wrap 后的信封形状
 * （键名/嵌套层级）与旧调用点的实际行为逐字一致（断言基准从旧调用点抄录）。
 */
class RemoteSpecTest {

    private fun wrap(spec: RemoteSpec, args: JsonObject): String = spec.wrap(args).toString()

    // ---- wrappedIn("request") 系：外层仅一个 request 键，内层键原样保留 ----

    @Test
    fun sessionList_wrapsIn_requestKey_underscore() {
        // 旧调用点：rpc("session/list", buildJsonObject { putJsonObject("_request") { } })
        assertEquals("""{"_request":{}}""", wrap(RemoteSpec.SESSION_LIST, buildJsonObject { }))
    }

    @Test
    fun sessionCancel_wrapsInRequest() {
        // 旧：putJsonObject("request") { put("sessionId", sid) }
        assertEquals("""{"request":{"sessionId":"s1"}}""", wrap(RemoteSpec.SESSION_CANCEL, buildJsonObject { put("sessionId", "s1") }))
    }

    @Test
    fun sessionRename_wrapsInRequest() {
        assertEquals("""{"request":{"sessionId":"s1","title":"新名"}}""", wrap(RemoteSpec.SESSION_RENAME, buildJsonObject { put("sessionId", "s1"); put("title", "新名") }))
    }

    @Test
    fun sessionSearch_wrapsInRequest() {
        assertEquals("""{"request":{"query":"abc"}}""", wrap(RemoteSpec.SESSION_SEARCH, buildJsonObject { put("query", "abc") }))
    }

    @Test
    fun sessionCreate_wrapsInRequest() {
        assertEquals("""{"request":{"sessionId":"s1"}}""", wrap(RemoteSpec.SESSION_CREATE, buildJsonObject { put("sessionId", "s1") }))
        assertEquals("""{"request":{}}""", wrap(RemoteSpec.SESSION_CREATE, buildJsonObject { }))
    }

    @Test
    fun sessionStateAndProjections_wrapInRequest() {
        assertEquals("""{"request":{"sessionId":"s1"}}""", wrap(RemoteSpec.SESSION_STATE, buildJsonObject { put("sessionId", "s1") }))
        assertEquals("""{"request":{"sessionId":"s1"}}""", wrap(RemoteSpec.SESSION_PROJECTIONS, buildJsonObject { put("sessionId", "s1") }))
    }

    @Test
    fun sessionPage_wrapsInRequest_withNestedAddress() {
        // 旧调用点（ChatStore.loadOlder）：request 内嵌 address/turnWindow
        val args = buildJsonObject {
            putJsonObject("address") { put("kind", "session"); put("sessionId", "s1") }
            put("maxMessages", 100)
            putJsonObject("turnWindow") { put("minMessages", 1); put("minTurns", 1) }
            put("beforeSeq", 7)
        }
        val wrapped = Json.parseToJsonElement(wrap(RemoteSpec.SESSION_PAGE, args)).jsonObject
        assertTrue(wrapped.containsKey("request"))
        val req = wrapped["request"]!!.jsonObject
        assertEquals("""{"kind":"session","sessionId":"s1"}""", req["address"].toString())
        assertEquals(100, req["maxMessages"].toString().toInt())
        assertEquals("""{"minMessages":1,"minTurns":1}""", req["turnWindow"].toString())
        assertEquals(7, req["beforeSeq"].toString().toInt())
        // SubagentPanel 版（maxMessages=200，无 turnWindow/beforeSeq）同样只包一层 request
        val sub = wrap(RemoteSpec.SESSION_PAGE, buildJsonObject {
            putJsonObject("address") { put("kind", "session"); put("sessionId", "c1") }
            put("maxMessages", 200)
        })
        assertEquals("""{"request":{"address":{"kind":"session","sessionId":"c1"},"maxMessages":200}}""", sub)
    }

    @Test
    fun sessionAttachment_wrapsInRequest() {
        val sub = wrap(RemoteSpec.SESSION_ATTACHMENT, buildJsonObject {
            put("sessionId", "s1")
            putJsonObject("attachment") { put("attachmentId", "a1"); put("mediaType", "image/png"); put("bytes", 3); put("width", 4); put("height", 5) }
        })
        assertEquals("""{"request":{"sessionId":"s1","attachment":{"attachmentId":"a1","mediaType":"image/png","bytes":3,"width":4,"height":5}}}""", sub)
    }

    @Test
    fun sessionPrompt_wrapsInRequest() {
        val sub = wrap(RemoteSpec.SESSION_PROMPT, buildJsonObject {
            put("requestId", "r1"); put("sessionId", "s1"); put("mode", "queue"); put("clientTimeZone", "Asia/Shanghai")
            put("content", kotlinx.serialization.json.buildJsonArray { })
        })
        assertEquals("""{"request":{"requestId":"r1","sessionId":"s1","mode":"queue","clientTimeZone":"Asia/Shanghai","content":[]}}""", sub)
    }

    @Test
    fun sessionSelectModel_wrapsInRequest() {
        val withEffort = wrap(RemoteSpec.SESSION_SELECT_MODEL, buildJsonObject {
            put("sessionId", "s1"); put("provider", "p"); put("model", "m"); put("reasoningEffort", "high")
        })
        assertEquals("""{"request":{"sessionId":"s1","provider":"p","model":"m","reasoningEffort":"high"}}""", withEffort)
        val noEffort = wrap(RemoteSpec.SESSION_SELECT_MODEL, buildJsonObject {
            put("sessionId", "s1"); put("provider", "p"); put("model", "m")
        })
        assertEquals("""{"request":{"sessionId":"s1","provider":"p","model":"m"}}""", noEffort)
    }

    @Test
    fun workspacePinArchive_wrapInRequest() {
        for (spec in listOf(RemoteSpec.WORKSPACE_PIN_SESSION, RemoteSpec.WORKSPACE_UNPIN_SESSION,
                RemoteSpec.WORKSPACE_ARCHIVE_SESSION, RemoteSpec.WORKSPACE_UNARCHIVE_SESSION)) {
            assertEquals("""{"request":{"sessionId":"s1"}}""", wrap(spec, buildJsonObject { put("sessionId", "s1") }))
        }
    }

    // ---- 顶层直传（无包装）系 ----

    @Test
    fun commandsExecute_noWrap() {
        // 旧调用点：参数顶层直传
        assertEquals("""{"agentId":"s1","line":"hi","submittedAttachments":[]}""", wrap(RemoteSpec.COMMANDS_EXECUTE, buildJsonObject {
            put("agentId", "s1"); put("line", "hi")
            put("submittedAttachments", kotlinx.serialization.json.buildJsonArray { })
        }))
    }

    @Test
    fun eventsResult_noWrap() {
        assertEquals("""{"clientId":"c1","eventId":"e1","outcome":{"kind":"result","value":1}}""", wrap(RemoteSpec.EVENTS_RESULT, buildJsonObject {
            put("clientId", "c1"); put("eventId", "e1")
            putJsonObject("outcome") { put("kind", "result"); put("value", 1) }
        }))
    }

    @Test
    fun noArgEndpoints_noWrap() {
        // 旧调用点传空对象且不包装
        assertEquals("""{}""", wrap(RemoteSpec.SESSION_MODEL_CATALOG, buildJsonObject { }))
        assertEquals("""{}""", wrap(RemoteSpec.PERMISSION_PRESETS_CATALOG, buildJsonObject { }))
    }

    // ---- mux 流端点 ----

    @Test
    fun streamEndpoints_matchLegacyEnvelopes() {
        assertEquals("""{"request":{"address":{"kind":"session","sessionId":"s1"},"assistantStream":true,"maxMessages":100}}""",
            wrap(RemoteSpec.SESSION_FOLLOW, buildJsonObject {
                putJsonObject("address") { put("kind", "session"); put("sessionId", "s1") }
                put("assistantStream", true)
                put("maxMessages", 100)
            }))
        assertEquals("""{}""", wrap(RemoteSpec.WORKSPACE_FOLLOW, buildJsonObject { })) // follow 无参数
        assertEquals("""{}""", wrap(RemoteSpec.EVENTS_STREAM, buildJsonObject { })) // $events args:{}
    }

    // ---- error payload 结构化分型（先 JSON 后正则回退）----

    @Test
    fun classifyServerPayload_parsesErrorCodeField() {
        assertEquals(ErrKind.Unauthorized, classifyServerPayload("""{"error":{"code":"gateway/unauthorized","message":"登录失效"}}""")?.kind)
        assertEquals(ErrKind.Protocol, classifyServerPayload("""{"error":{"code":"gateway/input-malformed","message":"bad"}}""")?.kind)
        assertEquals(ErrKind.RateLimited, classifyServerPayload("""{"error":{"code":"session/rate-limited","message":"busy"}}""")?.kind)
        assertEquals(ErrKind.Server, classifyServerPayload("""{"error":{"code":"session/x","message":"oops"}}""")?.kind)
        assertEquals("登录失效", classifyServerPayload("""{"error":{"code":"gateway/unauthorized","message":"登录失效"}}""")?.message)
    }

    @Test
    fun classifyServerPayload_returnsNullOnNonJsonOrMissingFields() {
        // 非结构化 → null（调用方回退到正则 classify）
        assertNull(classifyServerPayload("gateway/unauthorized: 登录失效")) // 纯文本
        assertNull(classifyServerPayload("""{"message":"无 error 字段"}"""))
        assertNull(classifyServerPayload("""{"error":{"message":"缺 code"}}"""))
        assertNull(classifyServerPayload("not json {{{"))
    }
}
