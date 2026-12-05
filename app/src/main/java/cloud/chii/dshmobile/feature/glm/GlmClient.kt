package cloud.chii.dshmobile.feature.glm

import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.ui.components.formatTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * GLM Coding Plan 额度客户端（移动端特有胶囊数据源，非原生 DSH 对标面）。
 * 接口：GET https://open.bigmodel.cn/api/monitor/usage/quota/limit
 * 鉴权：`Authorization: <裸 key，无 Bearer 前缀>`（同 dsh-glm-quota-command 插件）。
 * 响应信封 {code, success, msg, data:{limits:[…]}}；quota() 返回整个 JsonObject（含信封），
 * 解析交给 [parseGlmQuota]。任何网络/HTTP/解析异常一律返回 null（胶囊侧显示「GLM —」可重试）。
 */
class GlmClient {

    private val json = Json

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    /** 拉取额度原始 JSON（信封整体）；key 为空、非 2xx、超时、解析失败 → null。 */
    suspend fun quota(key: String): JsonObject? {
        if (key.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("https://open.bigmodel.cn/api/monitor/usage/quota/limit")
                    .header("Authorization", key) // 裸 key，无 Bearer（上游如此要求）
                    .get()
                    .build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@runCatching null
                    val body = res.body?.string() ?: return@runCatching null
                    json.parseToJsonElement(body) as? JsonObject
                }
            }.getOrNull()
        }
    }
}

/**
 * GLM 额度只读视图（StatsDock 第三胶囊）。数字文本在解析时一次成型（UI 只拼壳）：
 *  - [level]：套餐档位（limit.data.level，如 lite），弹窗标题右侧展示；
 *  - [winUsedPct]：5 小时窗口已用百分比（percentage 原值，可为小数）；
 *  - [winRemainingText]：窗口剩余的紧凑计数文本（token 口径复用 formatTokens，小数保留 1 位）；
 *  - [winResetAt]：窗口重置时刻（毫秒时间戳；nextResetTime 缺失/≤0 时为 null）；
 *  - [creditRemainingText]：积分剩余（千分位分组，如 1,234；小数保留至多 2 位）；
 *  - [creditUsedPct]：积分已用百分比；
 *  - [fetchedAtMs]：解析时刻（重置倒计时以此为基准，VM 不再传壁钟）。
 */
data class GlmQuotaView(
    val level: String?,
    val winUsedPct: Double?,
    val winRemainingText: String?,
    val winResetAt: Long?,
    val creditRemainingText: String?,
    val creditUsedPct: Double?,
    val fetchedAtMs: Long,
)

// ---- 解析（JsonX 风格安全读取；double helper 按约定封装在本文件，不改 JsonX.kt）----

/** 安全读 Double：数值直取，字符串数字（"45.6"）兜底，其余（JsonNull/对象/数组）null，绝不抛异常。 */
internal fun JsonElement?.dbl(): Double? = when (this) {
    is JsonPrimitive -> doubleOrNull ?: contentOrNull?.toDoubleOrNull()
    else -> null
}

/**
 * 解析额度响应 → [GlmQuotaView]。字段语义（实测 2026-11，dsh-glm-quota-command 插件同源）：
 *  - `data.limits[]` 中 `unit==3 && number==5` 的项 = 5 小时窗口（percentage/remaining/nextResetTime）；
 *  - `type=="CREDIT_LIMIT"` 的项 = 积分（remaining/percentage）；
 *  - level 取窗口项 → 积分项 → 任一 limit 的 `data.level`。
 * 兼容传入整信封（{code,data:{limits}}）或直接 data 对象；无 limits、或窗口与积分项均缺失 → null。
 */
fun parseGlmQuota(o: JsonObject): GlmQuotaView? {
    val data = o["data"].obj() ?: o
    val items = (data["limits"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    if (items.isEmpty()) return null
    val win = items.firstOrNull { it["unit"].dbl() == 3.0 && it["number"].dbl() == 5.0 }
    val credit = items.firstOrNull { it.str("type")?.equals("CREDIT_LIMIT", ignoreCase = true) == true }
    if (win == null && credit == null) return null
    val level = win?.let { it["data"].obj()?.str("level") }
        ?: credit?.let { it["data"].obj()?.str("level") }
        ?: items.firstNotNullOfOrNull { it["data"].obj()?.str("level") }
    return GlmQuotaView(
        level = level,
        winUsedPct = win?.let { it["percentage"].dbl() },
        winRemainingText = win?.let { it["remaining"].dbl() }?.let { fmtCompactCount(it) },
        winResetAt = win?.let { it["nextResetTime"].dbl() }?.takeIf { it > 0 }?.toLong(),
        creditRemainingText = credit?.let { it["remaining"].dbl() }?.let { fmtGrouped(it) },
        creditUsedPct = credit?.let { it["percentage"].dbl() },
        fetchedAtMs = System.currentTimeMillis(),
    )
}

// ---- 数值文本（解析期一次成型）----

/** 紧凑计数：整数走 formatTokens（180 → "180"、12200 → "12.2K"），小数保留 1 位（180.5 → "180.5"）。 */
internal fun fmtCompactCount(v: Double): String =
    if (v.isValidFinite() && v == Math.floor(v) && Math.abs(v) < 9.0E15) formatTokens(v.toLong())
    else if (v.isValidFinite()) String.format(Locale.US, "%.1f", v)
    else "—"

/** 千分位分组计数：整数 1234 → "1,234"；小数保留至多 2 位（1234.5 → "1,234.5"）。 */
internal fun fmtGrouped(v: Double): String {
    if (!v.isValidFinite()) return "—"
    val fmt = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
    fmt.isGroupingUsed = true
    return fmt.format(v)
}

/** 百分比文本：整数不带小数（40 → "40"），小数保留 1 位（45.6 → "45.6"）。 */
internal fun fmtPct(v: Double): String =
    if (v.isValidFinite() && v == Math.floor(v) && Math.abs(v) < 9.0E15) v.toLong().toString()
    else if (v.isValidFinite()) String.format(Locale.US, "%.1f", v)
    else "—"

private fun Double.isValidFinite(): Boolean = !isNaN() && !isInfinite()
