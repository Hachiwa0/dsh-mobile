package cloud.chii.dshmobile.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

class GatewayException(val code: String?, message: String) : Exception(message)

data class PairResult(val ok: Boolean, val message: String)

/**
 * 一条 mux 逻辑流的句柄：mux cancel 帧必须带 streamId（服务端按 id 定位逻辑流），
 * 调用方持句柄整体关闭，避免只关 WS 不发 cancel 造成服务端流悬挂。
 */
class MuxStream internal constructor(val id: String, val ws: WebSocket)

/**
 * 经 dsh-remote-gate 调用现有 DSH API 的客户端（协议真源：DESIGN-v0.4.md 附录 A）。
 * - 配对：GET /?t=<token> → 302 + Set-Cookie dg_token（客户端只见 dg_token，永不接触 dsh-auth-*）。
 * - Unary：POST /api/<ns>/<m>，信封 {type:'client-request', rpcId, method, payload:{args}}；
 *   args 必须按 typert 描述符以参数名包装（_request / request）。
 * - mux：WSS /api/remote.mux，open{streamId,endpoint,payload:{args}} → item/error/end。
 */
class DshGateway(@Volatile var baseUrl: String, @Volatile var dgToken: String) {

    private val json = Json
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS) // §5.8：WS 心跳，半开连接 20s 内暴露
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val base: String get() = baseUrl.trimEnd('/')

    /** 配对：换 dg_token 并用 session/list 验证。 */
    fun pair(token: String): PairResult {
        val req = Request.Builder()
            .url("$base/?t=" + URLEncoder.encode(token, "UTF-8"))
            .get()
            .build()
        http.newCall(req).execute().use { res ->
            val dg = res.headers("Set-Cookie").firstNotNullOfOrNull { c ->
                Regex("dg_token=([^;\\s]+)").find(c)?.groupValues?.get(1)
            }
            if (dg.isNullOrBlank()) {
                return PairResult(false, "配对失败：HTTP ${res.code}，未收到 dg_token（检查地址与令牌）")
            }
            dgToken = dg
            return try {
                rpc("session/list", buildJsonObject { putJsonObject("_request") { } })
                PairResult(true, "配对成功")
            } catch (e: Exception) {
                PairResult(false, "Cookie 已获取但验证失败：${e.message}")
            }
        }
    }

    /** Unary RPC：返回信封 result（ok:true 已保证），失败抛 GatewayException。 */
    fun rpc(method: String, args: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("type", "client-request")
            put("rpcId", UUID.randomUUID().toString())
            put("method", method)
            putJsonObject("payload") { putJsonObject("args") { args.forEach { (k, v) -> put(k, v) } } }
        }.toString()
        val req = Request.Builder()
            .url("$base/api/$method")
            .header("Cookie", "dg_token=$dgToken")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            if (res.code == 401) throw GatewayException("gateway/unauthorized", "网关令牌无效，请重新配对")
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw GatewayException(null, "HTTP ${res.code}: ${text.take(160)}")
            val obj = json.parseToJsonElement(text).jsonObject
            val result = obj["result"].obj()
                ?: throw GatewayException(null, "响应缺少 result：${text.take(160)}")
            val ok = (result["ok"] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull ?: false
            if (!ok) {
                val err = result["error"].obj()
                throw GatewayException(
                    err?.get("code")?.jsonPrimitive?.contentOrNull,
                    err?.get("message")?.jsonPrimitive?.contentOrNull ?: "业务错误",
                )
            }
            return result
        }
    }

    /**
     * 打开一条 mux 逻辑流。回调在 OkHttp 线程；onEnd(error=null) 表示正常收尾。
     * error 帧透传 code（格式 "code: message"，调用方按 "gateway/" 前缀分型）。
     * @return 流句柄（含 streamId，供 closeStream 发 cancel 帧）。
     */
    fun openStream(
        endpoint: String,
        args: JsonObject,
        onFrame: (kotlinx.serialization.json.JsonElement) -> Unit,
        onEnd: (error: String?) -> Unit,
    ): MuxStream {
        val wsBase = base.replace("https://", "wss://").replace("http://", "ws://")
        val streamId = "s-" + UUID.randomUUID().toString().take(8)
        val req = Request.Builder()
            .url("$wsBase/api/remote.mux")
            .header("Cookie", "dg_token=$dgToken")
            .build()
        val socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val open = buildJsonObject {
                    put("type", "open")
                    put("streamId", streamId)
                    put("endpoint", endpoint)
                    putJsonObject("payload") { putJsonObject("args") { args.forEach { (k, v) -> put(k, v) } } }
                }.toString()
                ws.send(open)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val m = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                if (m["streamId"]?.jsonPrimitive?.contentOrNull != streamId) return
                when (m["type"]?.jsonPrimitive?.contentOrNull) {
                    "item" -> m["value"]?.let(onFrame)
                    "error" -> {
                        val err = m["error"].obj()
                        val code = err?.get("code")?.jsonPrimitive?.contentOrNull
                        val msg = err?.get("message")?.jsonPrimitive?.contentOrNull ?: "流错误"
                        onEnd(if (code.isNullOrBlank()) msg else "$code: $msg") // 透传 code
                    }
                    "end" -> onEnd(null)
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) = onEnd(null)
            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) =
                onEnd(t.message ?: "连接失败")
        })
        return MuxStream(streamId, socket)
    }

    /** 主动关闭：先发 mux cancel（带 streamId）再正常关 WS。 */
    fun closeStream(stream: MuxStream?) {
        val socket = stream?.ws ?: return
        runCatching {
            socket.send(buildJsonObject {
                put("type", "cancel")
                put("streamId", stream.id)
            }.toString())
        }
        socket.close(1000, null)
    }
}
