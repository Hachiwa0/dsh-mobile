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
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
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
 * - 配对（T4.1 双模式）：
 *   - 直连：GET 启动 URL（含 ?t=，允许重定向）→ Set-Cookie dsh-auth-*（持久化 CookieJar）→ session/list 验证；
 *   - 网关（兼容 A9）：GET /?t=<token> → Set-Cookie dg_token，之后请求带 Cookie: dg_token=…。
 *   响应里出现 dg_token 自动走网关分支，否则有 dsh-auth-* 即直连。
 * - Unary：POST /api/<ns>/<m>，信封 {type:'client-request', rpcId, method, payload:{args}}；
 *   args 必须按 typert 描述符以参数名包装（_request / request）。
 * - mux：WSS /api/remote.mux，open{streamId,endpoint,payload:{args}} → item/error/end。
 */
class DshGateway(
    baseUrl: String,
    dgToken: String,
    private val cookieJar: CookieJar = CookieJar.NO_COOKIES,
) {

    /** baseUrl 规范化为 origin（接受含路径/查询的输入）；规范化失败保留 trimEnd('/') 兜底。 */
    @Volatile var baseUrl: String = Pairing.normalizeOrigin(baseUrl) ?: baseUrl.trimEnd('/')
    @Volatile var dgToken: String = dgToken
    /** 当前鉴权模式：构造时带 dg_token 即网关模式，否则待 pair 识别。 */
    @Volatile var mode: GatewayMode = if (dgToken.isBlank()) GatewayMode.DIRECT else GatewayMode.GATEWAY

    private val json = Json
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS) // §5.8：WS 心跳，半开连接 20s 内暴露
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(cookieJar) // 直连模式靠它自动带上 dsh-auth-*
        .build()

    private val base: String get() = baseUrl.trimEnd('/')

    /** 兼容旧调用：base+token 分开传。 */
    fun pair(token: String): PairResult = pairInternal(Pairing.launchUrl(baseUrl, token))

    /** 双模式配对：input 为完整启动 URL（含 ?t=…）或分开传 base+token（见上）。 */
    fun pair(input: String, token: String?): PairResult {
        val launch = if (!token.isNullOrBlank()) {
            Pairing.launchUrl(Pairing.normalizeOrigin(input) ?: base, token.trim())
        } else input.trim()
        return pairInternal(launch)
    }

    /** GET 启动 URL（手动跟随重定向，收下 Set-Cookie）→ 识别模式 → session/list 验证。 */
    private fun pairInternal(launchUrl: String): PairResult {
        var url = launchUrl.toHttpUrlOrNull()
            ?: return PairResult(false, "地址无效：请填 http(s)://host:port/… 或完整启动 URL")
        var res: Response? = null
        try {
            var hops = 0
            while (true) {
                res?.close()
                res = http.newCall(Request.Builder().url(url).get().build()).execute()
                val at = res.request.url
                cookieJar.saveFromResponse(at, Cookie.parseAll(at, res.headers))
                if (res.code == 403) throw GatewayException("pair/403", "HTTP 403")
                if (res.isRedirect) {
                    if (++hops > 5) throw GatewayException("pair/redirect", "重定向过多")
                    url = at.resolve(res.header("Location").orEmpty())
                        ?: throw GatewayException("pair/redirect", "重定向地址无效")
                    continue
                }
                // 最终响应：识别模式
                val setCookies = res.headers("Set-Cookie")
                when (Pairing.detectMode(setCookies)) {
                    GatewayMode.GATEWAY -> {
                        val dg = setCookies.firstNotNullOfOrNull { c ->
                            Regex("dg_token=([^;\\s]+)").find(c)?.groupValues?.get(1)
                        }
                        if (dg.isNullOrBlank()) throw GatewayException("pair/token", "未收到 dg_token")
                        mode = GatewayMode.GATEWAY
                        dgToken = dg
                    }
                    GatewayMode.DIRECT -> mode = GatewayMode.DIRECT // Cookie 已进 CookieJar 持久化
                    null ->
                        if (!res.isSuccessful) throw GatewayException(null, "HTTP ${res.code}")
                        else throw GatewayException("pair/token", "未收到任何配对 Cookie")
                }
                return try {
                    rpc(RemoteSpec.SESSION_LIST, buildJsonObject { })
                    PairResult(true, if (mode == GatewayMode.DIRECT) "配对成功（直连）" else "配对成功")
                } catch (e: Exception) {
                    PairResult(false, PairErrorClassifier.userMessage(e))
                }
            }
        } catch (e: Exception) {
            return PairResult(false, PairErrorClassifier.userMessage(e))
        } finally {
            res?.close()
        }
    }

    /** Unary RPC（契约层入口，任务 0.3）：端点名与信封形状由 RemoteSpec 声明，本类不再散落端点字符串。 */
    fun rpc(spec: RemoteSpec, args: JsonObject): JsonObject = rpcRaw(spec.name, spec.wrap(args))

    /** Unary RPC 底层传输：返回信封 result（ok:true 已保证），失败抛 GatewayException。
     *  仅契约层（RemoteSpec）内部使用；旧直调入口标 Deprecated，请改走 rpc(spec, args)。 */
    @Deprecated("改用 rpc(RemoteSpec, args)", level = DeprecationLevel.WARNING)
    internal fun rpcRaw(method: String, args: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("type", "client-request")
            put("rpcId", UUID.randomUUID().toString())
            put("method", method)
            putJsonObject("payload") { putJsonObject("args") { args.forEach { (k, v) -> put(k, v) } } }
        }.toString()
        val req = Request.Builder()
            .url("$base/api/$method")
            .apply { if (mode == GatewayMode.GATEWAY) header("Cookie", "dg_token=$dgToken") } // 直连模式由 CookieJar 带 dsh-auth-*
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            if (res.code == 401) throw GatewayException("gateway/unauthorized", "登录已失效，请重新配对")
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
     * A5：GET api/changes.summary?sessionId=..&seq=.. —— workspace/changes 事件宣告的
     * turn 变更文件清单（权威源；原生 dsh-client-ui-deliverables src/changes.ts
     * CHANGED_FILES_PATH 同款路由，鉴权同 rpc：网关模式带 dg_token，直连走 CookieJar）。
     * @return 响应体 JsonObject；HTTP 非 2xx / 解析失败 / 断连一律 null（调用方维持兜底卡）。
     */
    fun changesSummary(sessionId: String, seq: Long): JsonObject? = runCatching {
        val url = "$base/api/changes.summary".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("sessionId", sessionId)
            ?.addQueryParameter("seq", seq.toString())
            ?.build() ?: return@runCatching null
        val req = Request.Builder().url(url).get()
            .apply { if (mode == GatewayMode.GATEWAY) header("Cookie", "dg_token=$dgToken") }
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return@runCatching null
            json.parseToJsonElement(res.body?.string().orEmpty()) as? JsonObject
        }
    }.getOrNull()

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
            .apply { if (mode == GatewayMode.GATEWAY) header("Cookie", "dg_token=$dgToken") }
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
