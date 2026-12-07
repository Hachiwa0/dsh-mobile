package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话目录纯函数集（fix-session；无 android 依赖，可 JVM 单测）。
 * 对标原生 Web workspace 浏览器（@deepseek-ai/dsh-client-ui-workspace/src/client）：
 *  - 过滤：tree.ts sessionVisible（origin=='subagent' 隐藏；blank 只留当前选中；归档默认隐藏）
 *  - 分组：tree.ts groupByWorkspace / sectionMembers（workspace 手动序 + 置顶领先 + 未分组桶）
 *  - 标题：sessionTitle + workspaceLabel（投影 title → cwd basename → id 短前缀）
 *  - 搜索：tree.ts deriveSearchResults（本地 title/label/id 子串 + 内容命中去重合并）
 * wire 真源：dsh-api-workspace-controller/src/types.ts:14（WorkspaceView）、
 * dsh-api-session-controller/src/types.ts:170（SessionSearchItem，snippet ≤240cp、上限 20）。
 */

// ---- 模型 ----

/**
 * workspace/follow baseline items 的本地形态
 * （WorkspaceView = {workspaceId, path, title, sessionIds(手动序), createdAt, updatedAt}）。
 */
data class WorkspaceInfo(
    val workspaceId: String,
    val path: String,
    val title: String,
    /** 会话的手动顺序（workspace 内按它排，对标 tree.ts「accounted in manual order」） */
    val sessionIds: List<String>,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
)

