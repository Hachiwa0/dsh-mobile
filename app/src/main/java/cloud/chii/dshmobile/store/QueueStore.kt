package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import java.time.ZoneId
import java.util.UUID

/**
 * 排队项（原生 SessionQueuedItem 的文本面，types.ts:600-604）：placement 三态 + 提取后的纯文本。
 * 顶层 public：AppViewModel/QueueDock composable 的公开签名直接引用。
 */
data class QueuedItem(
    val id: String,
    val placement: String, // "queued" | "steering" | "context"
    val content: String, // 纯文本拼接；含非文本块时为空串（编辑不可用）
) {
    val isSteering: Boolean get() = placement == "steering"
}

/**
 * 任务 3.1「QueueDock 真队列」：排队项镜像 + session/updateQueue 队列操作。
 *
 * 数据源（原生对齐 dsh-api-session-controller/src/types.ts:595-604）：
 *  - session/control 控制流：baseline 帧 value.projections[<sid>].values.inbox 全量、
 *    projection 帧 changes[{key:"inbox",val}] 增量；镜像以此为准（宿主权威），本类只做解析与乐观回滚。
 *  - inbox 投影值 wire 形态 {'next-turn':[{id,placement,content[]}]}（InboxWireState）。
 *
 * 与 ChatStore 的分工：入队（Queue 语义发送）也走本类（session/prompt mode="queue"，
 * 原生 commands.ts:377 followup 语义，运行中即入 inbox next-turn）；ChatStore 不再本地排空——
 * 队列由宿主在回合边界自行消费。
 *
 * 可测性：rpc 以 `suspend (RemoteSpec, JsonObject) -> JsonObject` 注入，不依赖 Android 类。
 */
