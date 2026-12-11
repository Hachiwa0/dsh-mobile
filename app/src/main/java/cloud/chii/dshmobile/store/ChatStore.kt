package cloud.chii.dshmobile.store

import androidx.compose.ui.platform.AndroidUiDispatcher
import android.util.Log
import cloud.chii.dshmobile.BuildConfig
import cloud.chii.dshmobile.PendingImage
import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.GatewayException
import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.AssistantActionWire
import cloud.chii.dshmobile.data.classifyServerPayload
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ApplyResult
import cloud.chii.dshmobile.domain.addOlder
import cloud.chii.dshmobile.domain.ChatMeta
import cloud.chii.dshmobile.domain.CollapseMode
import cloud.chii.dshmobile.domain.ConnState
import cloud.chii.dshmobile.domain.ErrKind
import cloud.chii.dshmobile.domain.ModelSel
import cloud.chii.dshmobile.domain.OlderState
import cloud.chii.dshmobile.domain.OutgoingState
import cloud.chii.dshmobile.domain.Publication
import cloud.chii.dshmobile.domain.ReplyFilterMode
import cloud.chii.dshmobile.domain.markSending // 批 3：外迁 Outgoing.kt（extension 需显式导入）
import cloud.chii.dshmobile.domain.restoreOutgoings // 批 3：外迁 Outgoing.kt（extension 需显式导入）
import cloud.chii.dshmobile.domain.SendPhase
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.SessionStatsView
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.UsageView
import cloud.chii.dshmobile.domain.applyChangesSummary
import cloud.chii.dshmobile.domain.drainPendingChanges
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.SendState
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.ZoneId
import java.util.UUID
import kotlin.random.Random
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * T3.1 搬移：聊天流（ChatStore）—— follow 流、SessionReducer 衔接、重连、
 * 历史分页、发送/停止、附件读取。代码自 AppViewModel 原样搬移（不改协议/时序/调度），
 * gateway/screen 经 [StoreContext] 引用；对外仍由 AppViewModel 转发给 UI。
 */
internal class ChatStore(private val ctx: StoreContext) {

    init {
        // 卡4（p92-steps）：两个存值设置的接线（折叠决策入参，经 reducer 公开字段传入，
        // domain 不 import store 层——分层不变）。折叠发生在 reducer（foldTurn），偏好源
        // 在 UiPrefs，ChatStore 是两者唯一交汇点；collect 常驻 ctx.scope，设置热切换即时生效，
        // 新 reducer 实例（openStream 装配）在创建处以当前值初始化。
        ctx.scope.launch {
            UiPrefs.stepCollapse.collect { mode ->
                reducer?.collapseMode = when (mode) {
                    UiPrefs.StepCollapse.Immediate -> CollapseMode.Immediate
                    UiPrefs.StepCollapse.AfterReply, UiPrefs.StepCollapse.NextInput -> CollapseMode.AfterReply
                    UiPrefs.StepCollapse.Manual -> CollapseMode.Manual
                }
            }
        }
        ctx.scope.launch {
            UiPrefs.stepReplyFilter.collect { mode ->
                reducer?.replyFilter = when (mode) {
                    UiPrefs.StepReplyFilter.All -> ReplyFilterMode.All
                    UiPrefs.StepReplyFilter.FinalOnly -> ReplyFilterMode.FinalOnly
                    UiPrefs.StepReplyFilter.Summary -> ReplyFilterMode.Summary
                }
            }
        }
        ctx.scope.launch {
            // 反馈修复卡 3（对标原生 presentation-policy.ts 四档映射）：
            // 简洁 compact / 标准 standard / 详细 detailed → foldCompletedTurns=true（已完成回合的
            // 过程行收进 turn-process 组）；冗长 verbose → false（原样平铺）。
            // 0.9.8 修正：此前这里硬编码 `= true`，冗长档的 foldCompletedTurns=false 永远不生效——
            // 档位开关形同虚设。现在唯一交汇点按档位取值。
            UiPrefs.stepDetail.collect {
                reducer?.foldCompletedTurns = presentationPolicyOf(it).foldCompletedTurns
            }
        }
    }

    /** ui_step_collapse 存值 → domain 折叠模式（openStream 建 reducer 时同步初始值用）。 */
    private fun collapseModeOf(mode: UiPrefs.StepCollapse): CollapseMode = when (mode) {
        UiPrefs.StepCollapse.Immediate -> CollapseMode.Immediate
        UiPrefs.StepCollapse.AfterReply, UiPrefs.StepCollapse.NextInput -> CollapseMode.AfterReply
        UiPrefs.StepCollapse.Manual -> CollapseMode.Manual
    }

