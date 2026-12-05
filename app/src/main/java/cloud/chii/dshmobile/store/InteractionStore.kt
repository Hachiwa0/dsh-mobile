package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.InteractionsClient
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ErrKind
import cloud.chii.dshmobile.domain.PendingInteraction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/**
 * T3.1 搬移：审批/追问交互流（InteractionStore）—— $events 流、审批/追问队列、
 * T3.2：待交互队列实例化——本 Store 持有自己的 pending MutableStateFlow（原
 * object InteractionCenter 全局单例已删除），语义/时机不变。
 * 代码自 AppViewModel 原样搬移，不改时序/调度；归属启发式 ②（恰一个运行中顶层会话）
 * 经构造参数回调指向 SessionListStore。
 */
internal class InteractionStore(
    private val ctx: StoreContext,
    private val chat: ChatStore,
    /** A7 归属启发式 ②：恰有一个运行中的顶层会话 → 归它（否则 null）。 */
    private val singleRunningSession: () -> String?,
) {

    /** 审批/追问提交中的 eventId 集合（§14.1/§14.2：提交中整卡禁用）。 */
    val interactionBusy = MutableStateFlow<Set<String>>(emptySet())

    /**
     * 待交互队列（T3.2 实例化，原 InteractionCenter.pending）：切走会话不丢审批；
     * closeInteractions 不清空（§14.7：重开流后按 eventId 去重）。
     */
    val pending = MutableStateFlow<Map<String, PendingInteraction>>(emptyMap())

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
     * A7 归属启发式（集成修正）：waterfall payload 无 sessionId（agentId ≠ 会话 id）。
     * ① request.callId 命中当前打开会话运行中的工具行 → 归该会话；
     * ② 恰有一个运行中的顶层会话 → 归它；
     * ③ 否则 null —— 行徽标不显示（宁可缺省不误标）。
     */
    private fun resolveInteractionSession(request: JsonObject?): String? {
        val callId = request?.str("callId")
        if (callId != null) {
            chat.runningToolCallOwner(callId)?.let { return it }
        }
        return singleRunningSession()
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
                    ctx.scope.launch(Dispatchers.Main) {
                        // A7：waterfall 不带 sessionId（对标 dsh-user-approval ApprovalRequestEvent=
                        // {agent,toolName,callId,…}，agentId 是 Agent 身份不是会话 id）——
                        // 归属用启发式：callId 命中打开会话的运行中工具行 → 该会话；
                        // 否则恰有一个运行中的顶层会话 → 归它；再不行 null（行徽标不显示，不误标）。
                        pending.value = pending.value + (eventId to PendingInteraction(eventId, event, agentId, request, sessionId = resolveInteractionSession(request)))
                    }
                }
            },
            onCancel = { eventId ->
                ctx.scope.launch(Dispatchers.Main) { settle(eventId) }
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

    /** T3.2：解除配对时清空本实例队列（原 InteractionCenter.clearAll，时机不变）。 */
    internal fun clearPending() { pending.value = emptyMap() }

    internal fun closeInteractions() {
        interactionsRetry?.cancel()
        interactionsRetry = null
        interactionsClient?.close()
        interactionsClient = null
        interactionBusy.value = emptySet()
        // 注意：pending 不清空（§14.7 全局队列；重开流后按 eventId 去重）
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
                onSuccess = { settle(eventId) },
                onFailure = { e ->
                    chat.chatError.value = AppError(ErrKind.Server, "应答失败，可重试（${e.message ?: "网络错误"}）") // 失败回滚：卡片保留可再点（§14.1）
                },
            )
        }
    }
}