internal class QueueStore(
    private val scope: CoroutineScope,
    private val sessionId: () -> String?,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
    // IO 调度器可注入：单测传 Unconfined（TestCoroutine 下 rpc 同步完成，advanceUntilIdle 不空转）
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** 排队镜像（宿主权威；乐观更新仅在 rpc 成功后保留，失败回滚）。 */
    val items = kotlinx.coroutines.flow.MutableStateFlow<List<QueuedItem>>(emptyList())

    /** 操作失败提示（queue.editFailed 语义文案，UI 直显；消费后置 null）。 */
    val opError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** 编辑框回填用：最近一次编辑前文本（UI 层自行管理草稿，此处不持有）。 */

    // ---- 镜像同步（session/control 帧解析）----

    /**
     * 应用一条 session/control 帧。宿主级流按 sessionId 过滤；queue 不进 transcript/reducer，
     * 只更新镜像 StateFlow（线程安全，可在 ws 线程直接调用）。
     */
    fun applyControlFrame(frame: JsonObject, sessionId: String) {
        when (frame.str("type")) {
            "baseline" -> {
                val proj = frame["value"].obj()?.get("projections").obj()?.get(sessionId).obj() ?: return
                applyInboxValue(proj["values"].obj()?.get("inbox").obj())
            }
            "projection" -> {
                if (frame.str("sessionId") != sessionId) return
                val changes = frame["changes"] as? JsonArray ?: return
                for (c in changes) {
                    val o = c as? JsonObject ?: continue
                    if (o.str("key") == "inbox") applyInboxValue(o["val"].obj())
                }
            }
        }
    }

    /** inbox 投影值 → 镜像（'next-turn' 列表整体替换，seq 竞态由宿主流自身保序兜底）。 */
    private fun applyInboxValue(inbox: JsonObject?) {
        if (inbox == null) return
        val arr = inbox["next-turn"] as? JsonArray ?: return
        items.value = arr.mapNotNull { e -> parseItem(e as? JsonObject ?: return@mapNotNull null) }
    }

    /** 单条 wire 项 → QueuedItem：拼纯文本；含非文本块时 content 置空（编辑/插话仍可操作删除）。 */
    private fun parseItem(o: JsonObject): QueuedItem? {
        val id = o.str("id") ?: return null
        val placement = o.str("placement") ?: "queued"
        val blocks = o["content"] as? JsonArray
        var textOnly = true
        val sb = StringBuilder()
        for (b in blocks.orEmpty()) {
            val bo = b as? JsonObject ?: continue
            if (bo.str("type") != "text") { textOnly = false; continue }
            sb.append(bo.str("text") ?: "")
        }
        return QueuedItem(id, placement, if (textOnly) sb.toString() else "")
    }

    // ---- 入队（busy-send Queue 语义）----

    /**
     * 入队一条文本（session/prompt mode="queue"，原生 followup 语义）：运行中由宿主放进
     * inbox next-turn；不建乐观 transcript 项——排队项经 control 流镜像呈现在 QueueDock。
     */
    fun enqueue(text: String) {
        val sid = sessionId() ?: return
        scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    rpc(
                        RemoteSpec.SESSION_PROMPT,
                        buildJsonObject {
                            put("requestId", UUID.randomUUID().toString())
                            put("sessionId", sid)
                            put("mode", "queue")
                            put("clientTimeZone", ZoneId.systemDefault().id)
                            putJsonArray("content") {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", text)
                                })
                            }
                        },
                    )
                }
            }.onFailure {
                opError.value = "入队失败，请重试。"
            }
        }
    }

    // ---- 逐条操作（session/updateQueue）----

    /** 插话发送：placement 改 steering（原生 steer action，仅运行中可用）。 */
    fun steer(itemId: String) {
        updateQueue(
            itemId, "插话发送失败，请重试。",
            args = { sid ->
                buildJsonObject {
                    put("sessionId", sid)
                    put("itemId", itemId)
                    putJsonObject("action") { put("kind", "steer") }
                }
            },
            optimistic = { list -> list.map { if (it.id == itemId) it.copy(placement = "steering") else it } },
        )
    }

    /** 删除排队消息。 */
    fun remove(itemId: String) {
        updateQueue(
            itemId, "删除失败：这条消息可能已经开始发送。",
            args = { sid ->
                buildJsonObject {
                    put("sessionId", sid)
                    put("itemId", itemId)
                    putJsonObject("action") { put("kind", "remove") }
                }
            },
            optimistic = { list -> list.filterNot { it.id == itemId } },
        )
    }

    /** 编辑排队消息（文本替换重提交，原生 edit action 只收 text content）。 */
    fun edit(itemId: String, newText: String) {
        updateQueue(
            itemId, "编辑失败：这条消息可能已经开始发送。",
            args = { sid ->
                buildJsonObject {
                    put("sessionId", sid)
                    put("itemId", itemId)
                    putJsonObject("action") {
                        put("kind", "edit")
                        putJsonArray("content") {
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", newText)
                            })
                        }
                    }
                }
            },
            optimistic = { list -> list.map { if (it.id == itemId) it.copy(content = newText) else it } },
        )
    }

    /**
     * updateQueue 通用通道：按 action 语义乐观改镜像 → rpc；成功保留乐观态（control 流
     * 投影帧随后权威覆盖），失败回滚镜像 + 写失败文案。
     */
    private fun updateQueue(
        itemId: String,
        failText: String,
        args: (String) -> JsonObject,
        optimistic: (List<QueuedItem>) -> List<QueuedItem>,
    ) {
        val sid = sessionId() ?: return
        val before = items.value
        if (before.none { it.id == itemId }) return // 目标已不在镜像（可能已开始发送）→ 不发 rpc，UI 走失败文案
        items.value = optimistic(before)
        scope.launch {
            runCatching {
                withContext(ioDispatcher) { rpc(RemoteSpec.SESSION_UPDATE_QUEUE, args(sid)) }
            }.onFailure {
                // 失败回滚：整表恢复乐观前快照（control 帧迟到覆盖也无害——宿主值权威）
                items.value = before
                opError.value = failText
            }
        }
    }

    /** UI 消费失败提示后清除。 */
    fun clearError() { opError.value = null }
}
