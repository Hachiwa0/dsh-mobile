package cloud.chii.dshmobile.data

import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** 配对后的鉴权模式：直连 DSH（dsh-auth-* Cookie）或旧网关（dg_token）。 */
enum class GatewayMode { DIRECT, GATEWAY }

/**
 * T4.1 直连配对的纯逻辑（可单测，不依赖运行时）：
 * - URL 规范化：任何 http(s)://host:port/path?query → origin；
 * - 启动令牌提取：完整启动 URL 的 query 参数 t；
 * - 模式识别：Set-Cookie 里出现 dg_token → 网关模式；出现 dsh-auth-* → 直连模式。
 */
object Pairing {

    /** 规范化为 origin（scheme://authority，默认端口省略）；非法或非 http(s) 返回 null。 */
    fun normalizeOrigin(input: String): String? {
        val u = input.trim().toHttpUrlOrNull() ?: return null
        if (u.scheme != "http" && u.scheme != "https") return null
        return "${u.scheme}://${u.host}${if (u.port != (if (u.scheme == "https") 443 else 80)) ":${u.port}" else ""}"
    }

    /** 完整启动 URL 里的 ?t=…；无则 null。 */
    fun extractLaunchToken(url: String): String? =
        url.trim().toHttpUrlOrNull()?.queryParameter("t")?.takeIf { it.isNotBlank() }

    /** base+token → 启动 URL（与旧网关路径一致）。 */
    fun launchUrl(origin: String, token: String): String =
        origin.trimEnd('/') + "/?t=" + java.net.URLEncoder.encode(token, "UTF-8")

    /** 由 Set-Cookie 头识别模式；都没有 → null（视为令牌无效/地址不对）。 */
    fun detectMode(setCookieHeaders: List<String>): GatewayMode? {
        val hasDg = setCookieHeaders.any { it.trim().startsWith("dg_token=") && it.trim().length > "dg_token=".length }
        if (hasDg) return GatewayMode.GATEWAY
        if (setCookieHeaders.any { it.trim().startsWith("dsh-auth-") }) return GatewayMode.DIRECT
        return null
    }
}

/**
 * Set-Cookie 头的合并/序列化纯逻辑：
 * 持久化原始 Set-Cookie 头（按 host 分组），加载时用 OkHttp 重新解析成 Cookie；
 * 不持久化启动令牌，只持久化 Cookie。
 */
object CookieCodec {

    /** 合并：新增覆盖同名（name+domain+path）旧条目，过滤已过期；其余保留。 */
    fun merge(origin: HttpUrl, existing: List<String>, added: List<String>, nowMs: Long): List<String> {
        val parsed = added.mapNotNull { Cookie.parse(origin, it) }.filter { it.expiresAt > nowMs }
        if (parsed.isEmpty()) return existing
        val key: (Cookie) -> String = { it.name + "|" + it.domain + "|" + it.path }
        val kept = existing.mapNotNull { Cookie.parse(origin, it) }
            .filter { it.expiresAt > nowMs && key(it) !in parsed.map(key).toSet() }
        return (kept + parsed).map { it.toString() }
    }

    fun serialize(map: Map<String, List<String>>): String {
        val obj = buildJsonObject {
            map.forEach { (host, headers) ->
                put(host, kotlinx.serialization.json.JsonArray(headers.map { JsonPrimitive(it) }))
            }
        }
        return obj.toString()
    }

    fun deserialize(text: String): Map<String, List<String>> =
        runCatching {
            json(text).mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } }
        }.getOrDefault(emptyMap())

    private fun json(text: String): Map<String, kotlinx.serialization.json.JsonElement> =
        Json { ignoreUnknownKeys = true }.parseToJsonElement(text).jsonObject.mapValues { it.value }
}

/**
 * 持久化 CookieJar（T4.1）：按 base host 存原始 Set-Cookie 头，SharedPreferences + JSON。
 * 后续换 Keystore 时只需替换本类实现，调用方不动。
 */
class DshCookieStore(private val prefs: SharedPreferences) : CookieJar {

    private val lock = Any()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        // OkHttp 也会把 jar 里的 cookie 回传；只关心响应下发的（此处即全部调用来源）
        if (cookies.isEmpty()) return
        synchronized(lock) {
            val map = current()
            map[url.host] = CookieCodec.merge(url, map[url.host].orEmpty(), cookies.map { it.toString() }, System.currentTimeMillis())
            prefs.edit().putString(KEY, CookieCodec.serialize(map)).apply()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(lock) {
        val now = System.currentTimeMillis()
        current()[url.host].orEmpty()
            .mapNotNull { Cookie.parse(url, it) }
            .filter { it.expiresAt > now && it.matches(url) }
    }

    /** 恢复配对判断：该 host 下是否还有未过期的持久化 Cookie。 */
    fun hasCookies(origin: String): Boolean {
        val u = origin.trim().toHttpUrlOrNull() ?: return false
        val now = System.currentTimeMillis()
        return synchronized(lock) {
            current()[u.host].orEmpty().any {
                val c = Cookie.parse(u, it)
                c != null && c.expiresAt > now
            }
        }
    }

    private fun current(): MutableMap<String, List<String>> =
        prefs.getString(KEY, null)?.let { CookieCodec.deserialize(it) }?.toMutableMap() ?: mutableMapOf()

    companion object { const val KEY = "dsh_cookies" }
}

/**
 * T4.2 错误分型：每种错误一句人话 + 修法提示。pair 的各失败分支抛
 * GatewayException(code, …)，这里统一翻译给 UI。
 */
object PairErrorClassifier {

    const val TRUSTED_HOST = "DSH 未信任该地址。在启动 DSH 时加 --trusted-host <你访问用的 host:port>"
    const val TLS = "证书不受信任。建议用可信 CA（反代+Let's Encrypt）或在受信网络用 debug 包（允许私网 http）"
    const val UNREACHABLE = "连不上。确认手机与 DSH 同网络/VPN，且 DSH 不是只监听 127.0.0.1"
    const val TOKEN = "启动令牌无效或已过期。请从 DSH 启动输出重新复制完整 URL"

    fun userMessage(e: Throwable): String = when (e) {
        is GatewayException -> when (e.code) {
            "pair/403" -> TRUSTED_HOST
            "pair/token" -> TOKEN
            "pair/redirect" -> "配对失败：${e.message}"
            "gateway/unauthorized" -> "令牌已失效，请重新配对"
            else -> "配对失败：${e.message}"
        }
        is SSLPeerUnverifiedException, is SSLException -> TLS
        is SocketTimeoutException -> UNREACHABLE
        is ConnectException, is UnknownHostException -> UNREACHABLE
        else -> "配对失败：${e.message ?: e.javaClass.simpleName}"
    }
}
