package cloud.chii.dshmobile.data

import cloud.chii.dshmobile.data.RemoteSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * `$events` 第二条 mux 流客户端（S3.5；PLAN-05 + 修改计划-v2 §14.1/§14.7）。
 * 线格式（DSH dsh-api-gateway/src/stream-protocol.ts 实证）：
 *  - open: {endpoint:"$events", payload:{args:{}}}；
 *  - item: {type:"ready",clientId,host} | {type:"emit",event,args}
 *          | {type:"waterfall",event,eventId,agentId,request} | {type:"cancel",eventId}；
 *  - 应答：unary `$events/result`，args 按名直传 {clientId,eventId,outcome}
 *          （exactKeys 校验，禁止多带字段）；outcome = {kind:"result", value:…}。
 *  - 断线重开由调用方负责（AppViewModel.startInteractions 的退避重连）。
 */
class InteractionsClient(private val gateway: DshGateway) {

    private var stream: MuxStream? = null

    /** 本次连接代际的身份（ready 帧下发）；result RPC 必须携带以关联到本条流。 */
    @Volatile
    var clientId: String? = null
        private set

    /**
     * 打开（或重开）事件流。回调可能在 OkHttp 线程触发，调用方自行收敛线程。
     * 任务 4.1：新增 [onEmit] —— 同一条 $events mux 流上的 emit 帧
     * （{type:"emit",event,args:[…]}，dsh-api-gateway/src/stream-protocol.ts
     * RemoteEventEmitFrame）原来被丢弃，现在按事件名分发给调用方
     * （api-session 事件组 四个事件在 Host 侧白名单内自动转发，无需额外订阅注册）。
     * @return 流句柄（调用方可 cancel）。
     */
    fun open(
        onWaterfall: (event: String, eventId: String, agentId: String?, request: JsonObject?) -> Unit,
        onCancel: (eventId: String) -> Unit,
        onEmit: (event: String, args: JsonArray) -> Unit = { _, _ -> },
        onEnd: (error: String?) -> Unit,
    ): MuxStream {
        close()
        clientId = null // 新代际必须等新的 ready 帧
        return gateway.openStream(
            endpoint = RemoteSpec.EVENTS_STREAM.name,
            args = RemoteSpec.EVENTS_STREAM.wrap(buildJsonObject { }), // REMOTE_EVENT_STREAM_PAYLOAD = {args:{}}
            onFrame = { el ->
                val m = el as? JsonObject ?: return@openStream
                when (m.str("type")) {
                    "ready" -> clientId = m.str("clientId")
                    "waterfall" -> {
                        val eventId = m.str("eventId") ?: return@openStream
                        val event = m.str("event") ?: return@openStream
                        onWaterfall(event, eventId, m.str("agentId"), m["request"].obj())
                    }
                    "cancel" -> m.str("eventId")?.let(onCancel)
                    "emit" -> {
                        // 任务 4.1：emit 帧（api-session 事件组 等转发白名单事件）→ 按名分发
                        val event = m.str("event") ?: return@openStream
                        val arr = m["args"] as? JsonArray ?: return@openStream
                        onEmit(event, arr)
                    }
                }
            },
            onEnd = onEnd,
        ).also { stream = it }
    }

    /** 主动关闭（重新配对/退出时）：发 cancel（带 streamId）后关 WS。 */
    fun close() {
        gateway.closeStream(stream)
        stream = null
    }

    /**
     * 应答一次 waterfall：outcome = {kind:"result", value:…}。
     * - 审批 value："allowed-once" | "rejected"（§14.1）；
     * - 追问 value：{"answers":[…]}（§14.2，与 Web dsh-client-ui-user-questions 同构）。
     * @return Result：failure = 无 clientId（尚未 ready）或 rpc 失败；调用方保留卡片可重试，
     *         不 settle（T3.3：错误不再吞掉，类型化透传给 InteractionStore → UI）。
     */
    fun result(eventId: String, value: JsonElement): Result<Unit> {
        val cid = clientId
            ?: return Result.failure(IllegalStateException("事件流尚未就绪（无 clientId）"))
        return try {
            gateway.rpc(
                RemoteSpec.EVENTS_RESULT,
                buildJsonObject {
                    put("clientId", cid)
                    put("eventId", eventId)
                    putJsonObject("outcome") {
                        put("kind", "result")
                        put("value", value)
                    }
                },
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e) // T3.3：不吞错——透传给调用方
        }
    }

    /** 拒绝式应答（追问卡的「取消」）：outcome = {kind:"rejected", error:{name,message}}，释放 Host 端 waterfall。 */
    fun reject(eventId: String, message: String): Result<Unit> {
        val cid = clientId
            ?: return Result.failure(IllegalStateException("事件流尚未就绪（无 clientId）"))
        return try {
            gateway.rpc(
                RemoteSpec.EVENTS_RESULT,
                buildJsonObject {
                    put("clientId", cid)
                    put("eventId", eventId)
                    putJsonObject("outcome") {
                        put("kind", "rejected")
                        putJsonObject("error") {
                            put("name", "client-cancelled")
                            put("message", message)
                        }
                    }
                },
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e) // T3.3：不吞错——透传给调用方
        }
    }
}
