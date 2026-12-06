package cloud.chii.dshmobile.ui.components.toolviews

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * 阶段 2 后半（任务 2.5-2.9）工具视图的纯数据层续篇：search / web / todo /
 * question / details 五类视图的防御式解析。与 ToolViewData.kt 同一口径——
 * 不抛异常、不依赖 Compose，UI 之外可被普通 JUnit 直接断言。
 *
 * 字段发现（核实来源，2026-12-06；golden 只实抓到 bash 一例，以下按原生 model
 * 文件 + docs/PROTOCOL.md 核实结构，全部防御式读取）：
 *  - search（原生 search-card-model.ts）：meta 为
 *    `{truncated:boolean, total:int>=0, shape:"matches"|"paths",
 *      files:[{path:string, matches:[{lineNumber:int>=1, line:string}]}],
 *      paths:[string]}`；grep 用 shape=matches + files，glob 用 shape=paths + paths。
 *    入参 arguments：`{pattern:string, path?:string, include?:string}`。
 *  - web（原生 web-card-model.ts）：web_search 的 meta 为
 *    `{truncated:boolean, sources:[{url,title?,snippet?,publishedAt?}], answer?:string}`，
 *    入参 `{queries:[string]}`；web_fetch 的 meta 为
 *    `{url:string, statusCode:int, truncated:boolean}`，入参 `{url:string}`。
 *  - todo（原生 details-card-model.ts todosDetail）：入参 arguments 为
 *    `{todos:[{content:string, status:"completed"|"in_progress"|"pending"}]}`。
 *  - question（原生 ask-question-row.tsx + PROTOCOL.md §14.2）：入参
 *    `{questions:[{id,question,header?,detail?,options?:[{label,description?}],multi_select?}]}`；
 *    答案在 output 结果 JSON：`{answers:[{id,selected:[string],custom?}]}`，
 *    跳过 = selected 空且无 custom；单选自定义文本 = selected 空、仅 custom。
 *  - details（原生 details-row.tsx / control-details-model.ts 的通用形态）：
 *    从 arguments + meta 提取标量键值对（跳过嵌套对象 / 数组 / 超长值），
 *    output 只在无标量字段时作正文兜底。
 */

// 展开区命中行展示上限（对齐原生 CHAT_SEARCH_MAX_LINES = 8）：超出截断，计数胶囊兜总数。
internal const val SEARCH_MAX_LINES = 8

// details 键值表单字段值的长度上限：超过视为长文本（prompt / content 类），跳过不进表。
internal const val DETAILS_MAX_FIELD = 200

// ---- search（任务 2.5）：grep / glob / ls 类检索 -----------------------------

/** 单条命中：行号可缺（ls / glob 的 path 行没有行号）。 */
data class SearchMatch(val lineNumber: Long?, val line: String)

/** 按文件分组的命中：路径 + 该文件内的命中行列表。 */
data class SearchFileGroup(val path: String, val matches: List<SearchMatch>)

/** search 视图模型：检索词信息 + 分组命中 + 总计数（null = 元数据缺失，不出胶囊）。 */
data class SearchSummary(
    val pattern: String?,
    val path: String?,
    val include: String?,
    /** 展示用分组（已按 SEARCH_MAX_LINES 截断到行粒度）。 */
    val groups: List<SearchFileGroup>,
    /** 展示行总数（截断后）。 */
    val shownLines: Int,
    /** 真实总命中数（meta.total，或兜底解析的全量行数）。 */
    val total: Long?,
    /** meta.truncated（超长截断标记）。 */
    val truncated: Boolean?,
) {
    /** 是否需要「共 N 处命中」胶囊：总数已知且超出展示行数，或明确 truncated。 */
    val needsCountPill: Boolean
        get() = truncated == true || (total != null && total > shownLines)
}

/**
 * 防御式拼 search 视图：首选 meta 结构（原生 search-card-model 同字段）；
 * meta 缺失 / 畸形时从 output 正文兜底——grep 的 `path:lineNo:text` 行按文件分组，
 * 其余（glob / ls）每行当一个路径条目。两处都没有 → 空分组（UI 显示无命中）。
 */
