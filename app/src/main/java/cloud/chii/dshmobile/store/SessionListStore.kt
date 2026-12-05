package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.SearchView
import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.data.parseSessionSummary
import cloud.chii.dshmobile.data.parsePermissionSelection
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.domain.DirectoryView
import cloud.chii.dshmobile.domain.SearchHit
import cloud.chii.dshmobile.domain.WorkspaceInfo
import cloud.chii.dshmobile.domain.buildSessionGroups
import cloud.chii.dshmobile.domain.parseWorkspaceInfo
import cloud.chii.dshmobile.domain.runningSubagentCounts
import cloud.chii.dshmobile.domain.searchSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.random.Random

/**
 * T3.1 搬移：会话列表（SessionListStore）—— session/list、workspace 分组流、
 * pin/archive、搜索、冷启动本地缓存、目录派生。代码自 AppViewModel 原样搬移
 * （不改派生口径/时序/调度）；对外仍由 AppViewModel 转发给 UI。
 */
internal class SessionListStore(
    private val ctx: StoreContext,
    private val chat: ChatStore,
    private val settings: SettingsStore,
    /** 冷启动自动打开回调（AppViewModel.resolveBootOpen；主页=最近会话兜底链）。 */
    private val resolveBootOpen: () -> Unit,
) {

    companion object {
        private const val CACHE_FILE = "session-cache.json"
    }

    val sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessionsLoading = MutableStateFlow(false)
    val sessionsError = MutableStateFlow<String?>(null)

    // ---- 会话目录（A3-A6，fix-session；对标 workspace tree.ts 派生）----
    /** workspace/follow mux 流的 workspace 实体（空 = 未取到；配合 [workspaceLive] 判降级）。 */
    val workspaceGroups = MutableStateFlow<List<WorkspaceInfo>>(emptyList())
    /** 置顶集（registry-global，workspace/pinSession 回值采用）。 */
    val pinnedSessionIds = MutableStateFlow<Set<String>>(emptySet())
    /** 归档集（默认视图隐藏）。 */
    val archivedSessionIds = MutableStateFlow<Set<String>>(emptySet())
    /** workspace 流是否已拿到 baseline（false = 降级：cwd basename 虚拟组兜底）。 */
    val workspaceLive = MutableStateFlow(false)

    /** 列表目录派生（分组 + 当前会话）；UI 只消费，不自行派生。 */
    val directory: StateFlow<DirectoryView> = combine(
        combine(sessions, workspaceGroups, pinnedSessionIds, archivedSessionIds) { list, workspaces, pinned, archived ->
            // 中间形态：workspaceLive 单独 combine，保证降级切换也会重派生
            listOf(list, workspaces, pinned, archived)
        },
        workspaceLive, ctx.screen,
    ) { base, live, sc ->
        @Suppress("UNCHECKED_CAST")
        val list = base[0] as List<SessionSummary>
        @Suppress("UNCHECKED_CAST")
        val workspaces = base[1] as List<WorkspaceInfo>
        @Suppress("UNCHECKED_CAST")
        val pinned = base[2] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val archived = base[3] as Set<String>
        DirectoryView(
            groups = buildSessionGroups(
                sessions = list,
                workspaces = if (live) workspaces else null,
                pinned = pinned,
                archived = archived,
                currentSessionId = (sc as? Screen.Chat)?.sessionId,
            ),
            currentSessionId = (sc as? Screen.Chat)?.sessionId,
        )
    }.stateIn(ctx.scope, SharingStarted.WhileSubscribed(5000), DirectoryView(emptyList(), null))

    /** A8：父会话 → 运行中子智能体数（session/list 子行直接数）。 */
    val childRunningCounts: StateFlow<Map<String, Int>> = sessions
        .map { runningSubagentCounts(it) }
        .stateIn(ctx.scope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** A10：非当前会话 running→stopped 的"已完成"绿点集合；打开该会话即清除。 */
    val completedUnread = MutableStateFlow<Set<String>>(emptySet())

    // ---- 会话搜索（A5）：本地 + session/search 内容合并，防抖在 UI（300ms）----
    val searchState = MutableStateFlow<SearchView?>(null)

    /** C1 子智能体 chip/弹层/只读视图（独立内部类，见 SubagentPanel）。 */
    val subagent = SubagentPanel(ctx, { sessions.value }, chat)

    // ---- 冷启动/最近会话（主页=最近会话，结构重构）----

    /**
     * 主页候选：updatedAt 最大且 origin!=subagent 且非 blank 且未归档的普通会话
     * （列表已按 updatedAt 降序，取第一个即最近）；一个都没有返回 null。
     * 审查修复 A2/Minor7：补归档过滤（缓存路径 archivedSessionIds 为空不生效）。
     */
    internal fun pickRecentNormal(list: List<SessionSummary>): String? {
        val archived = archivedSessionIds.value
        return list.firstOrNull {
            it.origin != "subagent" && !it.blank && it.sessionId !in archived
        }?.sessionId
    }

    /** A7 归属启发式 ②：恰有一个运行中的顶层会话 → 归它（否则 null，宁可缺省不误标）。 */
    internal fun singleRunningSession(): String? {
        val running = sessions.value.filter { it.running && it.origin != "subagent" }
        return if (running.size == 1) running[0].sessionId else null
    }

    // ---- 本地缓存（DataStore 换成文件版先行，几百 KB 级别）----
    // 卡4：CacheShape.lastSessionId 已删（从未读回；旧缓存文件残留该字段由
    // AppViewModel 的 Json { ignoreUnknownKeys = true } 容忍，反序列化不受影响）
    @kotlinx.serialization.Serializable
    private data class CacheShape(
        val sessions: List<CachedSession> = emptyList(),
    )

    @kotlinx.serialization.Serializable
    private data class CachedSession(
        val sessionId: String, val title: String?, val updatedAt: Long,
        val running: Boolean, val model: String?,
        // 审查修复 A2：缓存必须携带 origin/blank —— 否则冷启动把 subagent 会话或
        // blank 占位当"主页最近会话"打开（pickRecentNormal 过滤条件在缓存上恒真）。
        // 可空缺省：旧缓存文件缺字段时按普通会话回退，不破坏读取。
        val origin: String? = null,
        val blank: Boolean = false,
        val parentSessionId: String? = null,
    )

    internal fun loadLocalCache() {
        runCatching {
            val f = ctx.app.getFileStreamPath(CACHE_FILE)
            if (f.exists()) {
                val c = ctx.json.decodeFromString(CacheShape.serializer(), f.readText())
                sessions.value = c.sessions.map {
                    SessionSummary(
                        it.sessionId, it.title, it.updatedAt, it.running, it.blank, null, it.model,
                        origin = it.origin, parentSessionId = it.parentSessionId,
                    )
                }
            }
        }
    }

    private fun saveLocalCache() {
        runCatching {
            val c = CacheShape(
                sessions = sessions.value.map {
                    CachedSession(
                        it.sessionId, it.title, it.updatedAt, it.running, it.model,
                        origin = it.origin, blank = it.blank, parentSessionId = it.parentSessionId,
                    )
                },
            )
            ctx.app.openFileOutput(CACHE_FILE, android.content.Context.MODE_PRIVATE)
                .use { it.write(ctx.json.encodeToString(CacheShape.serializer(), c).toByteArray()) }
        }
    }

    fun refreshSessions() {
        val g = ctx.holder.gateway ?: return
        ctx.scope.launch(Dispatchers.IO) {
            sessionsLoading.value = true
            runCatching {
                val result = g.rpc("session/list", buildJsonObject { putJsonObject("_request") { } })
                val rawItems = (result["value"].obj()?.get("items") as? JsonArray)
                    .orEmpty()
                    .filterIsInstance<JsonObject>()
                val list = rawItems.map(::parseSessionSummary).sortedByDescending { it.updatedAt }
                // 权限当前模式（对标原生 permission-presets）：SessionSummary 不可改，
                // 从原始 json 的 projections.values 里由 fix-picker 的 parsePermissionSelection
                // 提取（它受理 {permissions:{currentValue}} 投影包裹形态）
                val permBySession = HashMap<String, String>()
                for (o in rawItems) {
                    val sid = o.str("sessionId") ?: continue
                    val projValues = o["projections"].obj()?.get("values").obj() ?: continue
                    parsePermissionSelection(projValues)?.let { permBySession[sid] = it }
                }
                // 审查修复 Minor16：旧网关竞态守卫——forgetPairing→重配对后，旧网关的
                // 在途刷新不得覆盖新状态/触发 openChat（同 streamGen 思路）。null = 本轮作废
                if (ctx.holder.gateway !== g) null else list to permBySession
            }.onSuccess { pair ->
                if (pair == null) return@onSuccess
                val (list, permBySession) = pair
                // A10：跟踪非当前会话 running→stopped（绿点"已完成"，打开即清除）
                val prevRunning = sessions.value.filter { it.running }.map { it.sessionId }.toSet()
                val nowRunning = list.filter { it.running }.map { it.sessionId }.toSet()
                val finished = prevRunning - nowRunning
                val currentOpen = (ctx.screen.value as? Screen.Chat)?.sessionId
                if (finished.isNotEmpty()) {
                    completedUnread.value = (completedUnread.value + finished) - setOfNotNull(currentOpen)
                }
                sessions.value = list
                sessionsError.value = null
                settings.permissionCurrent.value = currentOpen?.let { permBySession[it] }
                saveLocalCache()
                subagent.updateChip() // C1：chip 统计跟随 session/list 刷新
                resolveBootOpen() // 主页=最近会话（冷启动/新配对自动打开；幂等）
            }.onFailure { e ->
                sessionsError.value = classify(e).userMessage
                // 冷启动自动打开失败且尚无当前会话 → 结束 booting（主页显示极简失败态 + 重试）
                if (ctx.booting.value && ctx.screen.value !is Screen.Chat) ctx.booting.value = false
            }
            sessionsLoading.value = false
        }
    }

    // ---- 会话管理（A6，对标 session-actions/：置顶/重命名/归档/复制）----

    // 卡1：RPC 同代守卫（与 search 同款两重校验：mySeq/seq + ctx.holder.gateway !== g）——
    // forgetPairing→重配对后，旧网关在途响应不得覆盖新状态。
    private var pinnedSeq = 0L
    private var archivedSeq = 0L
    private var renameSeq = 0L

    /** 置顶/取消置顶：workspace/(un)pinSession {sessionId} → 回值 pinnedSessionIds 直接采用。 */
    fun setPinned(sessionId: String, pinned: Boolean) {
        val g = ctx.holder.gateway ?: return
        val mySeq = ++pinnedSeq
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(if (pinned) "workspace/pinSession" else "workspace/unpinSession",
                    buildJsonObject { putJsonObject("request") { put("sessionId", sessionId) } })
            }.onSuccess { res ->
                if (mySeq != pinnedSeq || ctx.holder.gateway !== g) return@onSuccess // 过期响应丢弃
                val ids = res["value"].obj()?.strSet("pinnedSessionIds")
                if (ids != null) pinnedSessionIds.value = ids
            }.onFailure { e ->
                if (mySeq != pinnedSeq || ctx.holder.gateway !== g) return@onFailure
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    /** 归档/取消归档：workspace/(un)archiveSession {sessionId} → 回值 archivedSessionIds 采用。 */
    fun setArchived(sessionId: String, archived: Boolean) {
        val g = ctx.holder.gateway ?: return
        val mySeq = ++archivedSeq
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(if (archived) "workspace/archiveSession" else "workspace/unarchiveSession",
                    buildJsonObject { putJsonObject("request") { put("sessionId", sessionId) } })
            }.onSuccess { res ->
                if (mySeq != archivedSeq || ctx.holder.gateway !== g) return@onSuccess // 过期响应丢弃
                val ids = res["value"].obj()?.strSet("archivedSessionIds")
                if (ids != null) archivedSessionIds.value = ids
                // A11：搜索命中归档行给"取消归档"入口 —— 归档集变化后重跑最近搜索刷新结果
                lastSearchQuery?.let { withContext(Dispatchers.Main) { search(it) } }
            }.onFailure { e ->
                if (mySeq != archivedSeq || ctx.holder.gateway !== g) return@onFailure
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    /** 重命名（session/rename {sessionId,title}）：成功后刷新列表取回投影 title。 */
    fun renameSession(sessionId: String, title: String) {
        val g = ctx.holder.gateway ?: return
        val t = title.trim()
        if (t.isEmpty()) return
        val mySeq = ++renameSeq
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc("session/rename", buildJsonObject {
                    putJsonObject("request") { put("sessionId", sessionId); put("title", t) }
                })
            }.onSuccess {
                if (mySeq != renameSeq || ctx.holder.gateway !== g) return@onSuccess // 过期响应丢弃
                refreshSessions()
            }.onFailure { e ->
                if (mySeq != renameSeq || ctx.holder.gateway !== g) return@onFailure
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    // ---- workspace/follow 分组流（A3；独立轻量流，勿动会话 chat 流）----
    // 帧格式（workspace-controller types.ts:153）：
    //  baseline/replace {value:{items:[WorkspaceView], archivedSessionIds, pinnedSessionIds}}；
    //  增量 upsert{workspace} / remove{workspaceId} / order{workspaceIds} / archived{ids} / pinned{ids}。
    // 失败/超时 5s 不阻塞列表：workspaceLive=false → 目录派生退化为 cwd basename 兜底分组。

    private var wsStream: MuxStream? = null
    private var wsGen = 0L
    private var wsRetry: Job? = null
    private var wsAttempts = 0

    /** 打开（或重开）workspace/follow；断线退避重开（口径同 $events 流）。 */
    fun startWorkspaceFollow() {
        val g = ctx.holder.gateway ?: return
        wsRetry?.cancel()
        wsRetry = null
        wsAttempts = 0
        openWorkspaceFollow(g)
    }

    private fun openWorkspaceFollow(g: cloud.chii.dshmobile.data.DshGateway) {
        ctx.holder.gateway?.closeStream(wsStream) // 开新流前先关旧流（防双活 WS 泄漏）
        val gen = ++wsGen
        workspaceLive.value = false // 新代际先回降级态，等 baseline 再标 live
        val stream = g.openStream(
            endpoint = "workspace/follow",
            args = buildJsonObject { }, // follow 无参数（REMOTE 端 args:{}）
            onFrame = { el ->
                (el as? JsonObject)?.let { o ->
                    ctx.scope.launch(Dispatchers.Main) { if (gen == wsGen) applyWorkspaceFrame(o) }
                }
            },
            onEnd = { err ->
                ctx.scope.launch(Dispatchers.Main) {
                    if (gen != wsGen) return@launch
                    if (err != null) {
                        workspaceLive.value = false // 降级：列表立即用 cwd 兜底分组
                        scheduleWorkspaceRetry(g)
                    }
                }
            },
        )
        wsStream = stream
        // 5s 超时护栏：baseline 迟到不阻塞列表（workspaceLive 已是 false，仅保持语义）
        ctx.scope.launch(Dispatchers.Main) {
            delay(5_000)
            if (gen == wsGen && !workspaceLive.value) {
                workspaceLive.value = false
            }
        }
    }

    /** mux item → 目录状态折叠（代际已由调用方校验）。 */
    private fun applyWorkspaceFrame(o: JsonObject) {
        when (o.str("type")) {
            "baseline", "replace" -> {
                val v = o["value"].obj() ?: return
                workspaceGroups.value = (v["items"] as? JsonArray).orEmpty()
                    .filterIsInstance<JsonObject>()
                    .mapNotNull(::parseWorkspaceInfo)
                archivedSessionIds.value = v.strSet("archivedSessionIds")
                pinnedSessionIds.value = v.strSet("pinnedSessionIds")
                workspaceLive.value = true
                wsAttempts = 0
            }
            "upsert" -> {
                val w = (o["workspace"].obj())?.let(::parseWorkspaceInfo) ?: return
                val cur = workspaceGroups.value.toMutableList()
                val i = cur.indexOfFirst { it.workspaceId == w.workspaceId }
                if (i >= 0) cur[i] = w else cur.add(w)
                workspaceGroups.value = cur
            }
            "remove" -> {
                val id = o.str("workspaceId") ?: return
                workspaceGroups.value = workspaceGroups.value.filterNot { it.workspaceId == id }
            }
            "order" -> {
                val ids = o.strList("workspaceIds")
                val byId = workspaceGroups.value.associateBy { it.workspaceId }
                workspaceGroups.value =
                    ids.mapNotNull { byId[it] } + workspaceGroups.value.filter { it.workspaceId !in ids }
            }
            "archived" -> archivedSessionIds.value = o.strSet("archivedSessionIds")
            "pinned" -> pinnedSessionIds.value = o.strSet("pinnedSessionIds")
        }
    }

    /** 指数退避重开（0.5s → 10s + 抖动，口径同 $events 流）；换网关后不再重开。 */
    private fun scheduleWorkspaceRetry(g: cloud.chii.dshmobile.data.DshGateway) {
        if (ctx.holder.gateway !== g || wsRetry?.isActive == true) return
        wsRetry = ctx.scope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl wsAttempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            wsAttempts++
            if (ctx.holder.gateway === g) openWorkspaceFollow(g)
        }
    }

    internal fun closeWorkspaceFollow() {
        wsRetry?.cancel()
        wsRetry = null
        wsGen++ // 旧流迟到帧按代际丢弃
        ctx.holder.gateway?.closeStream(wsStream)
        wsStream = null
        workspaceGroups.value = emptyList()
        pinnedSessionIds.value = emptySet()
        archivedSessionIds.value = emptySet()
        workspaceLive.value = false
    }

    private fun JsonObject.strSet(k: String): Set<String> = strList(k).toSet()

    private fun JsonObject.strList(k: String): List<String> =
        (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    // ---- 会话搜索（A5）：本地即时 + session/search 内容合并（失败静默降级本地）----

    private var searchJob: Job? = null
    private var searchSeq = 0L
    /** 最近一次搜索词（归档/取消归档后重跑，让结果即时反映归档过滤）。 */
    private var lastSearchQuery: String? = null

    /** UI 防抖 300ms 后调用；空 query 清空搜索态。 */
    fun search(query: String) {
        searchJob?.cancel()
        val g = ctx.holder.gateway ?: return
        val q = query.trim()
        if (q.isEmpty()) {
            searchSeq++
            lastSearchQuery = null
            searchState.value = null
            return
        }
        lastSearchQuery = q
        val current = (ctx.screen.value as? Screen.Chat)?.sessionId
        val mySeq = ++searchSeq
        // 本地立即出结果（纯函数派生，不等待网络）
        val local = searchSessions(
            sessions = sessions.value,
            workspaces = workspaceGroups.value.takeIf { workspaceLive.value },
            archived = archivedSessionIds.value,
            currentSessionId = current,
            query = q,
            content = emptyList(),
        )
        searchState.value = SearchView(local.rows, local.hasMore, loading = true)
        searchJob = ctx.scope.launch(Dispatchers.IO) {
            val content = runCatching {
                val res = g.rpc("session/search", buildJsonObject {
                    putJsonObject("request") { put("query", q) }
                })
                val v = res["value"].obj()
                val items = (v?.get("items") as? JsonArray).orEmpty()
                    .filterIsInstance<JsonObject>()
                    .mapNotNull { hit ->
                        hit.str("sessionId")?.let { SearchHit(it, hit.str("snippet").orEmpty()) }
                    }
                items to (v?.bool("hasMore") ?: false)
            }.getOrNull() ?: (emptyList<SearchHit>() to false) // 失败静默降级本地结果
            withContext(Dispatchers.Main) {
                // 卡3：代际守卫（与 refreshSessions 对称）——重配对后旧网关的搜索响应不得写入 searchState
                if (mySeq != searchSeq || ctx.holder.gateway !== g) return@withContext // 已有更新的搜索/旧网关，过期响应丢弃
                val merged = searchSessions(
                    sessions = sessions.value,
                    workspaces = workspaceGroups.value.takeIf { workspaceLive.value },
                    archived = archivedSessionIds.value,
                    currentSessionId = current,
                    query = q,
                    content = content.first,
                    hasMore = content.second,
                )
                searchState.value = SearchView(merged.rows, merged.hasMore, loading = false)
            }
        }
    }

    fun clearSearch() {
        searchSeq++
        searchJob?.cancel()
        searchJob = null
        lastSearchQuery = null
        searchState.value = null
    }

    /** 解除配对/关闭时清空列表派生状态（子智能体状态经 [subagent] 一并清空）。 */
    internal fun closeSubagentState() {
        subagent.clear()
        clearSearch()
    }
}