    /** ui_step_reply_filter 存值 → domain 回复过滤模式。 */
    private fun replyFilterOf(mode: UiPrefs.StepReplyFilter): ReplyFilterMode = when (mode) {
        UiPrefs.StepReplyFilter.All -> ReplyFilterMode.All
        UiPrefs.StepReplyFilter.FinalOnly -> ReplyFilterMode.FinalOnly
        UiPrefs.StepReplyFilter.Summary -> ReplyFilterMode.Summary
    }

    // ---- 切分后的聊天状态（§5.2）----
    val chatItems = MutableStateFlow<PersistentList<cloud.chii.dshmobile.model.ChatItem>>(persistentListOf())
    val chatTail = MutableStateFlow<TailState?>(null)
    val chatMeta = MutableStateFlow(ChatMeta())
    val chatUsage = MutableStateFlow(UsageView())
    /** 会话统计（StatsDock 契约）：publish 时从 reducer.stats() 同步（reducer 由 fix-dock 扩展）。 */
    val chatStats = MutableStateFlow<SessionStatsView?>(null)
    /** U7 来源显式化：当前统计数字来自宿主投影（Host）还是本地兜底（LocalFallback）；无统计为 null。 */
    val chatStatsSource = MutableStateFlow<StatsSource?>(null)
    val chatBreakdown = MutableStateFlow<cloud.chii.dshmobile.domain.ContextBreakdownView?>(null)
    private val hostMetrics = HostMetricsProjection()
    /**
     * composer 发送相位（规范 §4 四态）：末条带 sendState 的乐观项 → Sending/Failed/Idle。
     * map 自 chatItems（低频：只有乐观项状态跳变时变化），stateIn 共享避免 UI 重复推导。
     */
    val sendPhase: StateFlow<SendPhase> = chatItems
        .map { list ->
            val last = list.lastOrNull { it is cloud.chii.dshmobile.model.ChatItem.User && it.sendState != null }
                as? cloud.chii.dshmobile.model.ChatItem.User
            when (last?.sendState) {
                cloud.chii.dshmobile.model.SendState.Sending -> SendPhase.Sending
                cloud.chii.dshmobile.model.SendState.Failed -> SendPhase.Failed
                else -> SendPhase.Idle
            }
        }
        .stateIn(ctx.scope, SharingStarted.WhileSubscribed(5000), SendPhase.Idle)


    val chatError = MutableStateFlow<AppError?>(null)
    val chatNotice = MutableStateFlow<String?>(null)
    val connState = MutableStateFlow(ConnState.Idle)

    // ---- 乐观发送 / 历史分页（§8.2 §8.3；UI 由接线代理接）----
    /** 排队提示：rpc 已确认（Sent）但 follow 事件尚未确认的数量。 */
    val queuedCount = MutableStateFlow(0)
    /** 历史向上分页状态：Idle/Loading/Done/Exhausted。 */
    val olderState = MutableStateFlow(OlderState.Idle)
    /** 是否还有更早历史（快照/分页响应的 hasMore）。 */
    val olderAvailable = MutableStateFlow(false)
    /** Next exclusive beforeSeq cursor; may advance even when a page has no renderable rows. */
    val olderCursor = MutableStateFlow(-1L)