fun searchSummary(argumentsJson: String?, metaJson: String?, output: String?): SearchSummary {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    fun strOf(o: JsonObject?, k: String): String? = o?.get(k).strictString()?.takeIf { it.isNotBlank() }
    // 1) meta 结构化路径：shape=matches 走 files 分组，shape=paths 走路径列表。
    val groups = mutableListOf<SearchFileGroup>()
    var shown = 0
    var total: Long? = meta?.get("total")?.let { p ->
        runCatching { p.jsonPrimitive.content.toLongOrNull() }.getOrNull()
    }
    val truncated = meta?.get("truncated")?.let { p ->
        (p as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toBooleanStrictOrNull()
    }
    val metaFiles = meta?.get("files") as? JsonArray
    val metaPaths = meta?.get("paths") as? JsonArray
    if (metaFiles != null) {
        for (f in metaFiles) {
            val obj = f as? JsonObject ?: continue
            val path = obj["path"].strictString() ?: continue
            val ms = mutableListOf<SearchMatch>()
            val matches = obj["matches"] as? JsonArray ?: continue
            for (m in matches) {
                val mo = m as? JsonObject ?: continue
                val line = mo["line"].strictString() ?: continue
                val no = mo["lineNumber"]?.let { p ->
                    runCatching { p.jsonPrimitive.content.toLongOrNull() }.getOrNull()
                }
                if (shown < SEARCH_MAX_LINES) {
                    ms.add(SearchMatch(no, line))
                    shown++
                }
            }
            if (ms.isNotEmpty()) groups.add(SearchFileGroup(path, ms))
        }
    } else if (metaPaths != null) {
        for (p in metaPaths) {
            val path = p.strictString() ?: continue
            if (shown < SEARCH_MAX_LINES) {
                groups.add(SearchFileGroup(path, listOf(SearchMatch(null, path))))
                shown++
            }
        }
    } else {
        // 2) output 兜底：逐行尝试 path:lineNo:text（grep），失败则整行作为条目（glob/ls）。
        var fallbackTotal = 0
        val byPath = LinkedHashMap<String, MutableList<SearchMatch>>()
        val plain = mutableListOf<SearchMatch>()
        val text = output ?: ""
        for (raw in text.lines()) {
            if (raw.isBlank()) continue
            fallbackTotal++
            val m = Regex("""^(.+?):(\d+):(.*)$""").find(raw)
            if (m != null) {
                byPath.getOrPut(m.groupValues[1]) { mutableListOf() }
                    .add(SearchMatch(m.groupValues[2].toLongOrNull(), m.groupValues[3]))
            } else {
                plain.add(SearchMatch(null, raw))
            }
        }
        // 两种形态混不出（grep 输出不会整行成路径）：按命中的形态收组。
        for ((path, ms) in byPath) {
            if (shown >= SEARCH_MAX_LINES) break
            val take = ms.take(SEARCH_MAX_LINES - shown)
            groups.add(SearchFileGroup(path, take))
            shown += take.size
        }
        if (groups.isEmpty()) {
            for (p in plain) {
                if (shown >= SEARCH_MAX_LINES) break
                groups.add(SearchFileGroup(p.line, listOf(p)))
                shown++
            }
        }
        if (total == null) total = fallbackTotal.toLong()
    }
    return SearchSummary(
        pattern = strOf(args, "pattern"),
        path = strOf(args, "path"),
        include = strOf(args, "include"),
        groups = groups,
        shownLines = shown,
        total = total,
        truncated = truncated,
    )
}

// ---- web（任务 2.6）：web_search / web_fetch --------------------------------

/** 一条搜索来源：url 必有，其余可缺（原生 WebSource 同字段）。 */
data class WebSource(
    val url: String,
    val title: String?,
    val snippet: String?,
    val publishedAt: String?,
)

/** web 视图模型：kind 区分 search / fetch，两类字段都收集，UI 按 kind 挑着渲染。 */
data class WebSummary(
    val kind: String?, // "search" | "fetch"
    val queries: List<String>,
    val url: String?,
    val statusCode: Long?,
    val answer: String?,
    val sources: List<WebSource>,
    val truncated: Boolean?,
) {
    /** search 形态展示的结果条数（有 answer 时也计入胶囊文案由 UI 决定）。 */
    val sourceCount: Int get() = sources.size
}

/**
 * 防御式拼 web 视图：来源首选 meta.sources；meta 缺失时从 output 里抓
 * http(s) URL 去重兜底（fetch / 旧格式结果）。statusCode 只信 meta.statusCode。
 */
fun webSummary(argumentsJson: String?, metaJson: String?, output: String?): WebSummary {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    val queries = (args?.get("queries") as? JsonArray)
        ?.mapNotNull { it.strictString() }
        ?.filter { it.isNotBlank() }
        ?: emptyList()
    val truncated = meta?.get("truncated")?.let { p ->
        (p as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toBooleanStrictOrNull()
    }
    // meta.sources 结构化路径（原生 webSources 校验口径的宽松版：url 必须是字符串）
    val sources = mutableListOf<WebSource>()
    (meta?.get("sources") as? JsonArray)?.forEach { s ->
        val obj = s as? JsonObject ?: return@forEach
        val url = obj["url"].strictString() ?: return@forEach
        sources.add(
            WebSource(
                url = url,
                title = obj["title"].strictString(),
                snippet = obj["snippet"].strictString(),
                publishedAt = obj["publishedAt"].strictString(),
            ),
        )
    }
    if (sources.isEmpty()) {
        // output 兜底：抓 URL（截掉行尾标点），去重保序，最多 20 条防炸列表。
        val urls = Regex("""https?://[^\s"'<>()\\]+""")
            .findAll(output ?: "")
            .map { it.value.trimEnd(',', '.', ';', ')', '。', '，', '；', '）') }
            .distinct()
            .take(20)
            .toList()
        urls.forEach { sources.add(WebSource(it, null, null, null)) }
    }
    val kind = when {
        queries.isNotEmpty() -> "search"
        args?.get("url").strictString() != null -> "fetch"
        else -> null
    }
    return WebSummary(
        kind = kind,
        queries = queries,
        url = args?.get("url").strictString() ?: meta?.get("url").strictString(),
        statusCode = meta?.get("statusCode")?.let { p ->
            runCatching { p.jsonPrimitive.content.toLongOrNull() }.getOrNull()
        },
        answer = meta?.get("answer").strictString(),
        sources = sources,
        truncated = truncated,
    )
}

// ---- todo（任务 2.7）：todo_write 工具行内清单 -------------------------------

/** 单条清单项：content + 三态 status（原生 todosDetail 的校验口径）。 */
data class TodoEntry(val content: String, val status: String) {
    /** 是否为已知三态之一；未知状态 UI 按 pending 处理。 */
    val known: Boolean get() = status == "completed" || status == "in_progress" || status == "pending"
}

/** todo_write 视图模型：清单 + 三态计数。 */
data class TodoListSummary(val todos: List<TodoEntry>) {
    val done: Int get() = todos.count { it.status == "completed" }
    val doing: Int get() = todos.count { it.status == "in_progress" }
    val pending: Int get() = todos.count { it.known && it.status == "pending" }
}

/**
 * 从 arguments（构造的 todos 数组，原生 todosDetail 同字段）或 meta（防御兼容
 * meta.todos / meta.content 数组形态）提取清单。两侧都畸形 → 空清单（UI 隐藏）。
 */
fun todoListSummary(argumentsJson: String?, metaJson: String?): TodoListSummary {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    fun readTodos(o: JsonObject?): List<TodoEntry> {
        val arr = o?.get("todos") as? JsonArray ?: return emptyList()
        val out = mutableListOf<TodoEntry>()
        for (t in arr) {
            val obj = t as? JsonObject ?: continue
            // content 用宽松 content 读取（jsonPrimitive）：数字等原语也容下，但 null 挡掉
            val content = obj["content"]?.let { p ->
                (p as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            } ?: continue
            if (content.isBlank()) continue
            val status = obj["status"]?.let { p ->
                (p as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            } ?: "pending"
            out.add(TodoEntry(content, status))
        }
        return out
    }
    return TodoListSummary(readTodos(args).ifEmpty { readTodos(meta) })
}

// ---- question（任务 2.8）：ask_user_question --------------------------------

/** 一个选项：label 必有（原生 optionEntries 校验口径）。 */
data class QuestionOption(val label: String, val description: String?)

/** 一个问题：id / question 必有，其余可缺（原生 questionEntries 同字段）。 */
data class QuestionEntry(
    val id: String,
    val question: String,
    val header: String?,
    val options: List<QuestionOption>,
    val multiSelect: Boolean,
)

/** 一条已提交答案（PROTOCOL.md §14.2 核实结构）：selected 空 + 无 custom = 跳过。 */
data class AnswerEntry(val id: String, val selected: List<String>, val custom: String?) {
    val skipped: Boolean get() = selected.isEmpty() && custom.isNullOrBlank()
}

/** question 视图模型：问题列表 + 已提交答案（answers 为空 = 尚未回答）。 */
data class QuestionSummary(
    val questions: List<QuestionEntry>,
    val answers: List<AnswerEntry>,
) {
    /** 按 id 配对的已回答问题数（UI 据此显示答案区）。 */
    val answeredCount: Int get() = answers.size
}

/**
 * 防御式拼 question 视图：问题从 arguments.questions（原生 questionEntries 字段，
 * multi_select 蛇形命名）；答案从 output 结果 JSON 的 answers 数组（原生
 * answerEntries + PROTOCOL §14.2：{id, selected:[string], custom?}）。
 */
fun questionSummary(argumentsJson: String?, output: String?): QuestionSummary {
    val args = parseArgsObject(argumentsJson)
    val questions = mutableListOf<QuestionEntry>()
    (args?.get("questions") as? JsonArray)?.forEach { q ->
        val obj = q as? JsonObject ?: return@forEach
        val id = obj["id"].strictString() ?: return@forEach
        val text = obj["question"].strictString() ?: return@forEach
        val options = (obj["options"] as? JsonArray)?.mapNotNull { o ->
            val oo = o as? JsonObject ?: return@mapNotNull null
            oo["label"].strictString()?.let { QuestionOption(it, oo["description"].strictString()) }
        } ?: emptyList()
        questions.add(
            QuestionEntry(
                id = id,
                question = text,
                header = obj["header"].strictString(),
                options = options,
                multiSelect = obj["multi_select"]?.let { p ->
                    (p as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }
                        ?.content?.toBooleanStrictOrNull()
                } == true,
            ),
        )
    }
    // 答案：output 是结果 JSON 文本（原生 answerEntries），畸形时静默为未回答。
    val answers = mutableListOf<AnswerEntry>()
    parseMetaObject(output)?.get("answers")?.let { arr ->
        if (arr is JsonArray) {
            arr.forEach { a ->
                val obj = a as? JsonObject ?: return@forEach
                val id = obj["id"].strictString() ?: return@forEach
                val selected = (obj["selected"] as? JsonArray)
                    ?.mapNotNull { it.strictString() } ?: return@forEach
                answers.add(AnswerEntry(id, selected, obj["custom"].strictString()))
            }
        }
    }
    return QuestionSummary(questions, answers)
}

// ---- details（任务 2.9）：剩余约 40 个工具的通用键值表 -----------------------

/** 键值表一行：label 是字段名，value 是标量值文本。 */
data class DetailField(val label: String, val value: String)

/** details 视图模型：标题（description/path/url 等主打字段）+ 键值行 + 正文兜底。 */
data class DetailsSummary(
    val title: String?,
    val fields: List<DetailField>,
    /** 无键值字段时的正文兜底（output 截断形态）。 */
    val body: String?,
) {
    /** 既无字段也无正文 = UI 显示「（无详情）」。 */
    val isEmpty: Boolean get() = fields.isEmpty() && body.isNullOrBlank()
}

/** details 主打标题的候选键（按序取第一个非空标量；原生 receipt/列表卡的 title 口径）。 */
private val DETAILS_TITLE_KEYS = listOf(
    "description", "objective", "title", "subject", "path", "file_path", "url",
    "name", "target", "agent", "job_id", "id", "prompt",
)

/** 键值表优先展示的键顺序（其余标量键按原序追加在后面）。 */
private val DETAILS_FIELD_KEYS = listOf(
    "status", "state", "kind", "provider", "model", "name", "target", "agent", "id",
    "job_id", "reason", "signal", "exitCode", "pid", "type", "time", "scheduledAt",
    "nextCursor", "revision", "roundsStarted", "maxGoalRounds", "phase", "label",
)

/**
 * 从 arguments + meta 提取标量键值对：只收 string / number / boolean 原语，
 * 跳过嵌套对象 / 数组与超长值（> DETAILS_MAX_FIELD，prompt / content 类长文本）。
 * 两处都没有标量字段时用 output 前 400 字符作正文兜底；再没有 → 空模型。
 */
fun detailsSummary(name: String, argumentsJson: String?, metaJson: String?, output: String?): DetailsSummary {
    val args = parseArgsObject(argumentsJson)
    val meta = parseMetaObject(metaJson)
    // 标量读取：string 原样，number/boolean 用字面文本；JsonNull / 容器返回 null。
    fun scalar(e: JsonElement?): String? = when {
        e == null || e is JsonNull -> null
        e is JsonPrimitive && !e.isString && e.content.length <= DETAILS_MAX_FIELD -> e.content
        e is JsonPrimitive && e.isString && e.content.length <= DETAILS_MAX_FIELD -> e.content
        else -> null
    }
    val fields = LinkedHashMap<String, String>()
    // 先按偏好键序收（args 优先于 meta 同名键），再收剩余标量键。
    for (k in DETAILS_FIELD_KEYS) {
        scalar(args?.get(k))?.let { fields.putIfAbsent(k, it) }
        scalar(meta?.get(k))?.let { fields.putIfAbsent(k, it) }
    }
    for (o in listOf(args, meta)) {
        o?.entries?.forEach { (k, v) ->
            if (k !in fields) scalar(v)?.let { fields[k] = it }
        }
    }
    val list = fields.map { DetailField(it.key, it.value) }
    val title = DETAILS_TITLE_KEYS.firstNotNullOfOrNull { k ->
        args?.get(k).strictString()?.takeIf { it.isNotBlank() && it.length <= DETAILS_MAX_FIELD }
    }
    // 正文兜底：无标量字段时 output 截断形态（保持 details-row 的轻量形态）。
    val body = if (list.isEmpty() && !output.isNullOrBlank()) {
        output.take(400) + if (output.length > 400) "…" else ""
    } else null
    // 什么都没有时至少留工具名当标题，UI 才不是全空白。
    return DetailsSummary(
        title = title ?: if (list.isEmpty() && body == null) name else null,
        fields = list,
        body = body,
    )
}
