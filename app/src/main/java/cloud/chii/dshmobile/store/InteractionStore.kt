package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.InteractionsClient
import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ErrKind
import cloud.chii.dshmobile.domain.PendingInteraction
import cloud.chii.dshmobile.domain.mergePendingKindBySession
import cloud.chii.dshmobile.domain.pendingKindBySession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.random.Random

/**
 * T3.1 搬移：审批/追问交互流（InteractionStore）—— $events 流、审批/追问队列、
 * T3.2：待交互队列实例化——本 Store 持有自己的 pending MutableStateFlow（原
 * object InteractionCenter 全局单例已删除），语义/时机不变。
 * 任务 0.2（修审批归属）：删除旧三层归属启发式（callId 命中/唯一运行会话/缺省 null）。
 * 原生实证（~/.local/dsh-global/…/@deepseek-ai/dsh-agent/src/types.ts:18
 * `readonly id: SessionId`）：agentId 就是会话 id；dsh-api-session-controller
 * state/controller.ts pendingInput 也按 agentId===sessionId 比对。
 * 因此 $events waterfall 帧（dsh-api-gateway stream-protocol.ts RemoteEventInvocationFrame
 * = {type:"waterfall",event,eventId,agentId,request}）顶层的 agentId 直接作为归属会话 id。
 * 本 Store 另持 session/state rpc 的权威快照（SessionRemoteState），驱动会话行徽标与运行态。
 */
