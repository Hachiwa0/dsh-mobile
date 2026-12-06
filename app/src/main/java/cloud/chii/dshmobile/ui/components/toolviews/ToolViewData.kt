package cloud.chii.dshmobile.ui.components.toolviews

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * 阶段 2 工具视图的纯数据层（任务 2.2-2.4）：从 ChatItem.ToolResult 的
 * output / meta / arguments 原样字符串里防御式解析视图需要的少量结构。
 * 全部函数不许抛异常、不许依赖 Compose——UI 之外可被普通 JUnit 直接断言。
 *
 * meta 结构发现（核实来源，2026-12-06）：
 *  - bash（dsh-tool-bash / 原生 terminal-card-model.ts parseExitStatus）：
 *    golden `spike/golden/public-deflate-tool-follow.jsonl` 的 tool/result.meta 实样
 *    为 `{"cwd":".../spike-ws"}`；退出码不落 meta，而是渲染在 output 尾部的标记行
 *    `[exit code: N]` 或 `[killed by signal: X]`（原生据此切片）；标记缺失时原生按
 *    exit 0 处理。本文件对 meta 里可能存在的 exitCode/signal 字段也做兼容读取。
 *  - fs（write / edit / apply_patch，dsh-tool-fs/lib/index.js computeHunkDiffs）：
 *    meta 实样为 `{"diffs":[{"path":..,"oldText":string|null,"newText":string},..],
 *    "path"?:string,"stopped"?:true}`；oldText=null 表示纯新增（write / 新建）。
 *  - read（dsh-tool-fs，原生 read-card-model.ts readMeta）：meta 为
 *    `{path,offset,lines:[{number,text}...],totalLines,lang?}`；安卓端先只取
 *    path/offset/totalLines 做摘要，行内容走 output 正文。
 */

// 防御式解析共用的宽松 JSON 配置：容错未知键、宽松引号；失败返回 null，绝不抛。
private val lenientJson = Json { isLenient = true; ignoreUnknownKeys = true }

