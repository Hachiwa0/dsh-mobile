package cloud.chii.dshmobile

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.GlmClient
import cloud.chii.dshmobile.data.GlmQuotaView
import cloud.chii.dshmobile.data.InteractionsClient
import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.PairResult
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.data.CatalogUi
import cloud.chii.dshmobile.data.parseCatalog
import cloud.chii.dshmobile.data.parseGlmQuota
import cloud.chii.dshmobile.data.parsePermissionCatalog
import cloud.chii.dshmobile.data.parsePermissionSelection
import cloud.chii.dshmobile.data.parseSessionSummary
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.SendState
import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ApplyResult
import cloud.chii.dshmobile.domain.CatalogState
import cloud.chii.dshmobile.domain.ChatMeta
import cloud.chii.dshmobile.domain.ConnState
import cloud.chii.dshmobile.domain.ErrKind
import cloud.chii.dshmobile.domain.InteractionCenter
import cloud.chii.dshmobile.domain.ModelSel
import cloud.chii.dshmobile.domain.OlderState
import cloud.chii.dshmobile.domain.OutgoingState
import cloud.chii.dshmobile.domain.PendingInteraction
import cloud.chii.dshmobile.domain.Publication
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.SessionStatsView
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.UsageView
import cloud.chii.dshmobile.domain.DirectoryView
import cloud.chii.dshmobile.domain.SearchHit
import cloud.chii.dshmobile.domain.SubagentChipState
import cloud.chii.dshmobile.domain.WorkspaceInfo
import cloud.chii.dshmobile.domain.buildSessionGroups
import cloud.chii.dshmobile.domain.parseWorkspaceInfo
import cloud.chii.dshmobile.domain.pendingKindBySession
import cloud.chii.dshmobile.domain.pickReusableBlank
import cloud.chii.dshmobile.domain.runningSubagentCounts
import cloud.chii.dshmobile.domain.searchSessions
import cloud.chii.dshmobile.domain.subagentChipOf
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.platform.AndroidUiDispatcher
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random

/**
 * 屏幕路由（结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））：
 * 全屏会话列表页已删除 —— 已配对即永远渲染 ChatScreen（以"当前会话"为准），
 * 会话目录只以半屏左抽屉（ui/SessionDrawer.kt）存在；剩 Chat 与 Pair 两种。
 */
sealed interface Screen {
    data class Chat(val sessionId: String) : Screen

    /** 子智能体只读视图（C1/C2）：parentId 用于返回父会话（follow 流保持打开，不丢状态）。 */
    data class Subagent(val parentId: String, val childId: String) : Screen
    data object Pair : Screen
}

/**
 * 待发送图片（S3.6 §14.4，PLAN-05 prompt 图片内联）：Photo Picker 选中的图片
 * 读为 base64 后暂存；发送时以 {type:"image",mediaType,data,name?} 前插进 content。
 */
data class PendingImage(
    val mediaType: String,
    val dataBase64: String,
    val name: String? = null,
)

/** —— C1 子智能体可见性（fix-session；数据全部来自 session/list + session/projections）—— */

/** 底部弹层里的一行：catalog 条目 + session/list 对齐出的 running。 */
data class SubagentEntryUi(
    val sessionId: String,
    /** 标题 = label ?: name ?: id 短前缀（catalog.ts；external 已跳过） */
    val label: String?,
    val name: String?,
    /** one-shot | continuable | unknown（external 不在列） */
    val mode: String?,
    val createdAt: Long?,
    val running: Boolean,
)

/** 子智能体弹层数据（SubagentSheetContent 消费）。 */
data class SubagentSheetUi(
    val parentSessionId: String,
    val entries: List<SubagentEntryUi>,
    val loading: Boolean,
    /** session/projections 返回 migration-required */
    val migrationRequired: Boolean = false,
    /** rpc 失败（静默降级为空态 + 失败条） */
    val failed: Boolean = false,
)