internal class InteractionStore(
    private val ctx: StoreContext,
    private val chat: ChatStore,
    // 任务 4.1：$events emit 帧里的 api-session 事件组 会话列表事件透传给 SessionListStore
    // （透传模式同 ChatStore → GoalTodoStore/QueueStore；事件解析投影在 SessionListStore 侧）
    private val sessionList: SessionListStore,
) {

    /** 审批/追问提交中的 eventId 集合（§14.1/§14.2：提交中整卡禁用）。 */
    val interactionBusy = MutableStateFlow<Set<String>>(emptySet())

    /**
     * 待交互队列（T3.2 实例化，原 InteractionCenter.pending）：切走会话不丢审批；
     * closeInteractions 不清空（§14.7：重开流后按 eventId 去重）。
     */
    val pending = MutableStateFlow<Map<String, PendingInteraction>>(emptyMap())

    /**
     * 权威会话状态快照（任务 0.2）：session/state rpc 返回的 SessionState
     * {cursor, active, running, queue, pendingInput}（dsh-api-session-controller
     * src/types.ts:611-621），按 sessionId 存最近一次读取结果。
     * 订阅方式（指导书 B4 收尾）：session/observeState 为 mux 流式订阅
     * （原生 @Remote({mode:'stream'})，帧 = 完整 SessionState 全量替换），
     * 经 DshGateway.openStream 订阅，与 session/follow 同构（streamGen 代际守卫 +
     * 指数退避重连，复用既有模式不新造）；打开会话时另拉一次 session/state 作
     * 流建立前的首帧兜底，不再做 15s 轮询（徽标/运行态实时随流更新）。
     */
    val sessionStates = MutableStateFlow<Map<String, SessionRemoteState>>(emptyMap())

    // ---- $events 审批/追问流（S3.5 §14.1/§14.7：全局层，放在会话之外，切走会话不丢）----
    private var interactionsClient: InteractionsClient? = null
    private var interactionsRetry: Job? = null
    private var interactionsAttempts = 0

    /**
     * 打开（或重开）$events 流；断线由本方法内的退避循环重开（PLAN-05：断线由调用方重开）。
     * 与 session/follow 相互独立：切会话/重连 follow 不影响本流。
     */
    fun startInteractions() {
        val g = ctx.holder.gateway ?: return
        interactionsRetry?.cancel()
        interactionsRetry = null
        interactionsAttempts = 0
        openInteractions(g)
    }

    /**
     * 会话归属解析（任务 0.2）：waterfall payload 无 sessionId，但 mux 帧顶层的 agentId
     * 就是会话 id（dsh-agent/src/types.ts:18 `Agent.id: SessionId`）——直接采用，
     * 不再做任何启发式兜底；拿不到 agentId 时返回 null（徽标缺省，不误标）。
     * 独立成纯函数便于单测（InteractionAttributionTest）。
     */
    internal fun attributionSessionId(agentId: String?): String? = agentId?.takeIf { it.isNotBlank() }

    private fun openInteractions(g: DshGateway) {
        // fix：开新流前先关旧流（cancel+close），防双活 client 泄漏旧 WS
        interactionsClient?.close()
        val client = InteractionsClient(g)
        interactionsClient = client
        client.open(
            onWaterfall = { event, eventId, agentId, request ->
                // OkHttp 线程 → 收敛主线程；只收审批/追问两种（§14.7：先挂起，不折叠进消息流）
                if (event == "approval/request" || event == "user-questions/request") {
                    ctx.scope.launch(Dispatchers.Main) {
                        // 任务 0.2：归属直接取 waterfall 帧顶层 agentId（= 会话 id，见类注释）。
                        pending.value = pending.value + (eventId to PendingInteraction(eventId, event, agentId, request, sessionId = attributionSessionId(agentId)))
                    }
                }
            },
            onCancel = { eventId ->
                ctx.scope.launch(Dispatchers.Main) { settle(eventId) }
            },
            // 任务 4.1：api-session 事件组 emit 事件 → 会话列表实时投影（白名单见 SESSION_LIST_EVENTS）
            onEmit = { event, args ->
                // 任务 4.5：宿主 schedule/changed（emit、空 payload，remote-events.ts:56 转发白名单）
                // → 定时任务 catalog 软失效重拉（store 未拉过清单时忽略，不为旁观用户付流量）
                if (event == "schedule/changed") {
                    ctx.scope.launch(Dispatchers.Main) { chat.schedule.onHostChanged() }
                }
                if (event in SESSION_LIST_EVENTS) {
                    ctx.scope.launch(Dispatchers.Main) {
                        sessionList.onRemoteSessionEvent(event, args)
                        // status 事件同步纠正已观察会话的权威 running（与 observeState 长流
                        // "先到为准互相覆盖"：两边都是 Host 权威事实，乱序一次可接受）
                        if (event == "api-session/status") {
                            val sid = (args.getOrNull(0) as? JsonPrimitive)?.content ?: return@launch
                            val running = (args.getOrNull(1) as? JsonPrimitive)?.content == "true"
                            val cur = sessionStates.value[sid] ?: return@launch
                            sessionStates.value = sessionStates.value + (sid to cur.copy(running = running))
                        }
                    }
                }
            },
            onEnd = { _ ->
                ctx.scope.launch(Dispatchers.Main) { scheduleInteractionsRetry(g) }
            },
        )
    }

    /** 指数退避重开（0.5s → 10s + 抖动，口径同 follow 重连 §8.1）；换网关（重新配对）后不再重开。 */
    private fun scheduleInteractionsRetry(g: DshGateway) {
        if (ctx.holder.gateway !== g || interactionsRetry?.isActive == true) return
        interactionsRetry = ctx.scope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl interactionsAttempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            interactionsAttempts++
            if (ctx.holder.gateway === g) openInteractions(g)
        }
    }

    /** T3.2：标记已结算（原 InteractionCenter.settle）。 */
    private fun settle(eventId: String) { pending.value = pending.value - eventId }

    // ---- 权威状态源：session/state 一次性拉取（首帧兜底） + session/observeState 长流（B4）----
    // 参数结构（原生 dsh-api-session-controller/src/index.ts `@Remote state(request:
    // SessionStateRequest)` / `@Remote({mode:'stream'}) observeState(request, signal)`）：
    // args 按参数名 request 包装 = {"request":{"sessionId":…}}，与 session/follow 信封同构。

    /** 当前观察守卫（打开会话 → 拉一次 + observeState 长流；切走/关流即停）。 */
    private var stateWatchJob: Job? = null

    /** observeState mux 流句柄（B4）；代际守卫防旧流迟到帧/迟到 onEnd 串扰。 */
    private var stateStream: MuxStream? = null

    /**
     * 状态流代际号（口径同 ChatStore.streamGen）：每次重开 observeState 同步自增；
     * 帧/迟到 onEnd 闭包捕获自己的 gen，处理前校验 gen==stateStreamGen 才生效。
     */
    @Volatile
    private var stateStreamGen = 0L

    /** 状态流退避重连协程（口径同 $events 流 scheduleInteractionsRetry）。 */
    private var stateRetryJob: Job? = null
    private var stateAttempts = 0

    /**
     * 拉一次指定会话的权威状态并写入 [sessionStates]（首帧兜底：observeState 流建立前
     * 徽标不留空白）；失败静默（徽标回退 session/list 的旧值，不打断 UI）。
     */
    fun refreshSessionState(sessionId: String) {
        val g = ctx.holder.gateway ?: return
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.SESSION_STATE, buildJsonObject {
                    put("sessionId", sessionId)
                })
            }.onSuccess { result ->
                val state = parseSessionStateValue(result["value"], sessionId) ?: return@onSuccess
                // 网关可能已切换（重新配对）：过期结果丢弃
                if (ctx.holder.gateway === g) {
                    sessionStates.value = sessionStates.value + (sessionId to state)
                }
            }
        }
    }

    /**
     * 跟随 session/follow 生命周期接入权威状态（指导书 B4 收尾）：
     * 打开会话时拉一次 session/state 作首帧兜底，再开一条 session/observeState 长流
     * （与 session/follow 同构：代际守卫 + 指数退避重连；审批应答成功后另有即时刷新，
     * 见 answerInteraction）。重复调用自动切换到新会话。
     */
    /** 任务 0.2：徽标合并流——waterfall agentId 实时归属优先，权威 pendingInput 补齐（重启后错过的请求）。 */
    val pendingKindsBySession: Flow<Map<String, String>> = combine(
        pending.map { pendingKindBySession(it) },
        sessionStates.map { states -> states.mapValues { it.value.pendingInput } },
    ) { waterfall, remote -> mergePendingKindBySession(waterfall, remote) }

    /** 任务 0.2：会话运行态权威覆盖（observeState/state 的 running）；已观察过的会话才出现。 */
    val runningOverride: Flow<Map<String, Boolean>> =
        sessionStates.map { states -> states.mapValues { it.value.running } }

    fun watchSessionState(sessionId: String) {
        // 先收掉旧流/旧重连（口径同 ChatStore.connect → closeChat）
        stateWatchJob?.cancel()
        stateRetryJob?.cancel()
        stateRetryJob = null
        ctx.holder.gateway?.closeStream(stateStream)
        stateStream = null
        val g = ctx.holder.gateway ?: return
        refreshSessionState(sessionId) // 首帧兜底：流建立前徽标不留空白
        val gen = ++stateStreamGen
        stateAttempts = 0
        stateStream = g.openStream(
            endpoint = RemoteSpec.SESSION_OBSERVE_STATE.name,
            args = RemoteSpec.SESSION_OBSERVE_STATE.wrap(buildJsonObject {
                put("sessionId", sessionId)
            }),
            onFrame = { el ->
                // OkHttp 线程 → 解析后收敛主线程落状态（reducer 式单线程写约定）
                val state = parseSessionStateValue(el, sessionId) ?: return@openStream
                ctx.scope.launch(Dispatchers.Main) {
                    // 代际守卫：旧流迟到帧不落状态（fix 同 ChatStore）
                    val next = applyStateFrame(
                        current = sessionStates.value,
                        frameGen = gen,
                        liveGen = stateStreamGen,
                        gatewayMatches = ctx.holder.gateway === g,
                        state = state,
                    ) ?: return@launch
                    sessionStates.value = next
                }
            },
            onEnd = { _ ->
                // 断线退避重连（口径同 $events 流）；换会话/换网关/意图关闭则不重开
                ctx.scope.launch(Dispatchers.Main) { scheduleStateRetry(g, sessionId, gen) }
            },
        )
    }

    /**
     * observeState 流断线后的指数退避重开（0.5s → 10s + 抖动，口径同 follow/$events 重连）；
     * 换网关（重新配对）、换代（切走会话）或已停止观察时不再重开。
     */
    private fun scheduleStateRetry(g: DshGateway, sessionId: String, gen: Long) {
        if (ctx.holder.gateway !== g || gen != stateStreamGen || stateRetryJob?.isActive == true) return
        stateRetryJob = ctx.scope.launch(Dispatchers.Main) {
            val backoff = (500L * (1L shl stateAttempts.coerceAtMost(5))).coerceAtMost(10_000L)
            delay(backoff + Random.nextLong(200))
            stateAttempts++
            if (ctx.holder.gateway === g && gen == stateStreamGen) {
                // 重开新代际：closeStream 旧句柄后按同一会话重建（stateStreamGen 自增换代）
                g.closeStream(stateStream)
                stateStream = null
                watchSessionState(sessionId)
            }
        }
    }

    /** 停止权威状态观察（关闭会话/断开配对时）：换代作废旧流迟到帧 + 关流 + 停重连。 */
    fun stopSessionStateWatch() {
        stateWatchJob?.cancel()
        stateWatchJob = null
        stateRetryJob?.cancel()
        stateRetryJob = null
        stateStreamGen++ // 换代：在途帧/迟到 onEnd 全部作废
        ctx.holder.gateway?.closeStream(stateStream)
        stateStream = null
    }

    /** T3.2：解除配对时清空本实例队列（原 InteractionCenter.clearAll，时机不变）。 */
    internal fun clearPending() {
        pending.value = emptyMap()
        sessionStates.value = emptyMap() // 权威快照随网关一起失效
        stopSessionStateWatch()
    }

    internal fun closeInteractions() {
        interactionsRetry?.cancel()
        interactionsRetry = null
        interactionsClient?.close()
        interactionsClient = null
        interactionBusy.value = emptySet()
        stopSessionStateWatch() // follow 关闭即停权威状态观察（observeState 流随关）
        // 注意：pending 不清空（§14.7 全局队列；重开流后按 eventId 去重）
    }

    /**
     * 审批应答（§14.1）：outcome value = "allowed-once" | "rejected"；成功后 settle。
     * wire 事实（任务 3.6 核实）：ApprovalOutcome 封闭联合只有这四个值
     * （dsh-user-approval/src/types.ts:34），交互通道没有"始终允许"——见 ApprovalCard.kt 注释。
     * value 组包收敛到 [approvalOutcomeValue] 纯函数，供 ApprovalWireTest 直接断言。
     */
    fun answerApproval(eventId: String, allowed: Boolean) {
        answerInteraction(eventId, approvalOutcomeValue(allowed))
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
            chat.chatError.value = AppError(ErrKind.Server, "交互通道未就绪，请稍后重试")
            return
        }
        ctx.scope.launch(Dispatchers.Main) {
            interactionBusy.value = interactionBusy.value + eventId
            // T3.3：类型化错误透传（Result），失败不再吞掉——走既有 chatError 通道提示可重试
            val res = withContext(Dispatchers.IO) {
                if (value != null) client.result(eventId, value)
                else client.reject(eventId, rejectedMessage ?: "cancelled")
            }
            interactionBusy.value = interactionBusy.value - eventId
            res.fold(
                onSuccess = {
                    // 先取归属再 settle（settle 会把 eventId 移出队列）
                    val sid = pending.value[eventId]?.sessionId
                    settle(eventId)
                    // 任务 0.2：应答成功后立即刷新该会话权威状态（pendingInput 应消失 → 徽标即时消退）
                    sid?.let { refreshSessionState(it) }
                },
                onFailure = { e ->
                    chat.chatError.value = AppError(ErrKind.Server, "应答失败，可重试（${e.message ?: "网络错误"}）") // 失败回滚：卡片保留可再点（§14.1）
                },
            )
        }
    }
}