// 严格字符串读取：只接受 JSON string（对齐 dsh-tool-fs 的 typeof === 'string' 校验）。
// 注意 JsonNull 也是 JsonPrimitive（content == "null"），数字 123 的 content == "123"，
// 都必须在这里挡掉，否则 null/数字会被误当成文本参与统计。
internal fun JsonElement?.strictString(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

// 把 meta 原样字符串解析成 JsonObject；null/空串/畸形 JSON 一律 null（调用方自行降级）。
internal fun parseMetaObject(metaJson: String?): JsonObject? {
    if (metaJson.isNullOrBlank()) return null
    return runCatching { lenientJson.parseToJsonElement(metaJson) as? JsonObject }.getOrNull()
}

// 把 arguments 原样字符串解析成 JsonObject；同样防御式。
internal fun parseArgsObject(argumentsJson: String?): JsonObject? {
    return parseMetaObject(argumentsJson)
}

// ---- bash（任务 2.2）--------------------------------------------------------

/** 退出状态三态：普通退出码 / 信号终止 / 明确缺失（null 标记）。 */
sealed interface ToolExit {
    data class Code(val code: Int) : ToolExit
    data class Signal(val name: String) : ToolExit
    data object Missing : ToolExit
}

/** bash 视图模型：剥掉尾部状态标记后的净输出 + 解析出的退出状态（null = 无法判定）。 */
data class BashExitInfo(val output: String, val exit: ToolExit?)

/**
 * 提取 bash 退出状态（对齐原生 terminal-card-model.ts parseExitStatus）：
 * 1) output 尾部标记行 `\n[exit code: N]`（N 可为负数或字面 null）/ `\n[killed by signal: X]`；
 * 2) 标记缺失时退回 meta 里防御读取的 exitCode/signal 字段（多形态兼容，来源见文件头注释）；
 * 3) 两处都没有 → exit = null（无法判定，不出胶囊）。
 * 原生对"标记缺失"按 exit 0 处理（成功不显示胶囊），这里用 null 表达同一语义，
 * 由 UI 侧决定是否渲染胶囊（只有非零/信号/明确缺失才出）。
 */
fun parseBashExit(output: String?, metaJson: String?): BashExitInfo {
    val text = output ?: ""
    // 尾部标记（只看最后一个非空行，避免正文里误伤）：与原生同一对正则字面量。
    val last = text.lines().lastOrNull { it.isNotBlank() } ?: ""
    val marker = Regex("""^\[(exit code: (-?\d+|null)|killed by signal: (.+))]$""").find(last.trimEnd())
    if (marker != null) {
        // 剥掉标记行本身：定位最后一行在原文里的起点，截断到该行之前并去掉尾随换行。
        val lastStart = text.lastIndexOf(last)
        val stripped = if (lastStart >= 0) text.substring(0, lastStart).trimEnd('\n') else text
        val signalName = marker.groupValues[3]
        val exit = when {
            signalName.isNotBlank() -> ToolExit.Signal(signalName)
            marker.groupValues[2] == "null" -> ToolExit.Missing
            else -> ToolExit.Code(marker.groupValues[2].toInt())
        }
        return BashExitInfo(stripped, exit)
    }
    // 标记缺失：退回 meta 字段（防御式，多形态兼容）
    val meta = parseMetaObject(metaJson)
    meta?.get("signal")?.let { s ->
        val name = runCatching { s.jsonPrimitive.content }.getOrNull()
        if (!name.isNullOrBlank()) return BashExitInfo(text, ToolExit.Signal(name))
    }
    meta?.get("exitCode")?.let { e ->
        val code = runCatching { e.jsonPrimitive.content.toIntOrNull() }.getOrNull()
        if (code != null) return BashExitInfo(text, ToolExit.Code(code))
    }
    return BashExitInfo(text, null)
}

/** 该退出状态是否需要渲染退出码胶囊：非零 / 信号 / 明确缺失（原生 terminalExitLabel 同口径）。 */
fun ToolExit?.needsCapsule(): Boolean = when (this) {
    null -> false
    is ToolExit.Code -> code != 0
    is ToolExit.Signal -> true
    is ToolExit.Missing -> true
}

// ---- fs 变更（任务 2.4）：diff 增删行数统计 ----------------------------------

/** 统一 diff 统计口径：+ 行数（绿）与 − 行数（红），不含上下文行与文件头。 */
data class DiffStat(val added: Int, val removed: Int) {
    /** 空变更（纯 touch / 无变化）不渲染胶囊。 */
    val isEmpty: Boolean get() = added == 0 && removed == 0
}

/**
 * 单 hunk 统计（dsh-tool-fs computeHunkDiffs 的逆运算口径）：
 * added = newText 行数，removed = oldText 行数（oldText=null 即纯新增，removed=0）。
 * 这是全部统计的基准函数，纯文本入参，单测直接断言。
 */
fun countDiffLines(oldText: String?, newText: String): DiffStat {
    fun linesOf(s: String): Int = if (s.isEmpty()) 0 else s.split('\n').size
    return DiffStat(added = linesOf(newText), removed = oldText?.let { linesOf(it) } ?: 0)
}

/**
 * 从 fs 工具 meta 提取全部 hunks 的增删合计（任务 2.4 首选来源）。
 * meta 无 diffs / diffs 畸形 / 全空 → null（UI 降级为统一 diff 文本路径）。
 */
fun diffStatFromMeta(metaJson: String?): DiffStat? {
    val meta = parseMetaObject(metaJson) ?: return null
    val diffs = meta["diffs"] as? JsonArray ?: return null
    var added = 0
    var removed = 0
    var any = false
    for (d in diffs) {
        val obj = d as? JsonObject ?: return null
        val oldText = obj["oldText"].strictString()   // null 字面量 / 非字符串 → null（纯新增）
        val newText = obj["newText"].strictString() ?: return null
        val stat = countDiffLines(oldText, newText)
        added += stat.added
        removed += stat.removed
        any = true
    }
    return if (any) DiffStat(added, removed) else null
}

/**
 * 降级路径：output 本身就是统一 diff 文本时的统计口径——
 * 以 `+` / `-` 开头的行分别计数；跳过 `+++` / `---` 文件头与 `diff --git`、
 * `@@` hunk 头、`\ No newline` 标记。文本里一个增删行都没有 → null（不是 diff）。
 */
fun unifiedDiffStat(text: String?): DiffStat? {
    if (text.isNullOrBlank()) return null
    var added = 0
    var removed = 0
    for (raw in text.lines()) {
        when {
            raw.startsWith("+++") || raw.startsWith("---") -> {}
            raw.startsWith("diff --git") || raw.startsWith("index ") -> {}
            raw.startsWith("@@") || raw.startsWith("\\") -> {}
            raw.startsWith("+") -> added++
            raw.startsWith("-") -> removed++
        }
    }
    return if (added == 0 && removed == 0) null else DiffStat(added, removed)
}

/** output 是否长得像统一 diff（决定 FileMutationToolView 走不着色直显还是普通输出）。 */
fun looksLikeUnifiedDiff(text: String?): Boolean = unifiedDiffStat(text) != null

// ---- read（任务 2.3）--------------------------------------------------------

/** read 视图摘要：路径 + 行数信息（全部可缺，UI 按需展示）。 */
data class ReadSummary(
    val path: String?,
    val totalLines: Long?,
    val offset: Long?,
)

/**
 * 防御式拼 read 摘要：路径优先 arguments.file_path（模型入参），退回 meta.path
 * （dsh-tool-fs 表现层）；行数取 meta.totalLines / meta.offset（原生 readMeta 同名字段）。
 * meta 里 lines 数组逐行校验成本高、手机端不需要，这里有意不解析（来源见文件头注释）。
 */
fun readSummary(argumentsJson: String?, metaJson: String?): ReadSummary {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    fun strOf(o: JsonObject?, k: String): String? =
        o?.get(k)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotBlank() }
    fun longOf(o: JsonObject?, k: String): Long? =
        o?.get(k)?.let { runCatching { it.jsonPrimitive.content.toLongOrNull() }.getOrNull() }
    return ReadSummary(
        path = strOf(args, "file_path") ?: strOf(meta, "path"),
        totalLines = longOf(meta, "totalLines"),
        offset = longOf(meta, "offset"),
    )
}