    // ---- 真队列（任务 3.1）：镜像 + updateQueue 操作，见 QueueStore ----
    // 原 busyQueue 本地 List<String> 假队列已删：running 时 Queue 语义发送改为
    // session/prompt mode="queue" 入宿主队列，队列由宿主在回合边界自行消费，不再本地排空。
    val queue = QueueStore(
        scope = ctx.scope,
        sessionId = { (ctx.screen.value as? Screen.Chat)?.sessionId },
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    // ---- Todo/Goal 宿主投影（任务 3.2/3.3）：与 follow 同一事件通道，GoalTodoStore 独立解析 ----
    // 不改 reducer 行为（transcript 卡/golden 不变）；dock 需要「当前状态」，由投影折叠器维护。
    val goalTodo = GoalTodoStore(
        scope = ctx.scope,
        sessionId = { (ctx.screen.value as? Screen.Chat)?.sessionId },
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    // ---- 计划模式投影（任务 3.4）：plan/mode 事件折叠 + /plan 开关（commands/execute）----
    // store 层解析（约束：plan 事件的新 wire 解析放 store 层，不动 domain/ 与 reducer）。
    val planMode = PlanModeStore(
        scope = ctx.scope,
        sessionId = { (ctx.screen.value as? Screen.Chat)?.sessionId },
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    /** 计划模式开关（composer 计划 chip；权威状态以宿主 plan/mode 回执事件为准）。 */
    fun setPlanMode(on: Boolean) = planMode.toggle(on) { ok, err ->
        if (ok) chatNotice.value = if (on) "已进入计划模式" else "已退出计划模式"
        else chatError.value = AppError(ErrKind.Server, err ?: "计划模式切换失败")
    }

    // ---- 命令/技能目录（任务 4.3「动态命令目录」）：commands/list + skills/list + commands/change ----
    // 仅加接线（不动队列/goal/plan 既有段）：斜杠菜单数据源，SlashCommand enum 已删（方案 §3.4）。
    val commandCatalog = CommandCatalogStore(
        scope = ctx.scope,
        sessionId = { (ctx.screen.value as? Screen.Chat)?.sessionId },
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    // ---- 消息动作栏（任务 3.8）：复制（UI 本地）/ 赞踩（feedback）/ 分支（fork）----

    // ---- @ 文件引用（任务 4.2）：fileReferences/list，composer @ 菜单数据源 ----
    // 仅加接线（不动队列/goal/plan/catalog 既有段）：query 防抖 300ms 拉取，候选缓存于 store。
    val fileRefs = FileReferenceStore(
        scope = ctx.scope,
        sessionId = { (ctx.screen.value as? Screen.Chat)?.sessionId },
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    /** seq → 助手消息 id：从 follow 帧旁路收集（reducer 只落 key="a<seq>"，id 不进 domain/）。 */
    private val assistantMessageIds = MutableStateFlow<Map<Long, String>>(emptyMap())

    // ---- 定时任务（任务 4.5）：宿主 catalog 拉取 + schedule/changed / schedule/change 软失效 ----
    // 宿主级清单（跨会话），信封见 RemoteSpec.SCHEDULE_*；follow 帧透传在下方 collect 循环。
    val schedule = ScheduleStore(
        scope = ctx.scope,
        rpc = { spec, args ->
            val g = ctx.holder.gateway ?: throw IllegalStateException("gateway 未连接")
            g.rpc(spec, args)
        },
    )

    /** 宿主口查询：节点 key "a<seq>" → 已提交助手消息的原生 id；未知（未捕获到）返回 null。 */
    fun assistantMessageId(seq: Long): String? = assistantMessageIds.value[seq]

    /** 复制助手消息全文（动作栏·复制）：宿主侧本地写剪贴板 + 一句话提示，不发 rpc。 */
    fun copyMessageText(text: String) {
        val cm = ctx.app.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("message", text))
        chatNotice.value = "已复制"
    }

    /** messageId → rating（"positive"/"negative"）：feedback list/put/delete 的本地镜像。 */
    val feedbackRatings = MutableStateFlow<Map<String, String>>(emptyMap())

    /** messageId → version（put/delete 的乐观锁 ifVersion 依据），与 [feedbackRatings] 同步维护。 */
    private val feedbackVersions = MutableStateFlow<Map<String, String>>(emptyMap())

    /** feedback list 是否已播种（每会话一次；控制器简化：不随重连 resync，失败可重试）。 */
    private var feedbackSeeded = false

    /** fork 在途标志（防双击重复 fork）。 */
    private var forkInFlight = false

    /**
     * 赞踩（messageFeedback/put|delete，wire 见 AssistantActionWire；A7 弹窗对齐后的提交口）：
     *  - 首次动作先 list 播种（拿已记录评级与 version，controller.ts 的 ensure 对应面）；
     *  - 点已记录的同向评级 → delete 撤回（ifVersion=观察版本；UI 层已保证不弹窗直撤）；
     *  - 否则 put 记录（ifVersion=既有版本或 null；note/category 由 FeedbackDialog 收集）。
     * 结果反馈（A7 全部可见）：成功 =「感谢你的反馈」；冲突（version-conflict）= 原生
     * error.conflict 文案 + 重拉 list 刷新本地评级（feedbackVersions 复用）；其余失败 =
     * error.generic 同义文案，绝不静默。
     */
    fun submitFeedback(messageId: String, positive: Boolean, note: String?, category: String? = null) {
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                // 播种：拿权威评级与版本（后续 put/delete 的 ifVersion 依据）
                if (!feedbackSeeded) seedFeedback(g, sid)
                val curRating = feedbackRatings.value[messageId]
                if (curRating == (if (positive) "positive" else "negative")) {
                    // 同向重复点按 = 撤回（controller.ts retract 对应面；缺版本则放弃撤回）
                    val v = feedbackVersions.value[messageId] ?: return@runCatching
                    g.rpc(
                        RemoteSpec.MESSAGE_FEEDBACK_DELETE,
                        RemoteSpec.MESSAGE_FEEDBACK_DELETE.wrap(
                            AssistantActionWire.feedbackDelete(sid, messageId, v),
                        ),
                    )
                    withContext(Dispatchers.Main) {
                        feedbackRatings.value = feedbackRatings.value - messageId
                        feedbackVersions.value = feedbackVersions.value - messageId
                        chatNotice.value = "已撤回反馈"
                    }
                } else {
                    try {
                        val res = g.rpc(
                            RemoteSpec.MESSAGE_FEEDBACK_PUT,
                            RemoteSpec.MESSAGE_FEEDBACK_PUT.wrap(
                                AssistantActionWire.feedbackPut(sid, messageId, positive, note, feedbackVersions.value[messageId], category),
                            ),
                        )
                        val item = AssistantActionWire.parseFeedbackItem(res["value"].obj())
                        withContext(Dispatchers.Main) {
                            if (item != null) {
                                feedbackRatings.value = feedbackRatings.value + (messageId to item.rating)
                                feedbackVersions.value = feedbackVersions.value + (messageId to item.version)
                                chatNotice.value = "感谢你的反馈" // 原生 toast.recorded
                            } else {
                                // 业务失败（无条目回值）：原生 error.generic 同义文案，可见不静默
                                chatNotice.value = AssistantActionWire.FEEDBACK_FAILURE_NOTICE
                            }
                        }
                    } catch (e: GatewayException) {
                        if (AssistantActionWire.isFeedbackConflict(e.code)) {
                            // A7 冲突对账：原生 controller.ts:210 用 error.current 原位对账；
                            // 安卓 rpc 层 error 不带 current → 等价重拉 list 刷新本地评级
                            seedFeedback(g, sid)
                            withContext(Dispatchers.Main) {
                                chatNotice.value = AssistantActionWire.FEEDBACK_CONFLICT_NOTICE
                            }
                        } else throw e
                    }
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    // A7：提交失败必须有可见错误（snackbar chatError + 一句话提示，不许静默）
                    chatNotice.value = AssistantActionWire.FEEDBACK_FAILURE_NOTICE
                    chatError.value = classify(e)
                }
            }
        }
    }

    /** feedback list 播种/刷新（播种与冲突对账共用；把权威评级与版本整体覆盖本地镜像）。 */
    private suspend fun seedFeedback(g: DshGateway, sid: String) {
        val listed = g.rpc(
            RemoteSpec.MESSAGE_FEEDBACK_LIST,
            RemoteSpec.MESSAGE_FEEDBACK_LIST.wrap(AssistantActionWire.feedbackList(sid)),
        )
        val entries = AssistantActionWire.parseFeedbackList(listed["value"].obj())
        feedbackVersions.value = entries.mapValues { it.value.version }
        feedbackRatings.value = entries.mapValues { it.value.rating }
        feedbackSeeded = true
    }

    /**
     * 分支（session/fork，任务 3.8）：从当前会话 [atSeq]（精确含端 seq；null = 最近完成
     * 回合前缀）fork 出新会话，成功后经 [onOpen] 走既有 openChat 通道切到新会话 id；
     * 在途去重；失败一句话提示。VM 只转发一行（AppViewModel 300 行红线）。
     */
    fun forkSession(atSeq: Long?, onOpen: (String) -> Unit) {
        if (forkInFlight) return
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        forkInFlight = true
        chatNotice.value = "正在分支会话…"
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(
                    RemoteSpec.SESSION_FORK,
                    RemoteSpec.SESSION_FORK.wrap(AssistantActionWire.forkRequest(sid, atSeq)),
                )
            }.onSuccess { res ->
                forkInFlight = false
                val newSid = AssistantActionWire.parseForkSessionId(res["value"].obj())
                withContext(Dispatchers.Main) {
                    if (newSid.isNullOrBlank()) {
                        chatNotice.value = "分支失败：宿主未返回新会话 id"
                    } else {
                        chatNotice.value = null
                        onOpen(newSid) // 既有 openChat 通道：screen 切换 + connect 全套簿记
                    }
                }
            }.onFailure { e ->
                forkInFlight = false
                withContext(Dispatchers.Main) {
                    chatNotice.value = "分支失败：" + classify(e).userMessage
                }
            }
        }
    }

