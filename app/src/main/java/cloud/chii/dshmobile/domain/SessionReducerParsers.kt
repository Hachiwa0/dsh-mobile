package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.mutate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

// 任务 1.5（审计方案 §5 阶段 1.5）：SessionReducer 的纯解析/纯函数外迁 —— 以同包
// top-level 函数实现（不依赖 reducer 状态字段，参数进出，行为与搬移前逐字一致）。
// 覆盖：tool/result 解析、content blocks 解析、图片附件解析、事件时间戳解析、
// compaction 待配对三元组。调用点在 SessionReducer.kt / SessionReducerTurn.kt /
// SessionReducerHistory.kt（同包，internal 可见）。

// ---- B4 compaction/summary 待配对表元素（log-only 事件不落项，compact-checkpoint 到达时按 compactionId 配对）----
internal class PendingCompaction(
    val itemCount: Int?,
    val tokenCount: Long?,
    val summaryText: String?,
)

// compaction/summary data → 待配对三元组（shadowedSeqs 条数/token 数/文本摘要）。
internal fun parsePendingCompaction(d: JsonObject): PendingCompaction {
    val summaryText = (d["summary"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .filter { it.str("type") == "text" }
        .map { it.str("text").orEmpty() }
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
    return PendingCompaction(
        itemCount = (d["shadowedSeqs"] as? kotlinx.serialization.json.JsonArray)?.size,
        tokenCount = d.long("shadowedTokenCount"),
        summaryText = summaryText.ifBlank { null },
    )
}

// 事件自带时间（turn/start|end 的 data 时间字段形态不一，多键兜底，缺省 null → 调用方用壁钟）。
internal fun eventTime(d: JsonObject?): Long? =
    d?.long("time") ?: d?.long("at") ?: d?.long("timestamp") ?: d?.long("endedAt") ?: d?.long("startedAt")

// 统计专用纯事件时间（StatsPills 节点 timing 的事件流等价物）：data.time/at/timestamp 优先，
// 事件级 time/at 兜底；拿不到返回 null → 调用方跳过该项统计。与 [eventTime] 分开的理由：
// 绝不引入壁钟兜底，快照重放与延迟折叠的统计值保持稳定。
internal fun statTime(ev: JsonObject, d: JsonObject?): Long? =
    d?.long("time") ?: d?.long("at") ?: d?.long("timestamp") ?: ev.long("time") ?: ev.long("at")

/**
 * A6 计划正文解析（对标原生 PKGS/dsh-client-ui-plan/src/client/plan.ts 的 submittedPlan）：
 * exit_plan_mode 工具调用的入参 JSON（wire 里是 JSON 字符串）携带计划全文 `plan` 字段，
 * 卡题取正文首个 `#` 标题（原生同款 `^#\s+` 首行匹配；无标题 → null，UI 回退默认题）。
 * 纯函数：入参缺失/非 JSON/缺 plan 字段/空正文一律 null（不落卡，不抛异常）。
 */
internal fun parseSubmittedPlan(callId: String, turn: Long?, arguments: String?): ChatItem.PlanCard? {
    if (arguments.isNullOrBlank()) return null
    // arguments 为 JSON 字符串（原生 tool/call 形态）；解析失败按无正文处理
    val args = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(arguments) as? JsonObject
    }.getOrNull() ?: return null
    val markdown = args.str("plan")?.takeIf { it.isNotBlank() } ?: return null
    // MULTILINE：`^` 锚到每行行首（标题可在正文任意位置；与 store 层 planTitleOf 同口径，
    // 原生 firstHeading 逐行扫描同语义）
    val title = Regex("^#\\s+(\\S[^\r\n]*)", setOf(RegexOption.MULTILINE)).find(markdown.trim())?.groupValues?.get(1)?.trim()
    return ChatItem.PlanCard(
        key = "plan$callId",
        turn = turn,
        callId = callId,
        title = title,
        markdown = markdown,
    )
}

// tool 失败判定（fix）：message.isError==true 优先（覆盖布尔与字符串两种形态），
// 兼容旧协议顶层 error 字段存在且非 JsonNull。
internal fun toolFailed(d: JsonObject): Boolean =
    d["message"].obj()?.get("isError")?.jsonPrimitive?.booleanOrNull == true ||
        (d["error"] != null && d["error"] !is JsonNull)

// 0.1 修工具结果丢失：tool/result payload → 真输出文本。
// wire 结构（dsh-session/types.ts:383-393 + spike/golden 目录 jsonl 实抓）：
// data.message.content 为内容块数组，取其中 type=text 块的 text 用换行拼接；
// 无 message/无 content/无 text 块 → null（UI 显示「（无文本输出）」）。
internal fun resultOutput(msg: JsonObject?): String? {
    val blocks = (msg?.get("content") as? kotlinx.serialization.json.JsonArray).orEmpty()
    val text = blocks.mapNotNull { b ->
        (b as? JsonObject)?.takeIf { it.str("type") == "text" }?.str("text")
    }.joinToString("\n")
    return text.ifBlank { null }
}

// tool/result 顶层 error（name/code/reason，dsh-session/types.ts:390-392）拼成一句话；无则 null。
internal fun resultError(d: JsonObject): String? {
    val e = d["error"].obj() ?: return null
    val parts = listOfNotNull(
        e.str("name"),
        e.str("code")?.let { "[$it]" },
        e.str("reason"),
    )
    return parts.joinToString(" ").ifBlank { null }
}

// tool/result 顶层 meta（工具私有表现层 payload）原样存 JSON 字符串；无则 null。
internal fun resultMeta(d: JsonObject): String? =
    (d["meta"] as? JsonObject)?.toString()
        ?: (d["meta"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.toString()
        ?: (d["meta"] as? kotlinx.serialization.json.JsonArray)?.toString()

internal fun parseContentBlocks(msg: JsonObject): List<ContentBlock> {
    val out = mutableListOf<ContentBlock>()
    for (e in (msg["content"] as? kotlinx.serialization.json.JsonArray).orEmpty()) {
        val o = e as? JsonObject ?: continue
        when {
            o.str("type") == "text" -> out += ContentBlock.Text(o.str("text").orEmpty())
            o.str("type")?.contains("reason", ignoreCase = true) == true || o.containsKey("reasoning") ->
                out += ContentBlock.Reasoning(o.str("reasoning") ?: o.str("text").orEmpty())
            o.str("type") == "tool-call" || o.containsKey("function") -> {
                val f = o["function"].obj() ?: o
                out += ContentBlock.ToolCall(
                    callId = o.str("id") ?: o.str("callId").orEmpty(),
                    name = f.str("name") ?: "tool",
                    arguments = f.str("arguments").orEmpty(),
                )
            }
        }
    }
    return out
}

// S3.6 图片附件（修改计划-v2 §14.4 接收端）：assistant/message content 里出现
// {type:"image", attachment:{attachmentId,mediaType,bytes,width,height,…}}（已提交消息的
// 引用结构）或任意含 attachmentId 的对象时，生成 ContentBlock 之外的独立
// ChatItem.AttachmentImage（key = img<seq>-<i>，i = content 数组下标）。
// base64 本体不进 reducer，由 UI 层经 session/attachment 读回（PLAN-05）。
internal fun parseImageAttachments(msg: JsonObject, seq: Long): List<ChatItem.AttachmentImage> {
    val out = mutableListOf<ChatItem.AttachmentImage>()
    (msg["content"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEachIndexed { i, e ->
        val o = e as? JsonObject ?: return@forEachIndexed
        if (o.str("type") != "image" && !o.containsKey("attachmentId")) return@forEachIndexed
        val ref = o["attachment"].obj() ?: o // 兼容内嵌 attachment 与扁平引用两种形态
        val id = ref.str("attachmentId") ?: return@forEachIndexed
        out += ChatItem.AttachmentImage(
            key = "img$seq-$i",
            attachmentId = id,
            mediaType = ref.str("mediaType") ?: "image/png",
            width = (ref.long("width") ?: 1L).toInt().coerceAtLeast(1),
            height = (ref.long("height") ?: 1L).toInt().coerceAtLeast(1),
            bytes = ref.long("bytes") ?: 0L,
        )
    }
    return out
}

// PersistentList 尾部追加糖（原 SessionReducer.kt 文件尾私有扩展，随拆分外迁共享）。
internal fun <E> PersistentList<E>.add(e: E): PersistentList<E> = mutate { it.add(e) }