/** WorkspaceView JSON → WorkspaceInfo；workspaceId 缺失返回 null（畸形条目跳过）。 */
fun parseWorkspaceInfo(o: JsonObject): WorkspaceInfo? {
    val id = o.str("workspaceId") ?: return null
    val iso = { k: String -> o.str(k)?.let(::parseIsoMillis) }
    return WorkspaceInfo(
        workspaceId = id,
        path = o.str("path").orEmpty(),
        title = o.str("title").orEmpty(),
        // sessionIds 是 SessionId 字符串数组（WorkspaceView.sessionIds: readonly SessionId[]）
        sessionIds = (o["sessionIds"] as? JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
            .orEmpty(),
        createdAt = iso("createdAt"),
        updatedAt = iso("updatedAt"),
    )
}

/** ISO-8601 → epoch ms；解析失败返回 null（时间仅用于展示，不参与分组正确性）。 */
private fun parseIsoMillis(s: String): Long? = runCatching {
    java.time.Instant.parse(s).toEpochMilli()
}.getOrNull()

/** 未分组桶的 key（对标 tree.ts UNGROUPED_KEY = ''） */
const val UNGROUPED_KEY = ""

/** 未分组桶标题（locales.ts zh 'group.ungrouped': '未分组'） */
const val UNGROUPED_TITLE = "未分组"

/** 一个分区：组头事实 + 组内可见会话（顺序已排好：置顶领先）。 */
data class SessionGroup(
    /** workspaceId / "cwd:<basename>" 虚拟组 / UNGROUPED_KEY */
    val key: String,
    /** 组头标题：workspace.title / cwd basename / 未分组 */
    val title: String,
    /** 组内可见会话（置顶领先，其余按给定顺序） */
    val sessions: List<SessionSummary>,
    /** 是否来自 workspace 实体（false = 降级 cwd 虚拟组或未分组桶） */
    val fromWorkspace: Boolean,
)

/** 内容搜索单条命中（session/search items，对标 SessionSearchItem）。 */
data class SearchHit(val sessionId: String, val snippet: String)

/** 搜索结果行（对标 tree.ts SearchResultNode 的移动端子集）。 */
data class SearchRow(
    val sessionId: String,
    /** displayTitle（blank 不参与搜索） */
    val title: String,
    /** 组标签：workspace.title / cwd basename / 未分组 */
    val groupLabel: String,
    /** 内容命中片段（session/search 给出时才有） */
    val snippet: String?,
)

/** 合并搜索结果：本地 + 内容、去重、截断（对标 deriveSearchResults）。 */
data class SearchOutcome(val rows: List<SearchRow>, val hasMore: Boolean)

/** 搜索统一上限（= 服务端 SESSION_SEARCH_RESULT_LIMIT）。 */
const val SEARCH_LIMIT = 20

// ---- 标题（A4，对标 tree.ts sessionTitle + workspaceLabel）----

/**
 * 行显示标题：投影 title（trim 非空）→ cwd basename → sessionId 前 8 位。
 * blank 会话不在此取标题（渲染层本地化为「新会话」，同 Web blank → '' → t('row.newSession')）。
 */
fun displayTitle(s: SessionSummary): String {
    s.title?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    cwdBasename(s.cwd)?.let { return it }
    return s.sessionId.take(8)
}

/** 路径 basename（'/' 与 '\' 都接受；无 basename 时返回原路径，对标 workspaceTitleOf）。 */
fun cwdBasename(path: String?): String? {
    if (path.isNullOrBlank()) return null
    val norm = path.trim().trimEnd('/', '\\')
    if (norm.isEmpty()) return null
    val base = norm.substringAfterLast('/').substringAfterLast('\\')
    return base.ifBlank { null }
}

// ---- 过滤（A1/A2，对标 tree.ts sessionVisible）----

/**
 * 单行可见性：subagent 行隐藏；blank 行只保留当前选中的那条
 * （[currentSessionId] 为 null 时全部 blank 隐藏）；归档按调用方前置过滤。
 */
fun isSessionVisible(s: SessionSummary, currentSessionId: String?): Boolean {
    if (s.origin == "subagent") return false
    if (s.blank && s.sessionId != currentSessionId) return false
    return true
}

/** 可见会话（按传入顺序保留；调用方传 updatedAt 降序的全量列表）。 */
fun visibleSessions(sessions: List<SessionSummary>, currentSessionId: String?): List<SessionSummary> =
    sessions.filter { isSessionVisible(it, currentSessionId) }

/**
 * A9 新会话复用：从列表找"未隐藏的那条" blank（即当前选中的占位），
 * session/create 复用它的 sessionId；没有则返回 null（不带 sessionId 新建）。
 */
fun pickReusableBlank(sessions: List<SessionSummary>, currentSessionId: String?): String? =
    sessions.firstOrNull { it.blank && isSessionVisible(it, currentSessionId) }?.sessionId

// ---- 分组（A3，对标 tree.ts groupByWorkspace / deriveGroups / sectionMembers）----

/**
 * 目录视图：组列表 + 当前打开会话（组头高亮用它判 containsCurrent）。
 */
data class DirectoryView(
    val groups: List<SessionGroup>,
    val currentSessionId: String?,
)

/**
 * 分组派生主入口。
 * @param sessions 全量列表（updatedAt 降序；含 subagent/blank/归档行，内部自行过滤）
 * @param workspaces workspace 实体（follow 流顺序）；null = 流失败/超时 → 降级为
 *        cwd basename 虚拟组兜底（无 cwd 的落「未分组」）
 * @param pinned 置顶集（组内领先，对标 sectionMembers「pinned rows lead their section」）
 * @param archived 归档集（默认视图隐藏；成员槽位保留以便取消归档后回到原组）
 * @param currentSessionId 当前打开会话（blank 过滤 + containsCurrent）
 */
fun buildSessionGroups(
    sessions: List<SessionSummary>,
    workspaces: List<WorkspaceInfo>?,
    pinned: Set<String>,
    archived: Set<String>,
    currentSessionId: String?,
): List<SessionGroup> {
    val visible = sessions
        .filter { isSessionVisible(it, currentSessionId) && it.sessionId !in archived }
    val byId = visible.associateBy { it.sessionId }
    val groups = mutableListOf<SessionGroup>()
    if (workspaces != null) {
        // workspace 组按 follow 流顺序；成员按 sessionIds 手动序（缺席的条目等 summary 落地再显示）
        val accounted = mutableSetOf<String>()
        for (w in workspaces) {
            // 审查修复 A6（防御）：服务端 workspace 数据可能把同一 sessionId 写进多个组/
            // 同组重复，LazyColumn key 撞车即崩——组成员组内去重，跨组首见组保留
            val members = w.sessionIds.mapNotNull { id -> byId[id]?.also { accounted.add(it.sessionId) } }
                .distinctBy { it.sessionId }
            groups += SessionGroup(
                key = w.workspaceId,
                title = w.title.ifBlank { cwdBasename(w.path) ?: UNGROUPED_TITLE },
                sessions = pinFirst(members, pinned),
                fromWorkspace = true,
            )
        }
        // 组外散落会话 → 单一「未分组」桶（tree.ts stray → UNGROUPED_KEY）
        val stray = visible.filter { it.sessionId !in accounted }
        if (stray.isNotEmpty()) {
            groups += SessionGroup(UNGROUPED_KEY, UNGROUPED_TITLE, pinFirst(stray, pinned), fromWorkspace = false)
        }
    } else {
        // 降级：按 cwd basename 虚拟组（组序 = 组内最新 updatedAt 降序），无 cwd 落「未分组」
        val buckets = LinkedHashMap<String, MutableList<SessionSummary>>()
        for (s in visible) {
            val key = cwdBasename(s.cwd)?.let { "cwd:$it" } ?: UNGROUPED_KEY
            buckets.getOrPut(key) { mutableListOf() }.add(s)
        }
        val ordered = buckets.entries.sortedByDescending { (_, list) -> list.maxOf { it.updatedAt } }
        for ((key, list) in ordered) {
            val title = if (key == UNGROUPED_KEY) UNGROUPED_TITLE else key.removePrefix("cwd:")
            groups += SessionGroup(key, title, pinFirst(list, pinned), fromWorkspace = false)
        }
    }
    return groups
}

/** 置顶行组内领先，其余保持调用方顺序（同分区不重排）。 */
/**
 * 组内排序：**按更新时间倒序，置顶行领前**（对标原生 `tree.ts` 的 `orderByRecency` +
 * `sectionMembers`）。
 *
 * 原生 `orderByRecency`（tree.ts:147-161）：`updatedAt` 降序，同值时以 `sessionId` 升序做
 * 确定性 tie-break；`sectionMembers`（:261-274）再把置顶行提到前面。置顶行之间同样保持
 * 时间倒序（原生注释：pinned rows lead their section **in the local order**）。
 *
 * 此前直接用服务端 `WorkspaceView.sessionIds` 的原始顺位，只在置顶/非置顶间做了一次
 * 稳定分割——服务端手动序不等于时间序时，抽屉里看起来就是"没按时间排"。
 */
private fun pinFirst(members: List<SessionSummary>, pinned: Set<String>): List<SessionSummary> {
    val byRecency = members.sortedWith(
        compareByDescending<SessionSummary> { it.updatedAt }.thenBy { it.sessionId },
    )
    return byRecency.filter { it.sessionId in pinned } + byRecency.filter { it.sessionId !in pinned }
}

// ---- 搜索（A5，对标 tree.ts deriveSearchResults）----

/**
 * 本地 + 内容合并搜索（调用方先本地出结果，内容 RPC 回来后再合并一次）。
 *  - blank 不参与（Web：blank rows are query-excluded）；subagent/归档行不可见即不参与；
 *  - 本地命中：displayTitle / 组标签 / sessionId 子串（大小写不敏感）；
 *  - 内容命中追加在本地之后，同一会话去重（保留先出现者 + 带上 snippet）；
 *  - 上限 [SEARCH_LIMIT]，hasMore 透传内容搜索的 hasMore。
 */
fun searchSessions(
    sessions: List<SessionSummary>,
    workspaces: List<WorkspaceInfo>?,
    archived: Set<String>,
    currentSessionId: String?,
    query: String,
    content: List<SearchHit>,
    hasMore: Boolean = false,
    limit: Int = SEARCH_LIMIT,
): SearchOutcome {
    val q = query.trim()
    if (q.isEmpty()) return SearchOutcome(emptyList(), false)
    val ql = q.lowercase()

    val groupLabelOf: (SessionSummary) -> String = { s ->
        workspaces?.firstOrNull { s.sessionId in it.sessionIds }?.title
            ?: cwdBasename(s.cwd)
            ?: UNGROUPED_TITLE
    }
    // 参与搜索的会话：可见 + 非 blank + 非归档
    val pool = sessions.filter {
        isSessionVisible(it, currentSessionId) && !it.blank && it.sessionId !in archived
    }
    val local = pool.filter { s ->
        displayTitle(s).lowercase().contains(ql) ||
            groupLabelOf(s).lowercase().contains(ql) ||
            s.sessionId.lowercase().contains(ql)
    }
    val byId = pool.associateBy { it.sessionId }
    val contentOnly = content.mapNotNull { hit -> byId[hit.sessionId] }

    val rows = LinkedHashMap<String, SearchRow>()
    for (s in local) {
        rows[s.sessionId] = SearchRow(s.sessionId, displayTitle(s), groupLabelOf(s), snippet = null)
    }
    val snippetOf = content.associate { it.sessionId to it.snippet }
    for (s in contentOnly) {
        rows.putIfAbsent(s.sessionId, SearchRow(s.sessionId, displayTitle(s), groupLabelOf(s), snippetOf[s.sessionId]))
    }
    // 已在本地命中的行若同时有内容命中，补上 snippet
    val out = rows.values.take(limit).map { r ->
        snippetOf[r.sessionId]?.let { r.copy(snippet = it) } ?: r
    }
    return SearchOutcome(out, hasMore)
}

// ---- 行状态（A7/A8/A10，对标 Rows.tsx sessionStatuses / runningChildCount）----

/**
 * 每个父会话的运行中子智能体数（session/list 已含子行，直接数）。
 */
fun runningSubagentCounts(sessions: List<SessionSummary>): Map<String, Int> =
    sessions
        .filter { it.origin == "subagent" && it.running && it.parentSessionId != null }
        .groupingBy { it.parentSessionId!! }
        .eachCount()

/** 当前打开会话的子智能体统计（C1 chip：总数/运行中数；无子会话返回 null → chip 隐藏）。 */
data class SubagentChipState(val total: Int, val running: Int)

fun subagentChipOf(sessions: List<SessionSummary>, parentSessionId: String): SubagentChipState? {
    val children = sessions.filter { it.origin == "subagent" && it.parentSessionId == parentSessionId }
    if (children.isEmpty()) return null
    return SubagentChipState(total = children.size, running = children.count { it.running })
}

/** 待交互归会话的 kind（"等待审批"/"等待回答"/"计划待审" 的判别键）。 */
fun pendingKindOf(p: PendingInteraction): String? = when (p.kind) {
    "approval/request" -> "approval"
    "user-questions/request" -> {
        // 计划评审走 user-questions 通道：首个问题的 intent.kind == 'plan-review'（§14.2）
        val first = (p.payload?.get("questions") as? JsonArray)?.firstOrNull().obj()
        if (first?.get("intent").obj()?.str("kind") == "plan-review") "plan-review" else "question"
    }
    else -> null
}

/**
 * 会话 → 待交互 kind 映射（A7 徽标数据）：归属取 PendingInteraction.sessionId，
 * 即 $events waterfall 帧顶层的 agentId（任务 0.2 修正：agentId 就是会话 id，
 * 原生 dsh-agent src/types.ts:18 `Agent.id: SessionId`）。同一会话多条待交互时
 * 保留最先到达的一条。
 */
fun pendingKindBySession(pending: Map<String, PendingInteraction>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (p in pending.values) {
        // 任务 0.2：sessionId 直接来自 waterfall 帧 agentId（upsert 处已赋值），无启发式回退。
        val sid = p.sessionId ?: continue
        val kind = pendingKindOf(p) ?: continue
        out.putIfAbsent(sid, kind)
    }
    return out
}

/**
 * 权威徽标合并（任务 0.2）：waterfall 实时归属优先；session/state 的 pendingInput
 * （原生 SessionPendingInput："approval"|"question"|"other"）补齐未被 waterfall 覆盖的会话
 * ——例如 App 重启后错过的请求只剩服务端权威状态可依据。"other" 不映射徽标。
 */
fun mergePendingKindBySession(
    waterfall: Map<String, String>,
    remote: Map<String, List<String>>,
): Map<String, String> {
    val out = LinkedHashMap(waterfall)
    for ((sid, kinds) in remote) {
        if (sid in out) continue
        when (kinds.firstOrNull()) {
            "approval" -> out[sid] = "approval"
            "question" -> out[sid] = "question"
            // "other" / 空列表：无对应徽标文案，跳过
        }
    }
    return out
}

/** 待交互徽标文案（locales.ts zh：等待审批 / 计划待审 / 等待回答）。 */
fun pendingLabel(kind: String): String? = when (kind) {
    "approval" -> "等待审批"
    "plan-review" -> "计划待审"
    "question" -> "等待回答"
    else -> null
}

// ---- 时间（行内相对时间，locales.ts relativeTime 的中文口径）----

/** 相对时间：<1min 刚刚 / <1h N 分钟前 / <24h N 小时前 / <7d N 天前 / 其余 MM-dd。 */
fun relativeTime(updatedAt: Long, now: Long): String {
    if (updatedAt <= 0) return ""
    val diff = now - updatedAt
    if (diff < 60_000L) return "刚刚"
    if (diff < 3_600_000L) return "${diff / 60_000L} 分钟前"
    if (diff < 86_400_000L) return "${diff / 3_600_000L} 小时前"
    if (diff < 7L * 86_400_000L) return "${diff / 86_400_000L} 天前"
    return runCatching { SimpleDateFormat("MM-dd", Locale.US).format(Date(updatedAt)) }.getOrDefault("")
}