    // ---- 连接内部状态 ----
    private var ws: MuxStream? = null
    /** session/control 投影流（任务 3.1 队列镜像）：与 follow 同代际开/关。 */
    private var controlWs: MuxStream? = null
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

    // ---- T3.4 背压：帧分两路（结构帧不丢弃；delta 帧有界 256 + DROP_OLDEST）----
    private val structuralFrames = StructuralBuffer<StreamFrame>()
    private val deltaFrames = DropOldestBuffer<StreamFrame>(DELTA_BUFFER_CAPACITY)

    companion object {
        /** delta 缓冲容量（T3.4）：满时丢最旧；提交帧以最终文本覆盖草稿兜底收敛。 */
        private const val DELTA_BUFFER_CAPACITY = 256
    }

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
                // A3：乐观项同样解析 @ 引用（follow 确认后由 reducer 的 u<seq> 接管，口径一致）
                refs = cloud.chii.dshmobile.domain.parseUserRefs(om.text).map { it.ref },
            )
        }) }
        chatTail.value = r.tailState()
        chatMeta.value = r.meta()
        chatUsage.value = r.usageView()
        publishStats(r)
        chatBreakdown.value = hostMetrics.breakdown
        queuedCount.value = r.queuedCount()
        olderAvailable.value = r.olderAvailable()
        olderCursor.value = r.oldestSeq()
    }

    /**
     * U7 来源显式化：宿主优先/本地兜底的统一结算点（数值口径不变，仍 `host ?: local`）。
     * 来源变化时更新 [chatStatsSource]，debug 构建打一条 log 方便真机排查宿主投影是否接通。
     */
    private fun publishStats(r: SessionReducer?) {
        val (stats, source) = resolvedStats(hostMetrics.stats, r?.stats())
        if (source != chatStatsSource.value) {
            if (BuildConfig.DEBUG && stats != null) {
                Log.d("ChatStats", "stats source -> $source (turns=${stats.turns}, steps=${stats.steps})")
            }
            chatStatsSource.value = source
        }
        chatStats.value = stats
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
        ctx.scope.launch(Dispatchers.Main) {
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

    // ---- 连接与重连（§8.1 状态机 / §8.3 对账）----

    internal fun connect(sessionId: String) {
        val g = ctx.holder.gateway ?: return
        closeChat()
        intentionalClose = false
        attempts = 0
        connState.value = ConnState.Connecting
        openStream(g, sessionId)
        commandCatalog.ensureLoaded() // 任务 4.3：打开会话即预拉命令/技能目录（单飞；失败走离线兜底）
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
        setupJob = ctx.scope.launch(Dispatchers.Main) {
            chatError.value = null
            val r = SessionReducer(sessionId)
            // §8.3：重连换新实例时搬运未确认乐观项（Sending/Sent/Failed 都保留，等事件对账）；
            // 首次连接无前实例，跳过
            reducer?.let { prev -> r.restoreOutgoings(prev.outgoings()) }
            if (gen != streamGen || intentionalClose) return@launch // 装配期间已被关闭/换代 → 放弃
            reducer = r
            // 卡4：新 reducer 以当前偏好初始化（init 的 collect 只更新已有实例）
            r.collapseMode = collapseModeOf(UiPrefs.stepCollapse.value)
            r.replyFilter = replyFilterOf(UiPrefs.stepReplyFilter.value)
            r.foldCompletedTurns = presentationPolicyOf(UiPrefs.stepDetail.value).foldCompletedTurns
            olderState.value = OlderState.Idle // 分页状态以新 follow 的 snapshot 为准
            flushNow()
            val stream = g.openStream(
                endpoint = RemoteSpec.SESSION_FOLLOW.name,
                args = RemoteSpec.SESSION_FOLLOW.wrap(buildJsonObject {
                    putJsonObject("address") { put("kind", "session"); put("sessionId", sessionId) }
                    put("assistantStream", true)
                    put("maxMessages", 100)
                }),
                onFrame = { el ->
                    (el as? JsonObject)?.let {
                        val f = StreamFrame(gen, it)
                        // T3.4 分流：assistant-stream（文本增量）走有界丢最旧；其余结构帧不丢弃
                        if (it.str("type") == "assistant-stream") deltaFrames.send(f)
                        else structuralFrames.send(f)
                    }
                },
                onEnd = { err ->
                    ctx.scope.launch(Dispatchers.Main) { handleStreamEnd(gen, err, sessionId) }
                },
            )
            if (gen != streamGen || intentionalClose) { // 开流期间已被关闭/换代 → 立即收掉
                g.closeStream(stream)
                return@launch
            }
            ws = stream
            // 任务 3.1：并行开宿主级 session/control 投影流，维护队列镜像。
            // 帧只写 queue.items（线程安全 StateFlow），代际守卫丢弃旧流迟到帧；
            // 流错误不打断聊天流（镜像空了仅表现为 dock 消失，重连时随 follow 一起重开）。
            controlWs = g.openStream(
                endpoint = RemoteSpec.SESSION_CONTROL.name,
                args = RemoteSpec.SESSION_CONTROL.wrap(buildJsonObject { }),
                onFrame = { el ->
                    val cur = (el as? JsonObject) ?: return@openStream
                    if (gen == streamGen && !intentionalClose) {
                        queue.applyControlFrame(cur, sessionId)
                        ctx.scope.launch(Dispatchers.Main) {
                            if (gen != streamGen || intentionalClose || reducer?.sessionId != sessionId) return@launch
                            hostMetrics.controlFrame(cur, sessionId)
                            publishStats(reducer)
                            chatBreakdown.value = hostMetrics.breakdown
                        }
                    }
                },
                onEnd = { _ -> /* 静默：控制流独立于聊天流 */ },
            )
            // 收敛到主线程处理，保证 reducer 单线程；帧带代际，旧流迟到帧丢弃
            collectJob = ctx.scope.launch(Dispatchers.Main) {
                while (true) {
                    // T3.4：两路公平收取（select 无偏选择），单消费者保证 reducer 单线程
                    val f = kotlinx.coroutines.selects.select<StreamFrame> {
                        structuralFrames.onReceive { it }
                        deltaFrames.onReceive { it }
                    }
                    if (f.gen != streamGen) continue
                    val cur = reducer ?: continue
                    if (cur.sessionId != sessionId) continue
                    // 任务 3.8：assistant/message 事件旁路收集 (seq → message.id)，动作栏反馈用
                    AssistantActionWire.extractAssistantMessageIds(f.json).forEach { (seq, id) ->
                        assistantMessageIds.value = assistantMessageIds.value + (seq to id)
                    }
                    // 任务 3.2/3.3：同帧透传给 Todo/Goal 投影（独立解析 todo/write、goal/change）
                    goalTodo.observeFrame(f.json)
                    // 任务 3.4：同帧透传给计划模式投影（plan/mode 折叠，含快照 records）
                    planMode.observeFrame(f.json)
                    // 任务 4.3：同帧透传给命令目录（commands/change 空事件 → 软失效重拉）
                    commandCatalog.observeFrame(f.json)
                    // 任务 4.5：同帧透传给定时任务（会话级 schedule/change → 软失效重拉 catalog）
                    schedule.observeFrame(f.json)
                    // T3.4 收敛保证：应用"清草稿"的结构帧（snapshot / 提交 / turn 收束）前，
                    // 排干残留 delta——中间增量丢了也能由最终文本覆盖收敛，防迟到增量顶起草稿
                    if (frameClearsDraft(f.json)) drainDeltas()
                    hostMetrics.followSnapshot(f.json)
                    publish(runCatching { cur.applyFrame(f.json) }
                        .onFailure { e -> chatError.value = AppError(ErrKind.Protocol, "帧解析失败：${e.message}") }
                        .getOrDefault(ApplyResult.NONE))
                    // A8 甲（IMAGE_OFFLOAD）：reducer 的一次性提示桥接 chatNotice → snackbar
                    // （不落 transcript 行，消费即清，重放/快照不重复打扰）
                    cur.transientNotice.value?.let { n ->
                        chatNotice.value = n
                        cur.transientNotice.value = null
                    }
                    // A5：workspace/changes 权威源旁路——事件只带 {turn}，清单在 Host 服务侧，
                    // 在此取走坐标、IO 线程 GET api/changes.summary，回主线程落权威卡。
                    // 拉取失败保持兜底卡（仅工具聚合 + 角标），不打断聊天流。
                    val pending = cur.drainPendingChanges()
                    if (pending.isNotEmpty()) fetchChangesSummaries(g, sessionId, gen, cur, pending)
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
    /**
     * A5：逐坐标拉取 workspace/changes 宣告的 turn 变更清单（IO 线程 GET，回主线程
     * applyChangesSummary 落权威卡并 publish）。代际守卫：旧流迟到响应直接丢弃，
     * reducer 换代后不再写。拉取失败静默（兜底卡维持原样）。
     */
    private fun fetchChangesSummaries(
        g: DshGateway,
        sessionId: String,
        gen: Long,
        cur: SessionReducer,
        pending: Map<Long, Long>,
    ) {
        for ((turn, seq) in pending) {
            ctx.scope.launch(Dispatchers.IO) {
                val body = runCatching { g.changesSummary(sessionId, seq) }.getOrNull() ?: return@launch
                launch(Dispatchers.Main) {
                    // 回到主线程后校验代际 + 仍是同一 reducer 实例（单线程写约定）
                    if (gen != streamGen || intentionalClose) return@launch
                    if (reducer !== cur || cur.sessionId != sessionId) return@launch
                    cur.applyChangesSummary(turn, body)
                    publish(ApplyResult.IMMEDIATE)
                }
            }
        }
    }

    private fun handleStreamEnd(gen: Long, err: String?, sessionId: String) {
        // C2：子智能体只读视图期间父会话 follow 流仍在 —— 视图parentId==会话id 也算"在线"
        val inSubagentView = (ctx.screen.value as? Screen.Subagent)?.parentId == sessionId
        if (gen != streamGen || intentionalClose ||
            (ctx.screen.value != Screen.Chat(sessionId) && !inSubagentView)
        ) return
        if (err == null) {
            // 服务器 end 帧 / 正常收尾：不自动重连
            connState.value = ConnState.Offline
            chatNotice.value = "会话流已结束，请重新进入会话"
            return
        }
        // 任务 0.3：先按 JSON error payload 结构化解析（error.code 字段），解析失败再回退正则分型
        val e = classifyServerPayload(err) ?: classify(Exception(err))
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
        reconnectJob = ctx.scope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl attempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            attempts++
            val stillThere = ctx.screen.value == Screen.Chat(sessionId) ||
                (ctx.screen.value as? Screen.Subagent)?.parentId == sessionId
            if (gen == streamGen && stillThere && !intentionalClose) {
                val g = ctx.holder.gateway ?: return@launch
                closeChatInternal()
                openStream(g, sessionId) // 重连后重新 follow：snapshot 全量重置（reducer 已换新实例）
            }
        }
    }

    /** T3.4：该结构帧是否会清空流式草稿（true → 应用前排干残留 delta）。 */
    private fun frameClearsDraft(json: JsonObject): Boolean {
        if (json.str("type") == "snapshot") return true
        if (json.str("type") != "event") return false
        val evType = (json["event"] as? JsonObject)?.str("type")
        // assistant/message = 提交（最终文本覆盖草稿）；turn/end = 回合收束（清草稿）
        return evType == "assistant/message" || evType == "turn/end"
    }

    /** T3.4：排干 delta 缓冲（丢弃残留增量）。 */
    private fun drainDeltas() {
        while (deltaFrames.tryReceive() != null) { /* 丢弃 */ }
    }

    /** 关闭当前流（不发 end 处理）：取消装配协程、关 ws（发 cancel）、停 collect、排干帧通道。 */
    private fun closeChatInternal() {
        setupJob?.cancel()
        setupJob = null
        ctx.holder.gateway?.closeStream(ws) // fix：cancel 帧带 streamId
        ws = null
        ctx.holder.gateway?.closeStream(controlWs) // 任务 3.1：投影流同关
        controlWs = null
        queue.items.value = emptyList() // 镜像随会话流关闭清空（重连由新 baseline 重建）
        hostMetrics.reset()
        chatStatsSource.value = null
        chatBreakdown.value = null
        queue.opError.value = null
        goalTodo.reset() // 任务 3.2/3.3：todo/goal 投影随会话流关闭清空
        planMode.reset() // 任务 3.4：计划模式投影随会话流关闭清空（重连由快照重建）
        commandCatalog.reset() // 任务 4.3：命令/技能目录随会话流关闭清空（重进会话重拉）
        fileRefs.reset() // 任务 4.2：@ 文件引用候选随会话流关闭清空（重进会话由输入重新触发）
        collectJob?.cancel()
        collectJob = null
        while (structuralFrames.tryReceive() != null) { /* 排干积压 */ }
        drainDeltas()
    }

    internal fun closeChat() {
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
        chatStatsSource.value = null
        queuedCount.value = 0
        olderState.value = OlderState.Idle
        olderAvailable.value = false
        olderCursor.value = -1L
        // 任务 3.8：消息动作栏的会话级状态随会话关闭清空（重进会话由 follow 快照重建）
        assistantMessageIds.value = emptyMap()
        feedbackRatings.value = emptyMap()
        feedbackVersions.value = emptyMap()
        feedbackSeeded = false
        forkInFlight = false
        // 审查修复 A1：这里不再清 screen_is_chat —— openChat 先写标志再 connect→closeChat，
        // 原地清理会把刚写的恢复标志自我覆写，进程死亡恢复永不生效。
        // 标志只在 forgetPairing（配对失效）时清。
    }

    // 任务 0.2：A7 归属启发式 ①（runningToolCallOwner）已删除——审批/追问归属
    // 直接取 $events waterfall 帧顶层的 agentId（= 会话 id，原生 dsh-agent
    // src/types.ts:18 实证），不再按 callId 命中运行中工具行猜测。

    /** 模型选择落地（§14.3）：reducer 记录选择并立即 flush（原 selectModel 内联逻辑，搬为 helper）。 */
    internal fun applyModelSelection(sel: ModelSel) {
        reducer?.setSelection(sel)
        flushNow()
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
        // §1 busy-send（设置「繁忙时的发送行为」）：智能体运行中（chatMeta.running）时的三种策略
        if (chatMeta.value.running) when (UiPrefs.busySend.value) {
            UiPrefs.BusySend.Queue -> {
                // 任务 3.1 真队列：session/prompt mode="queue" 入宿主 inbox（原生 followup 语义），
                // 队列项经 session/control 镜像呈现在 QueueDock，宿主回合边界自行消费
                queue.enqueue(text)
                chatNotice.value = "已加入队列"
                return
            }
            UiPrefs.BusySend.Block -> {
                chatNotice.value = "智能体运行中，本次发送已阻止"
                return
            }
            UiPrefs.BusySend.Append -> { /* 直接追加：走下方 prompt（gateway mode=queue 即追加语义） */ }
        }
        prompt(text, images = images)
    }

    /** 斜杠命令：commands/execute（admission miss → 降级为普通 prompt）。 */
    internal fun executeCommand(line: String) {
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                val res = g.rpc(
                    RemoteSpec.COMMANDS_EXECUTE,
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
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        ctx.scope.launch(Dispatchers.Main) {
            val r = reducer ?: return@launch
            // 乐观项必须在主线程追加（reducer 单线程约定）；重试则原地复活，不新增项。
            // 注：图片不进乐观项/重试链（OutgoingMessage 只带文本），失败重试仅重发文本。
            val id = resendId ?: r.append(text).id
            flushNow()
            runCatching {
                withContext(Dispatchers.IO) {
                    g.rpc(
                        RemoteSpec.SESSION_PROMPT,
                        buildJsonObject {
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
        val g = ctx.holder.gateway ?: return
        val r = reducer ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        if (olderState.value == OlderState.Loading || olderState.value == OlderState.Exhausted) return
        if (!r.olderAvailable()) return
        val before = r.oldestSeq()
        if (before <= 0) return
        olderState.value = OlderState.Loading
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(
                    RemoteSpec.SESSION_PAGE,
                    historyPageRequest(sid, before),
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
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        ctx.scope.launch(Dispatchers.IO) {
            runCatching { g.rpc(RemoteSpec.SESSION_CANCEL, buildJsonObject { put("sessionId", sid) }) }
        }
    }

    // ---- GoalBar 变更动作（任务 3.3）：goals 命名空间 CAS，结果写 chatNotice/chatError ----

    /** 统一包装：ok → 提示文案；失败 → chatError（Server 类，UI 不弹层只落 dock/notice）。 */
    private fun goalAction(label: String, block: ((Boolean, String?) -> Unit) -> Unit) {
        block { ok, err ->
            if (ok) chatNotice.value = label
            else chatError.value = AppError(ErrKind.Server, err ?: "目标操作失败")
        }
    }

    /** 编辑目标文本（goals/edit CAS）。 */
    fun goalEdit(objective: String) = goalAction("目标已更新") { cb -> goalTodo.editGoal(objective, cb) }

    /** 暂停目标（goals/pause）。 */
    fun goalPause() = goalAction("目标已暂停") { cb -> goalTodo.pauseGoal(cb) }

    /** 恢复目标（goals/resume）。 */
    fun goalResume() = goalAction("目标已恢复") { cb -> goalTodo.resumeGoal(cb) }

    /** 清除目标（goals/clear，UI 已做二次确认）。 */
    fun goalClear() = goalAction("目标已清除") { cb -> goalTodo.clearGoal(cb) }

    // ---- 图片附件（S3.6 §14.4 接收端）----

    /**
     * 读回一张图片（rpc "session/attachment"，PLAN-05）：value = {attachment:{…}, data:"<base64>"}；
     * 解码后的 Bitmap 交给 UI 层的 ImageCache（vm.imageCache）缓存。@return null = 加载失败（UI 显示失败态）。
     */
    suspend fun readAttachmentBitmap(att: ChatItem.AttachmentImage): Bitmap? = withContext(Dispatchers.IO) {
        val g = ctx.holder.gateway ?: return@withContext null
        val sid = when (val s = ctx.screen.value) {
            is Screen.Chat -> s.sessionId
            // C2 收尾：只读子智能体视图同样经 gateway 读回附件（attachmentId 归属子会话）
            is Screen.Subagent -> s.childId
            else -> return@withContext null
        }
        runCatching {
            val res = g.rpc(
                RemoteSpec.SESSION_ATTACHMENT,
                buildJsonObject {
                    put("sessionId", sid)
                    putJsonObject("attachment") {
                        put("attachmentId", att.attachmentId)
                        put("mediaType", att.mediaType)
                        put("bytes", att.bytes)
                        put("width", att.width)
                        put("height", att.height)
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
}
