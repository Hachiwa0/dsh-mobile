package cloud.chii.dshmobile.data

import cloud.chii.dshmobile.model.Usage
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

// ---- JsonElement 便捷读取（internal，模块内可用；domain/ 也从这里 import）----

/** 安全取 JsonObject：JsonNull / 非对象一律返回 null，绝不抛异常（此前的 ?.jsonObject 在 JsonNull 上会 throw）。 */
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull

/** {inputTokens, outputTokens, totalTokens, cacheReadTokens, cacheWriteTokens?} → Usage */
internal fun JsonObject.toRequestUsage(): Usage = Usage(
    uncachedInput = long("inputTokens") ?: 0,
    cacheRead = long("cacheReadTokens") ?: 0,
    cacheWrite = long("cacheWriteTokens") ?: 0,
    output = long("outputTokens") ?: 0,
)
