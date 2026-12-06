package cloud.chii.dshmobile.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 任务 3.8「消息动作栏」wire 层（纯函数，无 Android 依赖，可离 JVM 单测）：
 *  - feedback（messageFeedback/list|put|delete，独立 typert rpc，非 $events 通道）——
 *    字段逐字对照原生 dsh-client-ui-message-feedback/src/client/controller.ts:190-216
 *    （putCommitted / deleteCommitted）与 dsh-message-feedback/src/index.ts 的
 *    MessageFeedbackService（put:206 / delete:263）；
 *  - fork（session/fork，dsh-api-session-controller/src/index.ts:448 + types.ts:310-322）；
 *  - 助手消息 id 捕获：assistant/message 事件的 data.message.id 按 seq 记录
 *    （reducer 的 Assistant 项 key = "a<seq>"，id 不落 domain/，由 store 层旁路收集）。
 */
object AssistantActionWire {

    /** 一条已记录的消息反馈（原生 MessageFeedbackItem 的手机端子集）。 */
    data class FeedbackEntry(val rating: String, val note: String?, val version: String)

    // ---- feedback 请求构造（信封由 RemoteSpec.wrap 再包 `request`）----

    /** list：{sessionId}（controller.ts:281 load → remote.list）。 */
    fun feedbackList(sessionId: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
    }

    /**
     * put：{sessionId, messageId, rating, note?, ifVersion}——
     * rating ∈ "positive"|"negative"；note 仅在非空白文本时携带（controller.ts:193-198
     * 的 `entry.text === undefined ? {} : {note}` 等价）；ifVersion 为观察版本，无则 null
     * （controller.ts:199 `observed?.version ?? null`）。
     */
    fun feedbackPut(sessionId: String, messageId: String, positive: Boolean, note: String?, ifVersion: String?): JsonObject {
        val trimmed = note?.trim().orEmpty()
        return buildJsonObject {
            put("sessionId", sessionId)
            put("messageId", messageId)
            put("rating", if (positive) "positive" else "negative")
            if (trimmed.isNotEmpty()) put("note", trimmed)
            if (ifVersion != null) put("ifVersion", ifVersion) else put("ifVersion", kotlinx.serialization.json.JsonNull)
        }
    }

    /** delete（撤回评级）：{sessionId, messageId, ifVersion=观察版本}（controller.ts:225-229）。 */
    fun feedbackDelete(sessionId: String, messageId: String, ifVersion: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        put("messageId", messageId)
        put("ifVersion", ifVersion)
    }

    /** list 回值解析：value.items → messageId → 条目（畸形条目跳过，不抛异常）。 */
    fun parseFeedbackList(value: JsonObject?): Map<String, FeedbackEntry> {
        val items = value?.get("items") as? kotlinx.serialization.json.JsonArray ?: return emptyMap()
        val out = mutableMapOf<String, FeedbackEntry>()
        for (raw in items) {
            val it = raw as? JsonObject ?: continue
            val id = it.str("messageId") ?: continue
            val rating = it.str("rating") ?: continue
            val version = it.str("version") ?: continue
            out[id] = FeedbackEntry(rating, it.str("note"), version)
        }
        return out
    }

    /** put 回值解析：成功分支 {ok:true,value:{item}} → 条目；业务失败返回 null。 */
    fun parseFeedbackItem(value: JsonObject?): FeedbackEntry? {
        val item = value.obj() ?: return null
        val id = item.str("messageId") ?: return null
        val rating = item.str("rating") ?: return null
        val version = item.str("version") ?: return null
        return FeedbackEntry(rating, item.str("note"), version)
    }

    // ---- fork ----

    /** fork 请求：{sessionId, atSeq?}（atSeq = 精确含端事件 seq，缺省 = 最近完成回合前缀）。 */
    fun forkRequest(sessionId: String, atSeq: Long?): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
        if (atSeq != null) put("atSeq", atSeq)
    }

    /** fork 回值解析：{sessionId} = 新会话 id（types.ts:319-322 SessionForkValue）。 */
    fun parseForkSessionId(value: JsonObject?): String? = value?.str("sessionId")

    // ---- 助手消息 id 捕获（帧旁路，不动 domain/ reducer）----

    /**
     * 从一帧 mux item 里抽取 assistant/message 事件的 (seq → message.id) 对：
     *  - event 帧：{type:"event", event:{type:"assistant/message", seq, data.message.id}}；
     *  - snapshot 帧：records[].event 同形。
     * 其余帧返回空列表。失败帧按缺失处理，绝不抛异常。
     */
    fun extractAssistantMessageIds(frame: JsonObject): List<Pair<Long, String>> {
        val events = when (frame.str("type")) {
            "event" -> listOf(frame["event"].obj())
            "snapshot" -> (frame["records"] as? kotlinx.serialization.json.JsonArray)
                .orEmpty().mapNotNull { (it as? JsonObject)?.get("event").obj() }
            else -> return emptyList()
        }
        val out = mutableListOf<Pair<Long, String>>()
        for (ev in events) {
            if (ev?.str("type") != "assistant/message") continue
            val seq = ev.long("seq") ?: continue
            val id = ev["data"].obj()?.get("message").obj()?.str("id") ?: continue
            out.add(seq to id)
        }
        return out
    }

    /** 复制全文：reasoning 之后的最终 text blocks 纯文本拼接（"\n\n" 分隔）。 */
    fun finalTextOf(blocks: List<cloud.chii.dshmobile.model.ContentBlock>): String =
        blocks.filterIsInstance<cloud.chii.dshmobile.model.ContentBlock.Text>()
            .joinToString("\n\n") { it.text }
}