// ---- bash / fs 共用小解析 ---------------------------------------------------

/** bash 命令行：arguments.command（原生 shellCall 同字段）；缺省 null。 */
fun bashCommand(argumentsJson: String?): String? =
    parseArgsObject(argumentsJson)?.get("command")
        ?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotBlank() }

/**
 * fs 变更路径：优先 arguments.file_path（write/edit）或 arguments 里的 path
 * （apply_patch 的多文件补丁无单一 file_path），退回 meta.path（dsh-tool-fs 记录）。
 */
fun mutationPath(argumentsJson: String?, metaJson: String?): String? {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    fun strOf(o: JsonObject?, k: String): String? =
        o?.get(k)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }?.takeIf { it.isNotBlank() }
    return strOf(args, "file_path") ?: strOf(args, "path") ?: strOf(meta, "path")
}

/** 变更字节数摘要：优先 arguments.content / new_string 的 UTF-8 字节长度（写入侧），
 *  退回 meta 首个 hunk 的 newText；都没有则 null。 */
fun mutationByteCount(argumentsJson: String?, metaJson: String?): Long? {
    val args = parseArgsObject(argumentsJson)
    for (k in listOf("content", "new_string")) {
        args?.get(k)?.let { p ->
            val s = runCatching { p.jsonPrimitive.content }.getOrNull()
            if (s != null) return s.toByteArray(Charsets.UTF_8).size.toLong()
        }
    }
    val meta = parseMetaObject(metaJson)
    val first = (meta?.get("diffs") as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
    return first["newText"]?.let { p ->
        runCatching { p.jsonPrimitive.content.toByteArray(Charsets.UTF_8).size.toLong() }.getOrNull()
    }
}
