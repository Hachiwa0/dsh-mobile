package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.InteractionsClient
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.data.obj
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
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
     * 订阅方式：session/observeState 为 mux 流式订阅（原生 @Remote{mode:'stream'}），
     * 现有 mux 网关（DshGateway.openStream）通用支持；但徽标/运行态只需周期性权威值，
     * 故按事件驱动接入：打开会话（follow 建立时）拉一次 + 轻量轮询 + 应答后即时刷新，
     * 不为每个会话行维持一条 observeState 长流（避免 N 条 WS 逻辑流开销）。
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
                        // status 事件同步纠正已拉过快照会话的权威 running（与 session/state
                        // 轮询"先到为准互相覆盖"：两边都是 Host 权威事实，乱序一次可接受）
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

    // ---- 权威状态源：session/state rpc（任务 0.2）----
    // 参数结构（原生 dsh-api-session-controller/src/index.ts `@Remote state(request:
    // SessionStateRequest)`）：args 按参数名 request 包装 = {"request":{"sessionId":…}}；
    // 与现有 session/cancel 调用同构（DshGateway.rpc 的 payload.args 包装不动）。

    /** 当前轮询守卫（打开会话 → 拉一次 + 15s 轻轮询；切走/关流即停）。 */
    private var stateWatchJob: Job? = null

    /**
     * 拉一次指定会话的权威状态并写入 [sessionStates]；失败静默（徽标回退
     * session/list 的旧值，不打断 UI）。
     */
    fun refreshSessionState(sessionId: String) {
        val g = ctx.holder.gateway ?: return
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.SESSION_STATE, buildJsonObject {
                    put("sessionId", sessionId)
                })
            }.onSuccess { result ->
                val v = result["value"].obj() ?: return@onSuccess
                val kinds = (v["pendingInput"] as? kotlinx.serialization.json.JsonArray)
                    .orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
                val state = SessionRemoteState(
                    sessionId = sessionId,
                    running = v.bool("running") == true,
                    pendingInput = kinds,
                )
                // 网关可能已切换（重新配对）：过期结果丢弃
                if (ctx.holder.gateway === g) {
                    sessionStates.value = sessionStates.value + (sessionId to state)
                }
            }
        }
    }

    /**
     * 跟随 session/follow 生命周期接入权威状态（任务 0.2）：
     * 打开会话时拉一次，之后 15s 轻轮询兜底（observeState 长流暂不接，见 sessionStates 注释；
     * 审批应答成功后另有即时刷新，见 answerInteraction）。重复调用自动切换到新会话。
     */
    /** 任务 0.2：徽标合并流——waterfall agentId 实时归属优先，session/state 权威 pendingInput 补齐（重启后错过的请求）。 */
    val pendingKindsBySession: Flow<Map<String, String>> = combine(
        pending.map { pendingKindBySession(it) },
        sessionStates.map { states -> states.mapValues { it.value.pendingInput } },
    ) { waterfall, remote -> mergePendingKindBySession(waterfall, remote) }

    /** 任务 0.2：会话运行态权威覆盖（session/state 的 running）；已拉过快照的会话才出现。 */
    val runningOverride: Flow<Map<String, Boolean>> =
        sessionStates.map { states -> states.mapValues { it.value.running } }

    fun watchSessionState(sessionId: String) {
        stateWatchJob?.cancel()
        refreshSessionState(sessionId) // 打开即拉一次
        stateWatchJob = ctx.scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(15_000)
                refreshSessionState(sessionId)
            }
        }
    }

    /** 停止权威状态轮询（关闭会话/断开配对时）。 */
    fun stopSessionStateWatch() {
        stateWatchJob?.cancel()
        stateWatchJob = null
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
        stopSessionStateWatch() // follow 关闭即停权威状态轮询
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