/**
 * 解析 observeState / session/state 的 SessionState 值对象为安卓侧投影（B4 纯函数，可单测）。
 * 原生帧 item value 即 SessionState 本体（全量替换语义，无包裹层）：
 * {cursor,active,running,queue,pendingInput:["approval"|"question"|"other",…]}。
 * 非 JsonObject 或缺 running 字段返回 null（调用方丢弃该帧）。
 */
internal fun parseSessionStateValue(v: JsonElement?, sessionId: String): SessionRemoteState? {
    val obj = v as? JsonObject ?: return null
    val running = (obj["running"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return null
    val kinds = (obj["pendingInput"] as? JsonArray)
        .orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    return SessionRemoteState(sessionId = sessionId, running = running, pendingInput = kinds)
}

/**
 * 代际守卫落状态（B4 纯函数，供单测断言「旧代帧不落状态」）：
 * 帧代际不等于当前代际、或网关已切换（重新配对）→ 返回 null（丢弃）；
 * 否则返回全量替换后的 sessionStates 映射。
 */
internal fun applyStateFrame(
    current: Map<String, SessionRemoteState>,
    frameGen: Long,
    liveGen: Long,
    gatewayMatches: Boolean,
    state: SessionRemoteState,
): Map<String, SessionRemoteState>? {
    if (frameGen != liveGen || !gatewayMatches) return null
    return current + (state.sessionId to state)
}

/**
 * 审批应答 outcome value 的唯一组包点（任务 3.6 提纯）：
 *  - 允许 → "allowed-once"（一次性授权，服务端唯一 grant，dsh-user-approval/src/index.ts:238）；
 *  - 拒绝 → "rejected"。
 * 顶层纯函数便于单测对 wire 字面量断言（ApprovalWireTest）；[$events] 应答帧的外层包装
 * （{clientId,eventId,outcome:{kind:"result",value}}）在 InteractionsClient.result 组装，
 * exactKeys 严禁多带字段（InteractionsClient.kt 头注释）。
 */
internal fun approvalOutcomeValue(allowed: Boolean): JsonPrimitive =
    JsonPrimitive(if (allowed) "allowed-once" else "rejected")

/**
 * 任务 4.1：$events emit 帧消费白名单（逐字对照原生转发白名单
 * dsh-api-remotes/src/remote-events.ts API_REMOTE_FORWARDED_EVENTS 中的
 * api-session/{added,removed,status,activity} 四条；emit 模式事件由 Host
 * 自动转发到每条 $events 代际，安卓侧只需按名消费，无订阅注册动作）。
 */
internal val SESSION_LIST_EVENTS = setOf(
    "api-session/added",
    "api-session/removed",
    "api-session/status",
    "api-session/activity",
)

/**
 * session/state 权威快照的安卓侧投影（任务 0.2；原生 SessionState 子集）：
 *  - running：会话是否在跑（会话行 StateDot 绿点的权威来源）；
 *  - pendingInput：挂起的 Remote 请求 kind（"approval"|"question"|"other"，原生
 *    SessionPendingInput）——会话行「等待审批/等待回答」徽标的权威来源之一。
 */
data class SessionRemoteState(
    val sessionId: String,
    val running: Boolean,
    val pendingInput: List<String>,
)
