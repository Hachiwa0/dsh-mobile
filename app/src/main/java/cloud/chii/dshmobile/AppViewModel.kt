package cloud.chii.dshmobile

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import cloud.chii.dshmobile.data.DshCookieStore
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.PairResult
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.domain.pickReusableBlank
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.store.ChatStore
import cloud.chii.dshmobile.store.InteractionStore
import cloud.chii.dshmobile.store.ModelCatalogStore
import cloud.chii.dshmobile.store.SessionListStore
import cloud.chii.dshmobile.store.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 全局 VM（T3.1 拆分后只保留：screen 导航、生命周期、Store 组装、状态转发；reducer 唯一真相源，UI API 与拆分前一致）。
 */
class AppViewModel(
    app: Application,
    private val savedState: SavedStateHandle,
) : AndroidViewModel(app) {

    companion object {
        private const val PREFS = "dsh_mobile"
        private const val K_BASE = "base_url"
        private const val K_TOKEN = "dg_token"
    }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val cookieJar = DshCookieStore(prefs) // T4.1：持久化 CookieJar（直连模式）
    private val json = Json { ignoreUnknownKeys = true }
    private val holder = GatewayHolder()

    var gateway: DshGateway?
        get() = holder.gateway
        private set(value) { holder.gateway = value }

    val paired = MutableStateFlow(false)
    val screen = MutableStateFlow<Screen>(Screen.Pair)
    /** 冷启动自动打开是否尚无结果（主页=最近会话）：true = 主页还在等落地，MainActivity 显示极简 loading。 */
    val booting = MutableStateFlow(true)

    private val ctx = StoreContext(app, viewModelScope, prefs, json, holder, screen, booting)
    private val chatStore = ChatStore(ctx)
    private val settingsStore = SettingsStore(ctx) { chatStore.executeCommand(it) }
    private val sessionStore = SessionListStore(ctx, chatStore, settingsStore) { resolveBootOpen() }
    private val interactionStore = InteractionStore(ctx, chatStore, sessionStore)
    private val catalogStore = ModelCatalogStore(ctx, chatStore)
    val imageCache = ImageCache().also { it.registerTrimCallbacks(app) } // T3.2：图片内存缓存（原 LruImages，32MB）
    // A1 保活协调器（App 进程单例）：启停决策/通知联动全在 controller，VM 只装配 + 一行前台钩子
    private val keepAlive = cloud.chii.dshmobile.service.KeepAliveController(app, chatStore, interactionStore, viewModelScope, screen)
    /** A1：回前台钩子（MainActivity.onStart 转发）——清除「后台暂停」并断线重 follow（决策在 controller）。 */
    fun onAppForegrounded() = keepAlive.onAppForegrounded()
    private var newChatInFlight = false // 在途去重（A3：retryBoot 与在途创建并发）

    /** A7：会话 → 待交互 kind 徽标；任务 0.2 合并流见 InteractionStore。 */
    val pendingInteractions get() = interactionStore.pending
    val pendingBySession: StateFlow<Map<String, String>> = interactionStore.pendingKindsBySession
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** 任务 0.2：session/state 的 running 权威覆盖。 */
    val runningOverride: StateFlow<Map<String, Boolean>> = interactionStore.runningOverride
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    // ---- 转发（公开 API 不变；T3.1 只搬移）----
    val sessions get() = sessionStore.sessions
    val sessionsLoading get() = sessionStore.sessionsLoading
    val sessionsError get() = sessionStore.sessionsError
    val workspaceGroups get() = sessionStore.workspaceGroups
    val pinnedSessionIds get() = sessionStore.pinnedSessionIds
    val archivedSessionIds get() = sessionStore.archivedSessionIds
    val workspaceLive get() = sessionStore.workspaceLive
    val directory get() = sessionStore.directory
    val childRunningCounts get() = sessionStore.childRunningCounts
    val completedUnread get() = sessionStore.completedUnread
    val searchState get() = sessionStore.searchState; val subagentChip get() = sessionStore.subagent.subagentChip
    val subagentSheet get() = sessionStore.subagent.subagentSheet; val subagentViewItems get() = sessionStore.subagent.subagentViewItems
    val schedule get() = chatStore.schedule // 任务 4.5「定时任务」数据面（ScheduleSheet；AppViewModel 只转发）
    val subagentView get() = sessionStore.subagent.subagentView
    val chatItems get() = chatStore.chatItems; val chatTail get() = chatStore.chatTail; val chatMeta get() = chatStore.chatMeta; val chatUsage get() = chatStore.chatUsage; val chatStats get() = chatStore.chatStats
    val chatBreakdown get() = chatStore.chatBreakdown
    val chatStatsSource get() = chatStore.chatStatsSource // U7：统计来源（宿主/本地兜底）
    val sendPhase get() = chatStore.sendPhase // composer 发送四态相位（§4）
    val chatError get() = chatStore.chatError; val chatNotice get() = chatStore.chatNotice
    val connState get() = chatStore.connState
    val queuedCount get() = chatStore.queuedCount
    // 任务 3.1 真队列：QueueDock 镜像 + 失败文案 + 队列操作（session/updateQueue）
    val queuedItems get() = chatStore.queue.items
    val queueError get() = chatStore.queue.opError
    fun queueEdit(id: String, newText: String) = chatStore.queue.edit(id, newText); fun queueRemove(id: String) = chatStore.queue.remove(id); fun queueSteer(id: String) = chatStore.queue.steer(id); fun queueDismissError() = chatStore.queue.clearError()
    // 任务 3.8 消息动作栏：VM 只转发一行（复制=剪贴板；赞踩/分支=ChatStore；fork 成功回 openChat 通道）
    val feedbackRatings get() = chatStore.feedbackRatings; fun assistantMessageId(seq: Long) = chatStore.assistantMessageId(seq); fun submitFeedback(m: String, positive: Boolean, note: String?, category: String? = null) = chatStore.submitFeedback(m, positive, note, category); fun forkSession(atSeq: Long?) = chatStore.forkSession(atSeq) { openChat(it) }; fun copyMessageText(text: String) = chatStore.copyMessageText(text) // A7：提交口加分类（默认参数保持旧调用点兼容，行数不变）
    val olderState get() = chatStore.olderState; val olderAvailable get() = chatStore.olderAvailable; val olderCursor get() = chatStore.olderCursor
    val interactionBusy get() = interactionStore.interactionBusy
    // 目录/GLM/权限转发（等量替换合并行：给任务 3.2/3.3 的 todo/goal 转发腾行数，≤300 红线）
    val catalog get() = catalogStore.catalog; val catalogState get() = catalogStore.catalogState; val selectingModel get() = catalogStore.selectingModel
    val glmQuota get() = settingsStore.glmQuota; val glmLoading get() = settingsStore.glmLoading; val glmKey get() = settingsStore.glmKey; val glmExperimentEnabled get() = settingsStore.glmExperimentEnabled
    val permissionOptions get() = settingsStore.permissionOptions; val permissionCurrent get() = settingsStore.permissionCurrent
    val permissionLoading get() = settingsStore.permissionLoading; val permissionError get() = settingsStore.permissionError
    // 任务 3.2/3.3：TodoDock/GoalBar 数据源与变更动作（goals 命名空间 CAS 走 ChatStore.goalTodo）
    val currentTodos get() = chatStore.goalTodo.currentTodos; val currentGoal get() = chatStore.goalTodo.currentGoal
    fun goalEdit(objective: String) = chatStore.goalEdit(objective); fun goalPause() = chatStore.goalPause()
    fun goalResume() = chatStore.goalResume(); fun goalClear() = chatStore.goalClear()
    // 任务 3.4「计划模式」：composer 计划 chip（active/pending 两流 + 开关动作，权威以宿主 plan/mode 回执为准）
    val planModeActive get() = chatStore.planMode.active; val planModePending get() = chatStore.planMode.pending
    fun setPlanMode(on: Boolean) = chatStore.setPlanMode(on)
    // 任务 4.3「动态命令目录」：斜杠菜单数据源（目录命令 + 技能；离线兜底折叠在 CommandCatalogLogic）
    val slashCommands get() = chatStore.commandCatalog.commands; val slashSkills get() = chatStore.commandCatalog.skills
    fun loadCommandCatalog() = chatStore.commandCatalog.ensureLoaded()
    // 任务 4.2「@ 引用」：fileReferences/list 候选（防抖 300ms 在 FileReferenceStore；注入逻辑 FileReferenceLogic）
    val fileRefCandidates get() = chatStore.fileRefs.candidates; fun queryFileReferences(q: String) = chatStore.fileRefs.request(q)
    fun refreshSessions() = sessionStore.refreshSessions(); fun search(q: String) = sessionStore.search(q); fun clearSearch() = sessionStore.clearSearch()
    fun setPinned(s: String, p: Boolean) = sessionStore.setPinned(s, p); fun setArchived(s: String, a: Boolean) = sessionStore.setArchived(s, a); fun renameSession(s: String, t: String) = sessionStore.renameSession(s, t)
    fun openSubagentSheet() = sessionStore.subagent.openSubagentSheet(); fun closeSubagentSheet() = sessionStore.subagent.closeSubagentSheet(); fun openSubagentView(parentId: String, childId: String) = sessionStore.subagent.openSubagentView(parentId, childId); fun closeSubagentView() = sessionStore.subagent.closeSubagentView() // 任务 4.6：续聊= session/prompt 到子会话 id，Stop= session/cancel（两次点击在 UI 层）
    fun sendToSubagent(text: String) = sessionStore.subagent.sendToChild(text); fun stopSubagent() = sessionStore.subagent.stopChild()
    fun send(text: String, images: List<PendingImage> = emptyList()) = chatStore.send(text, images)
    fun retryById(id: String) = chatStore.retryById(id); fun retry(text: String) = chatStore.retry(text) // 兼容入口：按文本定位后走 retryById
    fun loadOlder() = chatStore.loadOlder()
    fun cancel() = chatStore.cancel()
    suspend fun readAttachmentBitmap(att: cloud.chii.dshmobile.model.ChatItem.AttachmentImage) = chatStore.readAttachmentBitmap(att)
    fun answerApproval(eventId: String, allowed: Boolean) = interactionStore.answerApproval(eventId, allowed)
    fun answerQuestions(eventId: String, answersJson: kotlinx.serialization.json.JsonObject) = interactionStore.answerQuestions(eventId, answersJson)
    fun cancelQuestions(eventId: String) = interactionStore.cancelQuestions(eventId)
    fun loadCatalog(force: Boolean = false) = catalogStore.loadCatalog(force); fun selectModel(sel: cloud.chii.dshmobile.domain.ModelSel, onDone: (Boolean) -> Unit) = catalogStore.selectModel(sel, onDone)
    fun setGlmKey(key: String) = settingsStore.glm.setGlmKey(key); fun refreshGlm(force: Boolean = false) = settingsStore.glm.refreshGlm(force); fun setGlmExperimentEnabled(on: Boolean) = settingsStore.glm.setExperimentEnabled(on)
    fun loadPermissions(force: Boolean = false) = settingsStore.loadPermissions(force)
    fun selectPermission(value: String) = settingsStore.selectPermission(value)
    init {
        val token = prefs.getString(K_TOKEN, null)
        // 恢复进程死亡前的屏幕状态（§8.3 SavedStateHandle）
        (savedState.get<String>("screen_chat_id"))?.let { sid ->
            savedState.get<Boolean>("screen_is_chat")?.takeIf { it }?.let {
                screen.value = Screen.Chat(sid)
            }
        }
        // 冷启动先渲染本地缓存（§5.7），网络对账随后覆盖
        sessionStore.loadLocalCache()
        // T5.1（D-GLM）：启动不再自动读取 glm-key.json；仅实验开关（持久化）已开时回读
        settingsStore.glm.init()
        val savedBase = prefs.getString(K_BASE, null)
        // 恢复：网关模式凭 dg_token，直连模式凭持久化 Cookie（T4.1）
        if (!savedBase.isNullOrBlank() && (!token.isNullOrBlank() || cookieJar.hasCookies(savedBase))) {
            gateway = DshGateway(savedBase, token.orEmpty(), cookieJar)
            paired.value = true
            restoreScreenAfterCache()
            refreshSessions()
            interactionStore.startInteractions() // S3.5：审批/追问流与会话 follow 是两条独立流（§14.1）
            sessionStore.startWorkspaceFollow() // A3：workspace 分组流（第三条独立轻量流）
        }
    }

    /** 主页=最近会话：SavedState 恢复 > 本地缓存最近普通会话（立即打开）；缓存没有 → [booting] 保持等 [resolveBootOpen] 兜底。 */
    private fun restoreScreenAfterCache() {
        if (screen.value is Screen.Chat) {
            val sid = (screen.value as Screen.Chat).sessionId
            booting.value = false
            openChat(sid, fromRestore = true)
            return
        }
        sessionStore.pickRecentNormal(sessionStore.sessions.value)?.let { sid ->
            booting.value = false
            openChat(sid)
        }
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
        val recent = sessionStore.pickRecentNormal(sessionStore.sessions.value)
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
        sessionStore.sessionsError.value = null
        refreshSessions()
    }

    /** 配对并持久化；成功后进入主页（自动打开最近会话，无普通会话则 newChat 兜底）。 */
    fun pair(url: String, token: String, onDone: (PairResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val trimmedUrl = url.trim()
            if (trimmedUrl.isEmpty()) {
                withContext(Dispatchers.Main) { onDone(PairResult(false, "请填写 DSH 地址（示例：http://127.0.0.1:3080/?t=…）")) }
                return@launch
            }
            // T4.1 双模式：token 填了 → base+token（网关兼容）；只填完整启动 URL（含 ?t=）→ 直连
            val g = DshGateway(trimmedUrl, "", cookieJar)
            val res = if (token.isNotBlank()) g.pair(token.trim()) else g.pair(trimmedUrl, null)
            if (res.ok) {
                prefs.edit().putString(K_BASE, g.baseUrl).apply()
                if (g.dgToken.isNotBlank()) prefs.edit().putString(K_TOKEN, g.dgToken).apply() else prefs.edit().remove(K_TOKEN).apply()
                gateway = g
                withContext(Dispatchers.Main) { paired.value = true } // 主页由 resolveBootOpen 自动打开
                refreshSessions()
                interactionStore.startInteractions() // 新网关 → 重开 $events 流（旧 clientId 作废）
                sessionStore.startWorkspaceFollow() // 新网关 → 重开 workspace 分组流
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
        settingsStore.resetForUnpair()
        // 审查修复 A1：SavedState 的会话恢复标志只在配对失效时清（closeChat 不再清）
        savedState.set("screen_is_chat", false); savedState.set("screen_chat_id", null)
        interactionStore.closeInteractions()
        interactionStore.clearPending() // fix：解除配对时全局待交互队列一并清空
        sessionStore.closeWorkspaceFollow() // 分组流一并关闭，状态回退降级空态
        sessionStore.closeSubagentState()
        chatStore.closeChat()
        screen.value = Screen.Pair
    }

    fun openChat(sessionId: String, fromRestore: Boolean = false) {
        screen.value = Screen.Chat(sessionId)
        savedState.set("screen_is_chat", true)
        savedState.set("screen_chat_id", sessionId)
        sessionStore.completedUnread.value = sessionStore.completedUnread.value - sessionId // A10：打开即清"已完成"绿点
        sessionStore.subagent.updateChip() // C1：chip 统计切换会话即刷新
        chatStore.connect(sessionId)
        interactionStore.watchSessionState(sessionId) // 任务 0.2：权威状态（拉一次+15s 轮询）
        if (settingsStore.glmExperimentEnabled.value) refreshGlm() // 实验开关开 → 换会话后台刷新 GLM 额度（dock 展示）
        // 任务 4.1：不再"打开会话才 refreshSessions"——列表由首屏 session/list 一次
        // 拉取 + api-session 事件组 实时事件增量维护（SessionListStore.onRemoteSessionEvent）；
        // 手动下拉刷新与重命名后刷新保留。
    }

    /** 新会话（A9 blank 复用）：优先复用当前选中/最近可见 blank；服务端可能返回不同 id，以回值为准打开。 */
    fun newChat(fromBoot: Boolean = false) {
        val g = gateway ?: return
        if (newChatInFlight) return // 在途去重
        newChatInFlight = true
        val current = (screen.value as? Screen.Chat)?.sessionId
        // A9：优先复用当前选中 blank；审查修复（S17）：冷启动（无当前会话）放宽为
        // "任意可见 blank"取最近一条——服务端 blank 本就可复用，避免每次冷启动都累积占位会话
        val reuseSid = pickReusableBlank(sessionStore.sessions.value, current)
            ?: sessionStore.sessions.value.firstOrNull {
                it.blank && it.origin != "subagent" && it.sessionId !in sessionStore.archivedSessionIds.value
            }?.sessionId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val result = g.rpc(RemoteSpec.SESSION_CREATE, buildJsonObject {
                    if (reuseSid != null) put("sessionId", reuseSid)
                })
                result["value"].obj()?.get("sessionId")?.toString()?.trim('"')
            }.onSuccess { sid ->
                newChatInFlight = false
                if (!sid.isNullOrBlank()) withContext(Dispatchers.Main) {
                    openChat(sid); settingsStore.applyDefaultPermission() // §1 default_permission：新会话创建后应用默认权限（失败静默）
                    booting.value = false // 审查修复 A3：落地方结束 booting
                }
            }.onFailure { e ->
                newChatInFlight = false
                sessionStore.sessionsError.value = classify(e).userMessage
                if (fromBoot && booting.value && screen.value !is Screen.Chat) {
                    withContext(Dispatchers.Main) { booting.value = false } // 失败才显错误页
                }
            }
        }
    }
}
