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

    /**
     * 反馈分类全集（A7，对照原生 dsh-command-feedback/src/index.ts:30 FEEDBACK_CATEGORIES
     * 的产品呈现顺序；中文标签对照 dsh-client-ui-message-feedback/src/client/locales.ts
     * 的 category.* zh 词典）。key 为 wire 值，label 为展示文案。
     */
    val FEEDBACK_CATEGORIES: List<Pair<String, String>> = listOf(
        "task-result" to "任务结果",
        "instruction-following" to "指令理解与遵循",
        "product-interaction" to "产品功能与交互",
        "service-stability" to "稳定性和速度",
        "resource-cost" to "资源使用与费用",
        "security-privacy-permission" to "安全隐私与权限",
        "other" to "其他",
    )

    /**
     * 单条反馈 note 的 UTF-8 字节上限（A7：宿主 dsh-web-app/cordis.patch.yml 配置
     * maxNoteBytes: 8192；超限原生回 note-too-large → locales error.noteTooLarge 文案）。
     */
    const val FEEDBACK_MAX_NOTE_BYTES = 8192

    /** noteTooLarge 判定（A7）：非空 note 的 UTF-8 字节数超上限 → 提交前拦截。 */
    fun noteTooLarge(note: String?): Boolean =
        !note.isNullOrBlank() && note.toByteArray(Charsets.UTF_8).size > FEEDBACK_MAX_NOTE_BYTES

    /** 冲突码判定（A7）：宿主 version-conflict → 原生 error.conflict 文案提示 + 刷新本地评级。 */
    fun isFeedbackConflict(code: String?): Boolean = code == "version-conflict"

    /** A7 冲突提示（原生 locales error.conflict 逐字）。 */
    const val FEEDBACK_CONFLICT_NOTICE = "这条反馈已在别处改动，已显示最新状态"

    /** A7 提交失败提示（原生 locales error.generic 同义文案；失败必须可见）。 */
    const val FEEDBACK_FAILURE_NOTICE = "反馈保存失败"

    /** 一条已记录的消息反馈（原生 MessageFeedbackItem 的手机端子集）。 */
    data class FeedbackEntry(val rating: String, val note: String?, val version: String, val category: String? = null)

    // ---- feedback 请求构造（信封由 RemoteSpec.wrap 再包 `request`）----

    /** list：{sessionId}（controller.ts:281 load → remote.list）。 */
    fun feedbackList(sessionId: String): JsonObject = buildJsonObject {
        put("sessionId", sessionId)
    }

    /**
     * put：{sessionId, messageId, rating, note?, category?, ifVersion?}——
     * rating ∈ "positive"|"negative"；note 仅在非空白文本时携带（controller.ts:193-198
     * 的 `entry.text === undefined ? {} : {note}` 等价）；category 仅在选中分类时携带
     * （A7，controller.ts:201 `entry.category === undefined ? {} : {category}` 同款）；
     * ifVersion 为观察版本，无则 null（controller.ts:199 `observed?.version ?? null`）。
     */
    fun feedbackPut(sessionId: String, messageId: String, positive: Boolean, note: String?, ifVersion: String?, category: String? = null): JsonObject {
        val trimmed = note?.trim().orEmpty()
        return buildJsonObject {
            put("sessionId", sessionId)
            put("messageId", messageId)
            put("rating", if (positive) "positive" else "negative")
            if (trimmed.isNotEmpty()) put("note", trimmed)
            if (category != null) put("category", category)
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
            out[id] = FeedbackEntry(rating, it.str("note"), version, it.str("category"))
        }
        return out
    }

    /** put 回值解析：成功分支 {ok:true,value:{item}} → 条目；业务失败返回 null。 */
    fun parseFeedbackItem(value: JsonObject?): FeedbackEntry? {
        val item = value.obj() ?: return null
        val id = item.str("messageId") ?: return null
        val rating = item.str("rating") ?: return null
        val version = item.str("version") ?: return null
        return FeedbackEntry(rating, item.str("note"), version, item.str("category"))
    }

    /**
     * 业务失败信封解析（A7）：rpc result 的 {ok:false,error:{code}} 形态 → error.code。
     * 冲突（version-conflict）由调用方判 [isFeedbackConflict] 后走「提示 + list 刷新」路径
     * （原生 controller.ts:210 用 error.current 原位对账；安卓 rpc 层把 error 抛成
     * GatewayException 不带 current，等价做法 = 重拉 list 刷新本地评级）。
     */
    fun parseFeedbackError(result: JsonObject?): String? =
        result?.get("error").obj()?.str("code")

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