/** 子智能体只读视图状态（Screen.Subagent 消费）。 */
data class SubagentViewUi(
    val title: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** 搜索视图（SearchOutcome + loading 位；null = 未在搜索）。 */
data class SearchView(
    val rows: List<cloud.chii.dshmobile.domain.SearchRow>,
    val hasMore: Boolean,
    val loading: Boolean,
)

/**
 * 全局 VM（状态切分 §5.2；结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））：
 * reducer 是唯一真相源，flow 只在 flush 时从 reducer 读快照；
 * 已配对即永远停在 ChatScreen（当前会话），无全屏列表页。
 */
class AppViewModel(
    app: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(app) {

    companion object {
        private const val PREFS = "dsh_mobile"
        private const val K_BASE = "base_url"
        private const val K_TOKEN = "dg_token"
        private const val CACHE_FILE = "session-cache.json"
    }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    var gateway: DshGateway? = null; private set
    val paired = MutableStateFlow(false)
    val screen = MutableStateFlow<Screen>(Screen.Pair)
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
        workspaceLive, screen,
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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DirectoryView(emptyList(), null))

    /** A8：父会话 → 运行中子智能体数（session/list 子行直接数）。 */
    val childRunningCounts: StateFlow<Map<String, Int>> = sessions
        .map { runningSubagentCounts(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** A7：会话 → 待交互 kind（"等待审批/等待回答"徽标）。 */
    val pendingBySession: StateFlow<Map<String, String>> = InteractionCenter.pending
        .map { pendingKindBySession(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** A10：非当前会话 running→stopped 的"已完成"绿点集合；打开该会话即清除。 */
    val completedUnread = MutableStateFlow<Set<String>>(emptySet())

    // ---- 会话搜索（A5）：本地 + session/search 内容合并，防抖在 UI（300ms）----
    val searchState = MutableStateFlow<SearchView?>(null)

    // ---- C1 子智能体可见性 ----
    /** 当前打开会话的子智能体统计 chip（null = 无子会话，chip 隐藏）。 */
    val subagentChip = MutableStateFlow<SubagentChipState?>(null)
    /** 子智能体弹层数据（null = 关闭）。 */
    val subagentSheet = MutableStateFlow<SubagentSheetUi?>(null)
    /** 子智能体只读视图：消息项（独立 SessionReducer 解析，不改 SessionReducer）。 */
    val subagentViewItems = MutableStateFlow<List<ChatItem>>(emptyList())
    val subagentView = MutableStateFlow(SubagentViewUi())

    // ---- 切分后的聊天状态（§5.2）----
    val chatItems = MutableStateFlow<PersistentList<cloud.chii.dshmobile.model.ChatItem>>(persistentListOf())
    val chatTail = MutableStateFlow<TailState?>(null)
    val chatMeta = MutableStateFlow(ChatMeta())
    val chatUsage = MutableStateFlow(UsageView())
    /** 会话统计（StatsDock 契约）：publish 时从 reducer.stats() 同步（reducer 由 fix-dock 扩展）。 */
    val chatStats = MutableStateFlow<SessionStatsView?>(null)

    val chatError = MutableStateFlow<AppError?>(null)
    val chatNotice = MutableStateFlow<String?>(null)
    val catalog = MutableStateFlow<CatalogUi?>(null)
    /** 模型目录加载状态（§14.3：加载中/失败 strip 由 ModelPickerSheet 渲染）。 */
    val catalogState = MutableStateFlow(CatalogState.Idle)
    /** 选择提交中的模型（§14.3：对应行勾 → 行内 spinner，选择期间禁发新选择）。 */
    val selectingModel = MutableStateFlow<ModelSel?>(null)
    val connState = MutableStateFlow(ConnState.Idle)

    /** 审批/追问提交中的 eventId 集合（§14.1/§14.2：提交中整卡禁用）。 */
    val interactionBusy = MutableStateFlow<Set<String>>(emptySet())

    // ---- 乐观发送 / 历史分页（§8.2 §8.3；UI 由接线代理接）----
    /** 排队提示：rpc 已确认（Sent）但 follow 事件尚未确认的数量。 */
    val queuedCount = MutableStateFlow(0)
    /** 历史向上分页状态：Idle/Loading/Done/Exhausted。 */
    val olderState = MutableStateFlow(OlderState.Idle)
    /** 是否还有更早历史（快照/分页响应的 hasMore）。 */
    val olderAvailable = MutableStateFlow(false)

    // ---- GLM 额度（GlmClient 契约由并行代理交付；失败静默降级 null）----
    val glmQuota = MutableStateFlow<GlmQuotaView?>(null)
    val glmLoading = MutableStateFlow(false)
    /** GLM API key（持久化 filesDir/glm-key.json，session-cache.json 旁）。 */
    val glmKey = MutableStateFlow("")
    private val glmClient = GlmClient()
    private var glmJob: kotlinx.coroutines.Job? = null
    private var lastGlmFetchAt = 0L

    // ---- 权限预设（对标原生 permission-presets；目录由 fix-picker 契约交付）----
    /** permissionPresets/catalog 解析结果（null = 尚未加载）。 */
    val permissionOptions = MutableStateFlow<List<PresetOptionUi>?>(null)
    /** 当前会话权限模式（session/list 投影 permissions.currentValue）。 */
    val permissionCurrent = MutableStateFlow<String?>(null)
    val permissionLoading = MutableStateFlow(false)
    /** 目录加载失败文案（Sheet 内静默展示，不进 chatError）。 */
    val permissionError = MutableStateFlow<String?>(null)
    private var permissionsLoaded = false

    /**
     * 冷启动自动打开是否尚无结果（主页=最近会话）：true = 主页还在等待
     * "最近会话 / newChat 兜底" 落地，MainActivity 显示极简 loading（避免白屏闪烁）。
     */
    val booting = MutableStateFlow(true)

    // ---- 连接内部状态 ----
    private var ws: MuxStream? = null
    private var reducer: SessionReducer? = null
    private var collectJob: Job? = null
    /** openStream 的装配协程（fix：切会话/关闭时先取消，防失控协程写脏状态）。 */
    private var setupJob: Job? = null
    private var reconnectJob: Job? = null
    private var attempts = 0
    private var intentionalClose = false

    /**
     * 流代际号（fix：帧跨会话串扰）：每次 openStream 同步自增；
     * 帧/迟到回调都带自己的代际，处理前校验 gen==streamGen 才生效。
     */
    @Volatile
    private var streamGen = 0L

    /** 重连上限（fix：mux error 无限重连死循环）：达到后置 Offline 停止自动重连。 */
    private val maxReconnectAttempts = 6

    // ---- $events 审批/追问流（S3.5 §14.1/§14.7：全局层，放在会话之外，切走会话不丢）----
    private var interactionsClient: InteractionsClient? = null
    private var interactionsRetry: Job? = null
    private var interactionsAttempts = 0

    /** WS 帧通道（fix：改 UNLIMITED，DROP_OLDEST 会丢 snapshot/提交帧；串扰由代际守卫兜底）。 */
    private val frames = Channel<StreamFrame>(capacity = Channel.UNLIMITED)

    /** 带代际的 WS 帧：collect 侧校验 gen 后才折叠，旧流迟到帧直接丢弃。 */
    private class StreamFrame(val gen: Long, val json: JsonObject)

    // ---- 帧闸门（§5.1 发布分级）----
    private var frameFlushScheduled = false

    private fun flushNow() {
        val r = reducer ?: return
        val base = r.items()
        val outs = r.outgoings()
        // §8.2：乐观项映射为 User 项（key = 乐观 id），排在 reducer items 之后；
        // sendState 驱动气泡下方状态行（S2 接线：发送中/排队中/未送达·点按重试）；
        // follow 确认（同文本 user/message）后乐观项移除，由 items 里的 u<seq> 接管
        chatItems.value = if (outs.isEmpty()) base else base.mutate { it.addAll(outs.map { om ->
            ChatItem.User(
                key = om.id,
                text = om.text,
                sendState = when (om.state) {
                    OutgoingState.Sending -> SendState.Sending
                    OutgoingState.Sent -> SendState.Sent
                    OutgoingState.Failed -> SendState.Failed
                },
            )
        }) }
        chatTail.value = r.tailState()
        chatMeta.value = r.meta()
        chatUsage.value = r.usageView()
        chatStats.value = r.stats() // StatsDock 契约：publish 处从 reducer 同步（fix-dock 访问器）
        queuedCount.value = r.queuedCount()
        olderAvailable.value = r.olderAvailable()
    }

    /**
     * Frame 级发布：挂起到下一渲染帧再 flush（熄屏时 withFrameNanos 自然挂起，省电）。
     * fix（Critical）：viewModelScope(Dispatchers.Main) 上下文没有 MonotonicFrameClock，
     * withFrameNanos 会抛 IllegalStateException 且 frameFlushScheduled 永不复位（闸卡死）；
     * 换到 AndroidUiDispatcher.CurrentThread（自带 frame clock）上等帧，
     * flag 在 finally 复位，异常也不会卡死发布闸。
     */
    private fun scheduleFrameFlush() {
        if (frameFlushScheduled) return
        frameFlushScheduled = true
        viewModelScope.launch(Dispatchers.Main) {
            try {
                withContext(AndroidUiDispatcher.CurrentThread) {
                    androidx.compose.runtime.withFrameNanos { }
                }
                flushNow()
            } finally {
                frameFlushScheduled = false
            }
        }
    }

    private fun publish(r: ApplyResult) {
        if (!r.changed) return
        if (r.publication == Publication.Immediate) {
            frameFlushScheduled = false // Immediate 取消待发帧闸（状态已最新）
            flushNow()
        } else {
            scheduleFrameFlush()
        }
    }

    init {
        val token = prefs.getString(K_TOKEN, null)
        // 恢复进程死亡前的屏幕状态（§8.3 SavedStateHandle）
        (savedState.get<String>("screen_chat_id"))?.let { sid ->
            savedState.get<Boolean>("screen_is_chat")?.takeIf { it }?.let {
                screen.value = Screen.Chat(sid)
            }
        }
        // 冷启动先渲染本地缓存（§5.7），网络对账随后覆盖
        loadLocalCache()
        loadGlmKey()
        if (!token.isNullOrBlank()) {
            val savedBase = prefs.getString(K_BASE, null)
            if (!savedBase.isNullOrBlank()) {
                gateway = DshGateway(savedBase, token)
                paired.value = true
                restoreScreenAfterCache()
                refreshSessions()
                startInteractions() // S3.5：审批/追问流与会话 follow 是两条独立流（§14.1）
                startWorkspaceFollow() // A3：workspace 分组流（第三条独立轻量流）
            }
        }
    }

    /**
     * 主页=最近会话（结构重构）：SavedState 恢复 > 本地缓存的最近普通会话（立即打开，
     * 不等网络、不闪白屏）；缓存里没有 → [booting] 保持，等 refreshSessions 网络对账
     * 后由 [resolveBootOpen] 兜底（最近会话或 newChat）。
     */
    private fun restoreScreenAfterCache() {
        if (screen.value is Screen.Chat) {
            val sid = (screen.value as Screen.Chat).sessionId
            booting.value = false
            openChat(sid, fromRestore = true)
            return
        }
        pickRecentNormal(sessions.value)?.let { sid ->
            booting.value = false
            openChat(sid)
        }
    }

    /**
     * 主页候选：updatedAt 最大且 origin!=subagent 且非 blank 且未归档的普通会话
     * （列表已按 updatedAt 降序，取第一个即最近）；一个都没有返回 null。
     * 审查修复 A2/Minor7：补归档过滤（缓存路径 archivedSessionIds 为空不生效）。
     */
    private fun pickRecentNormal(list: List<SessionSummary>): String? {
        val archived = archivedSessionIds.value
        return list.firstOrNull {
            it.origin != "subagent" && !it.blank && it.sessionId !in archived
        }?.sessionId
    }

    /**
     * 冷启动/新配对后的自动打开（主页=最近会话）：
     * 有普通会话 → 打开 updatedAt 最大者；一个都没有 → [newChat] 创建/复用 blank。
     * 幂等：booting 翻 false 后不再触发；openChat/newChat 写 screen 必须回主线程。
     * 审查修复 A3：booting 保持 true 直到 openChat 真正落地（screen 已变 Chat）——
     * newChat 走网络，期间维持 booting 免得闪"打开失败"错误页；失败才翻 false。
     */
    private fun resolveBootOpen() {
        if (!booting.value) return
        if (screen.value is Screen.Chat || screen.value is Screen.Subagent) {
            booting.value = false
            return
        }
        val recent = pickRecentNormal(sessions.value)
        if (recent != null) {
            viewModelScope.launch(Dispatchers.Main) {
                openChat(recent) // 同步置 screen=Chat
                booting.value = false
            }
        } else {
            // 无普通会话：newChat 期间保持 booting=true（错误页只在 onFailure 后出现）
            viewModelScope.launch(Dispatchers.Main) { newChat(fromBoot = true) }
        }
    }

    /** 冷启动失败态（网关不可达且无本地可开会话）的重试：重拉 session/list 走自动打开。 */
    fun retryBoot() {
        booting.value = true
        sessionsError.value = null
        refreshSessions()
    }

    // ---- 本地缓存（DataStore 换成文件版先行，几百 KB 级别）----
    @kotlinx.serialization.Serializable
    private data class CacheShape(
        val lastSessionId: String? = null,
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

    private fun loadLocalCache() {
        runCatching {
            val f = getApplication<Application>().getFileStreamPath(CACHE_FILE)
            if (f.exists()) {
                val c = json.decodeFromString(CacheShape.serializer(), f.readText())
                sessions.value = c.sessions.map {
                    SessionSummary(
                        it.sessionId, it.title, it.updatedAt, it.running, it.blank, null, it.model,
                        origin = it.origin, parentSessionId = it.parentSessionId,
                    )
                }
            }
        }
    }

    private fun saveLocalCache(lastSessionId: String?) {
        runCatching {
            val c = CacheShape(
                lastSessionId = lastSessionId,
                sessions = sessions.value.map {
                    CachedSession(
                        it.sessionId, it.title, it.updatedAt, it.running, it.model,
                        origin = it.origin, blank = it.blank, parentSessionId = it.parentSessionId,
                    )
                },
            )
            getApplication<Application>().openFileOutput(CACHE_FILE, Context.MODE_PRIVATE)
                .use { it.write(json.encodeToString(CacheShape.serializer(), c).toByteArray()) }
        }
    }

    private fun lastSessionIdCached(): String? = sessions.value.firstOrNull()?.sessionId

    /** 配对并持久化；成功后进入主页（自动打开最近会话，无普通会话则 newChat 兜底）。 */
    fun pair(url: String, token: String, onDone: (PairResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val trimmedUrl = url.trim()
            if (trimmedUrl.isEmpty()) {
                withContext(Dispatchers.Main) { onDone(PairResult(false, "请填写 DSH 地址（示例：http://127.0.0.1:3080/?t=…）")) }
                return@launch
            }
            val g = DshGateway(trimmedUrl, "")
            val res = g.pair(token.trim())
            if (res.ok) {
                prefs.edit().putString(K_BASE, g.baseUrl).putString(K_TOKEN, g.dgToken).apply()
                gateway = g
                withContext(Dispatchers.Main) { paired.value = true } // 主页由 resolveBootOpen 自动打开
                refreshSessions()
                startInteractions() // 新网关 → 重开 $events 流（旧 clientId 作废）
                startWorkspaceFollow() // 新网关 → 重开 workspace 分组流
            }
            // fix：onDone 回调是 UI 交互（切屏/提示），收敛主线程
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun forgetPairing() {
        prefs.edit().remove(K_TOKEN).apply()
        gateway = null
        paired.value = false
        booting.value = true // 下次配对后重新走自动打开
        permissionsLoaded = false
        permissionOptions.value = null
        // 审查修复 A1：SavedState 的会话恢复标志只在配对失效时清（closeChat 不再清）
        savedState.set("screen_is_chat", false)
        savedState.set("screen_chat_id", null)
        closeInteractions()
        InteractionCenter.clearAll() // fix：解除配对时全局待交互队列一并清空
        closeWorkspaceFollow() // 分组流一并关闭，状态回退降级空态
        closeSubagentState()
        closeChat()
        screen.value = Screen.Pair
    }

    fun refreshSessions() {
        val g = gateway ?: return
        viewModelScope.launch(Dispatchers.IO) {
            sessionsLoading.value = true
            runCatching {
                val result = g.rpc("session/list", buildJsonObject { putJsonObject("_request") { } })
                val rawItems = (result["value"].obj()?.get("items") as? kotlinx.serialization.json.JsonArray)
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
                if (gateway !== g) null else list to permBySession
            }.onSuccess { pair ->
                if (pair == null) return@onSuccess
                val (list, permBySession) = pair
                // A10：跟踪非当前会话 running→stopped（绿点"已完成"，打开即清除）
                val prevRunning = sessions.value.filter { it.running }.map { it.sessionId }.toSet()
                val nowRunning = list.filter { it.running }.map { it.sessionId }.toSet()
                val finished = prevRunning - nowRunning
                val currentOpen = (screen.value as? Screen.Chat)?.sessionId
                if (finished.isNotEmpty()) {
                    completedUnread.value = (completedUnread.value + finished) - setOfNotNull(currentOpen)
                }
                sessions.value = list
                sessionsError.value = null
                permissionCurrent.value = currentOpen?.let { permBySession[it] }
                saveLocalCache(currentOpen)
                updateSubagentChip() // C1：chip 统计跟随 session/list 刷新
                resolveBootOpen() // 主页=最近会话（冷启动/新配对自动打开；幂等）
            }.onFailure { e ->
                sessionsError.value = classify(e).userMessage
                // 冷启动自动打开失败且尚无当前会话 → 结束 booting（主页显示极简失败态 + 重试）
                if (booting.value && screen.value !is Screen.Chat) booting.value = false
            }
            sessionsLoading.value = false
        }
    }

    fun openChat(sessionId: String, fromRestore: Boolean = false) {
        screen.value = Screen.Chat(sessionId)
        savedState.set("screen_is_chat", true)
        savedState.set("screen_chat_id", sessionId)
        completedUnread.value = completedUnread.value - sessionId // A10：打开即清"已完成"绿点
        updateSubagentChip() // C1：chip 统计切换会话即刷新
        connect(sessionId)
        if (glmKey.value.isNotBlank()) refreshGlm() // 有 key → 换会话后台刷新 GLM 额度（dock 展示）
        if (!fromRestore) refreshSessions()
    }

    /**
     * 新会话（A9 blank 复用，对标 ISessions.create sessionId? 语义）：
     * 列表里有"未隐藏的那条" blank（即当前选中的占位）→ 带其 sessionId 复用；
     * 没有 → 不带 sessionId 新建（现状参数保持）。服务端可能返回不同 id
     * （blank 不可复用改新建），以回值为准打开。
     */
    /** newChat 在途去重（审查修复 A3：retryBoot 与在途创建并发会重复建会话） */
    private var newChatInFlight = false

    fun newChat(fromBoot: Boolean = false) {
        val g = gateway ?: return
        if (newChatInFlight) return // 在途去重
        newChatInFlight = true
        val current = (screen.value as? Screen.Chat)?.sessionId
        // A9：优先复用当前选中 blank；审查修复（S17）：冷启动（无当前会话）放宽为
        // "任意可见 blank"取最近一条——服务端 blank 本就可复用，避免每次冷启动都累积占位会话
        val reuseSid = pickReusableBlank(sessions.value, current)
            ?: sessions.value.firstOrNull {
                it.blank && it.origin != "subagent" && it.sessionId !in archivedSessionIds.value
            }?.sessionId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val result = g.rpc("session/create", buildJsonObject {
                    putJsonObject("request") {
                        if (reuseSid != null) put("sessionId", reuseSid)
                    }
                })
                result["value"].obj()?.get("sessionId")?.toString()?.trim('"')
            }.onSuccess { sid ->
                newChatInFlight = false
                if (!sid.isNullOrBlank()) withContext(Dispatchers.Main) {
                    openChat(sid)
                    booting.value = false // 审查修复 A3：落地方结束 booting
                }
            }.onFailure { e ->
                newChatInFlight = false
                sessionsError.value = classify(e).userMessage
                if (fromBoot && booting.value && screen.value !is Screen.Chat) {
                    withContext(Dispatchers.Main) { booting.value = false } // 失败才显错误页
                }
            }
        }
    }

    // ---- 连接与重连（§8.1 状态机 / §8.3 对账）----

    private fun connect(sessionId: String) {
        val g = gateway ?: return
        closeChat()
        intentionalClose = false
        attempts = 0
        connState.value = ConnState.Connecting
        openStream(g, sessionId)
    }

    /**
     * 打开一条 session/follow 流（fix：代际守卫）：
     *  - openStream 同步自增 streamGen，装配协程保存为 setupJob；
     *  - 赋值 reducer/ws 前校验当前代际未被关闭/取代，过期装配直接放弃；
     *  - onFrame/onEnd 闭包捕获自己的 gen，迟到帧/迟到 onClosed 按代际丢弃
     *    （修复：抽屉点当前会话重开时，旧 ws 迟到 onClosed 杀死新流的竞态）。
     */
    private fun openStream(g: DshGateway, sessionId: String) {
        val gen = ++streamGen
        setupJob = viewModelScope.launch(Dispatchers.Main) {
            chatError.value = null
            val r = SessionReducer(sessionId)
            // §8.3：重连换新实例时搬运未确认乐观项（Sending/Sent/Failed 都保留，等事件对账）；
            // 首次连接无前实例，跳过
            reducer?.let { prev -> r.restoreOutgoings(prev.outgoings()) }
            if (gen != streamGen || intentionalClose) return@launch // 装配期间已被关闭/换代 → 放弃
            reducer = r
            olderState.value = OlderState.Idle // 分页状态以新 follow 的 snapshot 为准
            flushNow()
            val stream = g.openStream(
                endpoint = "session/follow",
                args = buildJsonObject {
                    putJsonObject("request") {
                        putJsonObject("address") { put("kind", "session"); put("sessionId", sessionId) }
                        put("assistantStream", true)
                        put("maxMessages", 100)
                    }
                },
                onFrame = { el ->
                    (el as? JsonObject)?.let { frames.trySend(StreamFrame(gen, it)) }
                },
                onEnd = { err ->
                    viewModelScope.launch(Dispatchers.Main) { handleStreamEnd(gen, err, sessionId) }
                },
            )
            if (gen != streamGen || intentionalClose) { // 开流期间已被关闭/换代 → 立即收掉
                g.closeStream(stream)
                return@launch
            }
            ws = stream
            // 收敛到主线程处理，保证 reducer 单线程；帧带代际，旧流迟到帧丢弃
            collectJob = viewModelScope.launch(Dispatchers.Main) {
                for (f in frames) {
                    if (f.gen != streamGen) continue
                    val cur = reducer ?: continue
                    if (cur.sessionId != sessionId) continue
                    publish(runCatching { cur.applyFrame(f.json) }
                        .onFailure { e -> chatError.value = AppError(ErrKind.Protocol, "帧解析失败：${e.message}") }
                        .getOrDefault(ApplyResult.NONE))
                    if (connState.value == ConnState.Connecting) {
                        connState.value = ConnState.Live
                        attempts = 0
                    }
                }
            }
        }
    }

    /**
     * 流结束处理（fix：不再无限重连）：
     *  - 代际/screen/intentionalClose 三重校验，旧流迟到回调一律丢弃；
     *  - err==null：服务器 end 帧（正常收尾）→ 置 Offline + 提示，不自动重连；
     *  - err 带 "gateway/" 前缀 code：Unauthorized → 报"请重新配对"，Protocol → 只报错，均不重连；
     *  - 其余错误 → 指数退避重连，累计 6 次仍失败 → 置 Offline。
     */
    private fun handleStreamEnd(gen: Long, err: String?, sessionId: String) {
        // C2：子智能体只读视图期间父会话 follow 流仍在 —— 视图parentId==会话id 也算"在线"
        val inSubagentView = (screen.value as? Screen.Subagent)?.parentId == sessionId
        if (gen != streamGen || intentionalClose ||
            (screen.value != Screen.Chat(sessionId) && !inSubagentView)
        ) return
        if (err == null) {
            // 服务器 end 帧 / 正常收尾：不自动重连
            connState.value = ConnState.Offline
            chatNotice.value = "会话流已结束，请重新进入会话"
            return
        }
        val e = classify(Exception(err))
        when (e.kind) {
            // 协议级/鉴权级错误重连也无用：Unauthorized 报"请重新配对"
            ErrKind.Unauthorized, ErrKind.Protocol -> {
                connState.value = ConnState.Offline
                chatError.value = e
                return
            }
            else -> { }
        }
        // 重连上限：超过 6 次置 Offline，停止自动重连
        if (attempts >= maxReconnectAttempts) {
            connState.value = ConnState.Offline
            chatNotice.value = "重连失败已达上限，请检查网络后重新进入会话"
            return
        }
        // 网络断开 / 服务端异常 → 指数退避重连（0.5s → 10s + 抖动）
        connState.value = ConnState.Reconnecting
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl attempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            attempts++
            val stillThere = screen.value == Screen.Chat(sessionId) ||
                (screen.value as? Screen.Subagent)?.parentId == sessionId
            if (gen == streamGen && stillThere && !intentionalClose) {
                val g = gateway ?: return@launch
                closeChatInternal()
                openStream(g, sessionId) // 重连后重新 follow：snapshot 全量重置（reducer 已换新实例）
            }
        }
    }

    /** 关闭当前流（不发 end 处理）：取消装配协程、关 ws（发 cancel）、停 collect、排干帧通道。 */
    private fun closeChatInternal() {
        setupJob?.cancel()
        setupJob = null
        gateway?.closeStream(ws) // fix：cancel 帧带 streamId
        ws = null
        collectJob?.cancel()
        collectJob = null
        while (frames.tryReceive().isSuccess) { /* 排干积压 */ }
    }

    fun closeChat() {
        intentionalClose = true
        reconnectJob?.cancel()
        reconnectJob = null
        connState.value = ConnState.Idle
        closeChatInternal()
        reducer = null
        chatItems.value = persistentListOf()
        chatTail.value = null
        chatMeta.value = ChatMeta()
        chatUsage.value = UsageView()
        chatStats.value = null
        queuedCount.value = 0
        olderState.value = OlderState.Idle
        olderAvailable.value = false
        // 审查修复 A1：这里不再清 screen_is_chat —— openChat 先写标志再 connect→closeChat，
        // 原地清理会把刚写的恢复标志自我覆写，进程死亡恢复永不生效。
        // 标志只在 forgetPairing（配对失效）时清。
    }

    // ---- GLM 额度（GlmClient 契约：quota/parseGlmQuota 由并行代理交付）----

    /** GLM key 持久化文件（filesDir 下，与 session-cache.json 同目录）。 */
    private val glmKeyFile = "glm-key.json"

    /** 启动时读回持久化的 GLM key（filesDir/glm-key.json，session-cache.json 旁）。 */
    private fun loadGlmKey() {
        runCatching {
            val f = getApplication<Application>().getFileStreamPath(glmKeyFile)
            if (f.exists()) {
                val o = json.decodeFromString(JsonObject.serializer(), f.readText())
                glmKey.value = o.str("glmKey").orEmpty()
            }
        }
    }

    /** 保存 GLM key（持久化 + 清旧额度；非空立即后台刷新）。 */
    fun setGlmKey(key: String) {
        val k = key.trim()
        val changed = k != glmKey.value
        glmKey.value = k
        if (changed) {
            // 审查修复 Minor8：文件 IO 挪 IO 线程；key 未变不重写
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val body = buildJsonObject { put("glmKey", k) }
                    getApplication<Application>().openFileOutput(glmKeyFile, Context.MODE_PRIVATE)
                        .use { it.write(json.encodeToString(JsonObject.serializer(), body).toByteArray()) }
                }
            }
        }
        if (k.isNotEmpty()) refreshGlm(force = true) else {
            glmJob?.cancel()
            glmQuota.value = null
            glmLoading.value = false
        }
    }

    /** GLM 额度刷新（IO；审查修复 Minor9：单 Job 去重 + 30s 节流；失败保留旧值静默降级）。 */
    fun refreshGlm(force: Boolean = false) {
        val key = glmKey.value
        if (key.isBlank()) {
            glmJob?.cancel()
            glmQuota.value = null
            glmLoading.value = false
            return
        }
        if (glmJob?.isActive == true && !force) return // 在途去重
        val now = System.currentTimeMillis()
        if (!force && now - lastGlmFetchAt < 30_000L) return // 节流：30s 内不重复拉
        glmJob?.cancel()
        glmLoading.value = true
        glmJob = viewModelScope.launch(Dispatchers.IO) {
            val view = runCatching { parseGlmQuota(glmClient.quota(key) ?: return@runCatching null) }.getOrNull()
            lastGlmFetchAt = System.currentTimeMillis()
            withContext(Dispatchers.Main) {
                if (view != null) glmQuota.value = view // 失败保留旧值（网络抖动不打成"GLM —"）
                glmLoading.value = false
            }
        }
    }

    // ---- 权限预设（对标原生 permission-presets）----

    /**
     * 权限目录加载（permissionPresets/catalog，空 args）：打开抽屉时触发，一次即可，
     * 失败静默（错误文案进 [permissionError] 由 Sheet 渲染，不弹全局 snackbar）。
     */
    fun loadPermissions(force: Boolean = false) {
        if (permissionsLoaded && !force) return
        val g = gateway ?: return
        permissionsLoaded = true
        permissionLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { g.rpc("permissionPresets/catalog", buildJsonObject { }) }
                .onSuccess { res ->
                    val options = res["value"].obj()?.let(::parsePermissionCatalog).orEmpty()
                    withContext(Dispatchers.Main) {
                        permissionOptions.value = options
                        permissionLoading.value = false
                    }
                }
                .onFailure {
                    withContext(Dispatchers.Main) {
                        permissionLoading.value = false
                        permissionsLoaded = false // 审查修复 Minor10：失败回滚，允许重试
                        permissionError.value = "权限目录加载失败"
                    }
                }
        }
    }

    /**
     * 选择权限模式：/permission 命令分流执行（executeCommand，agentId=当前会话）；
     * current 乐观回显，session/list 刷新后以投影 permissions.currentValue 为准。
     */
    fun selectPermission(value: String) {
        if (value.isBlank()) return
        permissionCurrent.value = value
        executeCommand("/permission $value")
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
        val g = gateway ?: return
        wsRetry?.cancel()
        wsRetry = null
        wsAttempts = 0
        openWorkspaceFollow(g)
    }

    private fun openWorkspaceFollow(g: DshGateway) {
        gateway?.closeStream(wsStream) // 开新流前先关旧流（防双活 WS 泄漏）
        val gen = ++wsGen
        workspaceLive.value = false // 新代际先回降级态，等 baseline 再标 live
        val stream = g.openStream(
            endpoint = "workspace/follow",
            args = buildJsonObject { }, // follow 无参数（REMOTE 端 args:{}）
            onFrame = { el ->
                (el as? JsonObject)?.let { o ->
                    viewModelScope.launch(Dispatchers.Main) { if (gen == wsGen) applyWorkspaceFrame(o) }
                }
            },
            onEnd = { err ->
                viewModelScope.launch(Dispatchers.Main) {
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
        viewModelScope.launch(Dispatchers.Main) {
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
    private fun scheduleWorkspaceRetry(g: DshGateway) {
        if (gateway !== g || wsRetry?.isActive == true) return
        wsRetry = viewModelScope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl wsAttempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            wsAttempts++
            if (gateway === g) openWorkspaceFollow(g)
        }
    }

    private fun closeWorkspaceFollow() {
        wsRetry?.cancel()
        wsRetry = null
        wsGen++ // 旧流迟到帧按代际丢弃
        gateway?.closeStream(wsStream)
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
        val g = gateway ?: return
        val q = query.trim()
        if (q.isEmpty()) {
            searchSeq++
            lastSearchQuery = null
            searchState.value = null
            return
        }
        lastSearchQuery = q
        val current = (screen.value as? Screen.Chat)?.sessionId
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
        searchJob = viewModelScope.launch(Dispatchers.IO) {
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
                if (mySeq != searchSeq) return@withContext // 已有更新的搜索，过期响应丢弃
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

    // ---- 会话管理（A6，对标 session-actions/：置顶/重命名/归档/复制）----

    /** 置顶/取消置顶：workspace/(un)pinSession {sessionId} → 回值 pinnedSessionIds 直接采用。 */
    fun setPinned(sessionId: String, pinned: Boolean) {
        val g = gateway ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(if (pinned) "workspace/pinSession" else "workspace/unpinSession",
                    buildJsonObject { putJsonObject("request") { put("sessionId", sessionId) } })
            }.onSuccess { res ->
                val ids = res["value"].obj()?.strSet("pinnedSessionIds")
                if (ids != null) pinnedSessionIds.value = ids
            }.onFailure { e ->
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    /** 归档/取消归档：workspace/(un)archiveSession {sessionId} → 回值 archivedSessionIds 采用。 */
    fun setArchived(sessionId: String, archived: Boolean) {
        val g = gateway ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(if (archived) "workspace/archiveSession" else "workspace/unarchiveSession",
                    buildJsonObject { putJsonObject("request") { put("sessionId", sessionId) } })
            }.onSuccess { res ->
                val ids = res["value"].obj()?.strSet("archivedSessionIds")
                if (ids != null) archivedSessionIds.value = ids
                // A11：搜索命中归档行给"取消归档"入口 —— 归档集变化后重跑最近搜索刷新结果
                lastSearchQuery?.let { withContext(Dispatchers.Main) { search(it) } }
            }.onFailure { e ->
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    /** 重命名（session/rename {sessionId,title}）：成功后刷新列表取回投影 title。 */
    fun renameSession(sessionId: String, title: String) {
        val g = gateway ?: return
        val t = title.trim()
        if (t.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc("session/rename", buildJsonObject {
                    putJsonObject("request") { put("sessionId", sessionId); put("title", t) }
                })
            }.onSuccess {
                refreshSessions()
            }.onFailure { e ->
                sessionsError.value = classify(e).userMessage
            }
        }
    }

    // ---- C1 子智能体 chip + 弹层 + 只读视图 ----

    private fun updateSubagentChip() {
        val sid = (screen.value as? Screen.Chat)?.sessionId
        subagentChip.value = sid?.let { subagentChipOf(sessions.value, it) }
    }

    private var sheetJob: Job? = null

    /** 打开子智能体弹层：session/projections {sessionId} → subagentCatalog（external 跳过）。 */
    fun openSubagentSheet() {
        val g = gateway ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        sheetJob?.cancel()
        subagentSheet.value = SubagentSheetUi(sid, emptyList(), loading = true)
        sheetJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc("session/projections", buildJsonObject {
                    putJsonObject("request") { put("sessionId", sid) }
                })
            }.onSuccess { res ->
                withContext(Dispatchers.Main) {
                    if ((screen.value as? Screen.Chat)?.sessionId != sid) return@withContext
                    val v = res["value"].obj()
                    val values = v?.get("values").obj()
                    val catalog = (values?.get("subagentCatalog") as? JsonArray).orEmpty()
                        .filterIsInstance<JsonObject>()
                    val rows = catalog
                        .filter { it.str("mode") != "external" } // external 跳过（catalog.ts）
                        .map { e ->
                            val childId = e.str("id").orEmpty()
                            SubagentEntryUi(
                                sessionId = childId,
                                label = e.str("label"),
                                name = e.str("name"),
                                mode = e.str("mode"),
                                createdAt = e.long("createdAt"),
                                running = sessions.value
                                    .firstOrNull { it.sessionId == childId }?.running == true,
                            )
                        }
                    subagentSheet.value = SubagentSheetUi(
                        parentSessionId = sid,
                        entries = rows,
                        loading = false,
                        migrationRequired = v?.str("kind") == "migration-required",
                    )
                }
            }.onFailure {
                withContext(Dispatchers.Main) {
                    if ((screen.value as? Screen.Chat)?.sessionId == sid) {
                        subagentSheet.value = SubagentSheetUi(sid, emptyList(), loading = false, failed = true)
                    }
                }
            }
        }
    }

    fun closeSubagentSheet() {
        sheetJob?.cancel()
        sheetJob = null
        subagentSheet.value = null
    }

    private var subViewJob: Job? = null

    /**
     * 打开子智能体只读视图（C1/C2）：切 Screen.Subagent（父会话 follow 流保持打开，
     * 返回不丢状态），用 session/page 拉子会话最近 200 条历史，
     * records 走独立 SessionRenderer 实例（SessionReducer(childId).addOlder）解析——
     * 不改 SessionReducer.kt 本身。
     */
    fun openSubagentView(parentId: String, childId: String) {
        val lineage = subagentLineage(parentId, childId) // 先取 lineage（close 后 sheet 置空）
        closeSubagentSheet()
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi(title = lineage, loading = true)
        screen.value = Screen.Subagent(parentId, childId)
        loadSubagentHistory(parentId, childId)
    }

    /** 标题 lineage（C4 只做一级）：父title › 子label（label ?: name ?: id 短前缀）。 */
    private fun subagentLineage(parentId: String, childId: String): String {
        val parent = sessions.value.firstOrNull { it.sessionId == parentId }
        val parentTitle = parent?.let { cloud.chii.dshmobile.domain.displayTitle(it) } ?: parentId.take(8)
        val child = subagentSheet.value?.entries?.firstOrNull { it.sessionId == childId }
        val childLabel = child?.label ?: child?.name ?: childId.take(8)
        return "$parentTitle › $childLabel"
    }

    private fun loadSubagentHistory(parentId: String, childId: String) {
        val g = gateway ?: return
        subViewJob?.cancel()
        subViewJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc("session/page", buildJsonObject {
                    putJsonObject("request") {
                        putJsonObject("address") { put("kind", "session"); put("sessionId", childId) }
                        put("maxMessages", 200)
                    }
                })
            }.onSuccess { res ->
                withContext(Dispatchers.Main) {
                    if (screen.value != Screen.Subagent(parentId, childId)) return@withContext // 已切走
                    // 独立 reducer 实例解析（addOlder 为公开路径；applySnapshot 私有不碰）
                    val r = SessionReducer(childId)
                    val v = res["value"].obj()
                    val records = v?.get("records") as? JsonArray
                    if (records != null) r.addOlder(records, v?.bool("hasMore") ?: false)
                    subagentViewItems.value = r.items()
                    subagentView.value = subagentView.value.copy(loading = false, error = null)
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    if (screen.value != Screen.Subagent(parentId, childId)) return@withContext
                    subagentView.value = subagentView.value.copy(loading = false, error = classify(e).userMessage)
                }
            }
        }
    }

    /** 返回父会话（不重连：父 follow 流一直在，ChatScreen 状态原样恢复）。 */
    fun closeSubagentView() {
        subViewJob?.cancel()
        subViewJob = null
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi()
        val parent = (screen.value as? Screen.Subagent)?.parentId ?: return
        // 父流若在只读期间已死（Offline/Idle）→ 走完整重连恢复；否则直接切屏
        if (connState.value == ConnState.Offline || connState.value == ConnState.Idle) {
            connect(parent)
        }
        screen.value = Screen.Chat(parent)
        updateSubagentChip()
    }

    /** 解除配对/关闭时清空子智能体相关状态。 */
    private fun closeSubagentState() {
        sheetJob?.cancel(); sheetJob = null
        subViewJob?.cancel(); subViewJob = null
        subagentChip.value = null
        subagentSheet.value = null
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi()
        clearSearch()
    }

    // ---- $events 审批/追问流（S3.5 §14.1/§14.7）----

    /**
     * 打开（或重开）$events 流；断线由本方法内的退避循环重开（PLAN-05：断线由调用方重开）。
     * 与 session/follow 相互独立：切会话/重连 follow 不影响本流。
     */
    fun startInteractions() {
        val g = gateway ?: return
        interactionsRetry?.cancel()
        interactionsRetry = null
        interactionsAttempts = 0
        openInteractions(g)
    }

    /**
     * A7 归属启发式（集成修正）：waterfall payload 无 sessionId（agentId ≠ 会话 id）。
     * ① request.callId 命中当前打开会话运行中的工具行 → 归该会话；
     * ② 恰有一个运行中的顶层会话 → 归它；
     * ③ 否则 null —— 行徽标不显示（宁可缺省不误标）。
     */
    private fun resolveInteractionSession(request: JsonObject?): String? {
        val callId = request?.str("callId")
        if (callId != null) {
            val reducer = this.reducer ?: return null
            val runningCall = reducer.items().any {
                it is ChatItem.ToolResult && it.callId == callId && it.status == cloud.chii.dshmobile.model.ToolStatus.Running
            }
            if (runningCall) return reducer.sessionId
        }
        val running = sessions.value.filter { it.running && it.origin != "subagent" }
        return if (running.size == 1) running[0].sessionId else null
    }

    private fun openInteractions(g: DshGateway) {
        // fix：开新流前先关旧流（cancel+close），防双活 client 泄漏旧 WS
        interactionsClient?.close()
        val client = InteractionsClient(g)
        interactionsClient = client
        client.open(
            onWaterfall = { event, eventId, agentId, request ->
                // OkHttp 线程 → 收敛主线程；只收审批/追问两种（§14.7：先挂起，不折叠进消息流）
                if (event == "approval/request" || event == "user-questions/request") {
                    viewModelScope.launch(Dispatchers.Main) {
                        // A7：waterfall 不带 sessionId（对标 dsh-user-approval ApprovalRequestEvent=
                        // {agent,toolName,callId,…}，agentId 是 Agent 身份不是会话 id）——
                        // 归属用启发式：callId 命中打开会话的运行中工具行 → 该会话；
                        // 否则恰有一个运行中的顶层会话 → 归它；再不行 null（行徽标不显示，不误标）。
                        InteractionCenter.upsert(
                            PendingInteraction(eventId, event, agentId, request, sessionId = resolveInteractionSession(request)),
                        )
                    }
                }
            },
            onCancel = { eventId ->
                viewModelScope.launch(Dispatchers.Main) { InteractionCenter.settle(eventId) }
            },
            onEnd = { _ ->
                viewModelScope.launch(Dispatchers.Main) { scheduleInteractionsRetry(g) }
            },
        )
    }

    /** 指数退避重开（0.5s → 10s + 抖动，口径同 follow 重连 §8.1）；换网关（重新配对）后不再重开。 */
    private fun scheduleInteractionsRetry(g: DshGateway) {
        if (gateway !== g || interactionsRetry?.isActive == true) return
        interactionsRetry = viewModelScope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl interactionsAttempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            interactionsAttempts++
            if (gateway === g) openInteractions(g)
        }
    }

    private fun closeInteractions() {
        interactionsRetry?.cancel()
        interactionsRetry = null
        interactionsClient?.close()
        interactionsClient = null
        interactionBusy.value = emptySet()
        // 注意：InteractionCenter.pending 不清空（§14.7 全局队列；重开流后按 eventId 去重）
    }

    /** 审批应答（§14.1）：outcome value = "allowed-once" | "rejected"；成功后 settle。 */
    fun answerApproval(eventId: String, allowed: Boolean) {
        answerInteraction(eventId, JsonPrimitive(if (allowed) "allowed-once" else "rejected"))
    }

    /** 追问应答（§14.2）：outcome value = {"answers":[…]}（QuestionCard 组包）。 */
    fun answerQuestions(eventId: String, answersJson: JsonObject) {
        answerInteraction(eventId, answersJson)
    }

    /** 追问卡「取消」：rejected 式应答释放 Host 端 waterfall（挂在原地会让 agent 永久等待）。 */
    fun cancelQuestions(eventId: String) {
        answerInteraction(eventId, null, rejectedMessage = "用户取消了本次追问")
    }

    /** 应答公共路径：乐观置 busy（提交中整卡禁用）→ rpc → 成功 settle / 失败回滚可重试。 */
    private fun answerInteraction(eventId: String, value: JsonElement?, rejectedMessage: String? = null) {
        val client = interactionsClient ?: run {
            chatError.value = AppError(ErrKind.Server, "交互通道未就绪，请稍后重试")
            return
        }
        viewModelScope.launch(Dispatchers.Main) {
            interactionBusy.value = interactionBusy.value + eventId
            val ok = withContext(Dispatchers.IO) {
                if (value != null) client.result(eventId, value)
                else client.reject(eventId, rejectedMessage ?: "cancelled")
            }
            interactionBusy.value = interactionBusy.value - eventId
            if (ok) InteractionCenter.settle(eventId)
            else chatError.value = AppError(ErrKind.Server, "提交失败，请重试") // 失败回滚：卡片保留可再点（§14.1）
        }
    }

    // ---- 发送（含斜杠命令分流）----

    /**
     * 发送入口（S2/S3.6）：带图片时图片内联前插（PLAN-05），斜杠分流仅在纯文本时生效。
     * [images] 由 ChatScreen 的附件 rail 传入；发送受理后 rail 由调用方清空。
     */
    fun send(text: String, images: List<PendingImage> = emptyList()) {
        if (images.isEmpty() && text.startsWith("/")) {
            executeCommand(text)
            return
        }
        prompt(text, images = images)
    }

    /** 斜杠命令：commands/execute（admission miss → 降级为普通 prompt）。 */
    private fun executeCommand(line: String) {
        val g = gateway ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val res = g.rpc(
                    "commands/execute",
                    buildJsonObject {
                        put("agentId", sid)
                        put("line", line)
                        put("submittedAttachments", buildJsonArray { })
                    },
                )
                val v = res["value"]
                if (v == null || v is kotlinx.serialization.json.JsonNull) {
                    prompt(line) // 未知/畸形命令 → 当普通消息
                    return@launch
                }
                val r = v.obj()?.get("result").obj()
                when (r?.str("kind")) {
                    "error" -> withContext(Dispatchers.Main) {
                        chatError.value = AppError(ErrKind.Server, r.str("text") ?: "命令执行失败")
                    }
                    else -> {
                        val notice = r?.str("text")
                        withContext(Dispatchers.Main) {
                            chatNotice.value = notice?.takeIf { it.isNotBlank() } ?: "已执行 $line"
                        }
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) { chatError.value = classify(e) }
            }
        }
    }

    /**
     * 发送普通消息（§8.2 乐观发送）：先在消息流末尾追加 Sending 乐观项再发 rpc；
     * rpc ok → Sent（等 follow 事件确认后由 reducer.markCommitted 移除），
     * rpc 失败 → Failed（保留在列表，retry(text) 可重发）。
     */
    private fun prompt(text: String, resendId: String? = null, images: List<PendingImage> = emptyList()) {
        val g = gateway ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        viewModelScope.launch(Dispatchers.Main) {
            val r = reducer ?: return@launch
            // 乐观项必须在主线程追加（reducer 单线程约定）；重试则原地复活，不新增项。
            // 注：图片不进乐观项/重试链（OutgoingMessage 只带文本），失败重试仅重发文本。
            val id = resendId ?: r.append(text).id
            flushNow()
            runCatching {
                withContext(Dispatchers.IO) {
                    g.rpc(
                        "session/prompt",
                        buildJsonObject {
                            putJsonObject("request") {
                                put("requestId", UUID.randomUUID().toString())
                                put("sessionId", sid)
                                put("mode", "queue")
                                put("clientTimeZone", ZoneId.systemDefault().id)
                                // PLAN-05：content 数组图片在文本前——{type:"image",mediaType,data,name?}
                                put("content", buildJsonArray {
                                    for (img in images) {
                                        add(buildJsonObject {
                                            put("type", "image")
                                            put("mediaType", img.mediaType)
                                            put("data", img.dataBase64)
                                            img.name?.let { put("name", it) }
                                        })
                                    }
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", text)
                                    })
                                })
                            }
                        },
                    )
                }
            }.onSuccess {
                // rpc ok → Sent；若事件先到已 markCommitted，settle 无命中自然跳过
                reducer?.settle(id)
                flushNow()
            }.onFailure { e ->
                reducer?.fail(id)
                flushNow()
                chatError.value = classify(e)
            }
        }
    }

    /**
     * §8.2 失败重试（fix：按 id 定位，文本匹配不再参与重试定位）：
     * 任意 Failed 乐观项按 OutgoingMessage.id 原地复活为 Sending 后重发。
     */
    fun retryById(id: String) {
        val r = reducer ?: return
        val item = r.outgoings().firstOrNull { it.id == id && it.state == OutgoingState.Failed } ?: return
        r.markSending(item.id)
        flushNow()
        prompt(item.text, item.id)
    }

    /** §8.2 失败重试（兼容入口）：按文本定位 Failed 乐观项后走 retryById。 */
    fun retry(text: String) {
        val r = reducer ?: return
        val item = r.outgoings().lastOrNull { it.text == text && it.state == OutgoingState.Failed } ?: return
        retryById(item.id)
    }

    /**
     * §8.3 历史向上分页：rpc "session/page"（beforeSeq = reducer 最早已应用 seq），
     * records 交给 reducer.addOlder 头插（乐观项不动）；hasMore 决定 Done/Exhausted。
     */
    fun loadOlder() {
        val g = gateway ?: return
        val r = reducer ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        if (olderState.value == OlderState.Loading || olderState.value == OlderState.Exhausted) return
        if (!r.olderAvailable()) return
        val before = r.oldestSeq()
        if (before <= 0) return
        olderState.value = OlderState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(
                    "session/page",
                    buildJsonObject {
                        putJsonObject("request") {
                            putJsonObject("address") { put("kind", "session"); put("sessionId", sid) }
                            put("maxMessages", 100)
                            putJsonObject("turnWindow") { put("minMessages", 1); put("minTurns", 1) }
                            put("beforeSeq", before)
                        }
                    },
                )
            }.onSuccess { res ->
                withContext(Dispatchers.Main) {
                    if (reducer !== r) return@withContext // 会话已切换/重连，过期页丢弃
                    val v = res["value"].obj()
                    val records = v?.get("records") as? kotlinx.serialization.json.JsonArray
                    if (records.isNullOrEmpty()) {
                        olderState.value = OlderState.Exhausted
                    } else {
                        val hasMore = v?.bool("hasMore") ?: false
                        r.addOlder(records, hasMore)
                        flushNow()
                        olderState.value = if (hasMore) OlderState.Done else OlderState.Exhausted
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    if (reducer !== r) return@withContext
                    olderState.value = OlderState.Idle // 允许再次拉取
                    chatError.value = classify(e)
                }
            }
        }
    }

    fun cancel() {
        val g = gateway ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { g.rpc("session/cancel", buildJsonObject { putJsonObject("request") { put("sessionId", sid) } }) }
        }
    }

    // ---- 模型选择 ----

    /** 目录加载（§14.3）：状态机驱动 ModelPickerSheet 的加载中/失败 strip；失败不进 chatError（strip 内重试）。 */
    fun loadCatalog(force: Boolean = false) {
        val g = gateway ?: return
        if (!force && catalog.value != null) return
        catalogState.value = CatalogState.Loading
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val res = g.rpc("session/modelCatalog", buildJsonObject { })
                res["value"].obj()?.let(::parseCatalog)
            }.onSuccess { c ->
                if (c != null) catalog.value = c
                catalogState.value = if (c != null) CatalogState.Ready else CatalogState.Error
            }.onFailure { _ ->
                catalogState.value = CatalogState.Error
            }
        }
    }

    /** selectModel（§14.3）：提交中 selectingModel 驱动行内 spinner；成功后本地立即生效。 */
    fun selectModel(sel: ModelSel, onDone: (Boolean) -> Unit) {
        val g = gateway ?: return
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return
        if (selectingModel.value != null) return // 提交中禁止并发选择
        selectingModel.value = sel
        viewModelScope.launch(Dispatchers.IO) {
            var ok = false
            runCatching {
                g.rpc(
                    "session/selectModel",
                    buildJsonObject {
                        putJsonObject("request") {
                            put("sessionId", sid)
                            put("provider", sel.provider)
                            put("model", sel.model)
                            if (!sel.effort.isNullOrBlank()) put("reasoningEffort", sel.effort)
                        }
                    },
                )
                ok = true
            }.onFailure { e ->
                withContext(Dispatchers.Main) { chatError.value = classify(e) } // 选择被拒走 toast/snackbar（§14.3）
            }
            if (ok) withContext(Dispatchers.Main) {
                reducer?.setSelection(sel)
                flushNow()
            }
            withContext(Dispatchers.Main) { selectingModel.value = null }
            // fix：onDone 是 UI 回调（关 sheet/提示），收敛主线程
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    // ---- 图片附件（S3.6 §14.4 接收端）----

    /**
     * 读回一张图片（rpc "session/attachment"，PLAN-05）：value = {attachment:{…}, data:"<base64>"}；
     * 解码后的 Bitmap 交给 UI 层的 LruImages 缓存。@return null = 加载失败（UI 显示失败态）。
     */
    suspend fun readAttachmentBitmap(att: ChatItem.AttachmentImage): Bitmap? = withContext(Dispatchers.IO) {
        val g = gateway ?: return@withContext null
        val sid = (screen.value as? Screen.Chat)?.sessionId ?: return@withContext null
        runCatching {
            val res = g.rpc(
                "session/attachment",
                buildJsonObject {
                    putJsonObject("request") {
                        put("sessionId", sid)
                        putJsonObject("attachment") {
                            put("attachmentId", att.attachmentId)
                            put("mediaType", att.mediaType)
                            put("bytes", att.bytes)
                            put("width", att.width)
                            put("height", att.height)
                        }
                    }
                },
            )
            val v = res["value"].obj()
            // 服务端返回 {attachment, data}；兼容 data 直接挂在 value 上的形态
            val b64 = v?.str("data") ?: v?.get("attachment").obj()?.str("data")
            b64?.let { decodeAttachmentBitmap(it) }
        }.getOrNull()
    }

    /** base64 → Bitmap（ILLEGAL_ARGUMENT / 非法数据返回 null，由 UI 走失败态）。 */
    private fun decodeAttachmentBitmap(b64: String): Bitmap? = runCatching {
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private fun classify(e: Throwable): AppError {
        if (e is cloud.chii.dshmobile.data.GatewayException) {
            return when {
                e.code == "gateway/unauthorized" -> AppError(ErrKind.Unauthorized, e.message ?: "")
                e.code?.startsWith("gateway/input") == true -> AppError(ErrKind.Protocol, e.message ?: "")
                e.code?.contains("rate") == true || e.code?.contains("busy") == true ->
                    AppError(ErrKind.RateLimited, e.message ?: "")
                e.code != null -> AppError(ErrKind.Server, e.message ?: "")
                else -> AppError(ErrKind.Unknown, e.message ?: "")
            }
        }
        val msg = e.message.orEmpty()
        return when {
            // fix：流 error 帧透传的 code（"gateway/…" 前缀）同样分型
            msg.startsWith("gateway/unauthorized") ->
                AppError(ErrKind.Unauthorized, msg.substringAfter(": ", "").ifBlank { msg })
            msg.startsWith("gateway/") -> AppError(ErrKind.Protocol, msg)
            msg.contains("Unable to resolve", true) || msg.contains("timeout", true) ||
                msg.contains("Failed to connect", true) || msg.contains("Network", true) ->
                AppError(ErrKind.Offline, msg)
            else -> AppError(ErrKind.Unknown, msg)
        }
    }
}
