package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.model.FileRef
import cloud.chii.dshmobile.model.FolderRef
import cloud.chii.dshmobile.model.SessionRef
import cloud.chii.dshmobile.model.UserRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * 用户消息 `@` 引用解析（指导书 A3）：纯函数层，无 Android 依赖。
 *
 * wire 形态（以原生源码为准，不是猜测）：
 *  - 文件引用：`@path` 或 `@"path with spaces"`（dsh-file-reference/src/grammar.ts:45-55
 *    formatFileMention：路径含空白或显式引号时用 `@"path"`；目录带尾 `/`）；
 *  - 目录引用：同上但 path 以 `/` 结尾（dsh-client-ui-reference/src/client/user-text-rules.ts:16-29
 *    nextPath：token 边界为行首/空白，未引号 token 剥尾部标点，folder = path 以 `/` 结尾）；
 *  - 会话引用：`@[label](dsh-session:BASE64URL)` 或裸 `dsh-session:BASE64URL`
 *    （dsh-session-reference/src/uri.ts:48-51 formatSessionReferenceMention、:69-87
 *    parseSessionReferenceText；payload = sessionId 的 JSON 字符串 base64url，须可回编成同一 URI——canonical 校验）。
 *  即引用是**文本内标记**，不是独立 content 块（content 数组里只有 type=text 的纯文本）。
 *
 * 畸形输入（残缺引号、非法 URI、非 canonical payload）一律不产出引用，按普通文本对待。
 */

/** 一处引用及其在原文中的位置（渲染层用它把 token 替换成 chip）。 */
data class UserRefSpan(
    val start: Int,
    val end: Int,
    val ref: UserRef,
    /** chip 显示文本：文件/目录 = basename，会话 = mention label。 */
    val label: String,
)

/** 会话引用 URI 前缀（dsh-session-reference/src/uri.ts:9）。 */
private const val SESSION_SCHEME = "dsh-session:"

// 文件/目录 token（user-text-rules.ts:17 (?<!\S)(@"[^"\n]+"|@[^\s]+)）
private val FILE_TOKEN = Regex("@\"[^\"\\n]+\"|@\\S+")
// 尾部可剥标点（user-text-rules.ts:21 [.,;:!?，。；：！？]+$）
private val TRAILING_PUNCT = Regex("[.,;:!?，。；：！？]+$")
// 会话 mention（uri.ts:71 的两分支：Markdown mention | 裸 URI）
private val SESSION_MARKDOWN = Regex("@\\[((?:\\\\.|[^\\\\\\]])*)\\]\\((dsh-session:[^\\s)]*)\\)")
private val SESSION_BARE = Regex("(dsh-session:[A-Za-z0-9_-]+)")

/**
 * 解析 [text] 里的全部用户引用（按出现顺序、位置不重叠）。
 * 会话 mention 优先：先解析会话 span，再解析文件/目录 token 并跳过与会话重叠者
 * （否则 `@[label](dsh-session:…)` 会被 `@\S+` 误认成文件路径）。
 */
fun parseUserRefs(text: String): List<UserRefSpan> {
    if (text.isEmpty()) return emptyList()
    val spans = mutableListOf<UserRefSpan>()
    for (m in SESSION_MARKDOWN.findAll(text)) {
        val uri = m.groupValues[2]
        if (!uri.startsWith(SESSION_SCHEME)) continue
        val sessionId = decodeSessionUri(uri) ?: continue
        val label = unescapeLabel(m.groupValues[1])
        spans.add(UserRefSpan(m.range.first, m.range.last + 1, SessionRef(label, sessionId), label))
    }
    for (m in SESSION_BARE.findAll(text)) {
        // 已被 Markdown mention 覆盖的裸 URI 不重复计（mention 的 URI 在其 span 内）
        if (spans.any { m.range.first >= it.start && m.range.first < it.end }) continue
        val sessionId = decodeSessionUri(m.groupValues[1]) ?: continue
        // 裸 URI 前若紧跟 '@'，span 一并盖住该字符（否则 chip 前会残留孤立 @）
        val start = if (m.range.first > 0 && text[m.range.first - 1] == '@') m.range.first - 1 else m.range.first
        // 裸 URI 无 label：按原生 parseSessionReferenceText 用 sessionId 兜底
        spans.add(UserRefSpan(start, m.range.last + 1, SessionRef(sessionId, sessionId), sessionId))
    }
    for (m in FILE_TOKEN.findAll(text)) {
        val token = m.value
        // token 须在行首或空白后（(?<!\S)；正则无法向后看，这里手工校验）
        if (m.range.first > 0 && !text[m.range.first - 1].isWhitespace()) continue
        // 与会话 span 重叠 → 已是会话引用的一部分，跳过
        val tokenEnd = m.range.first + token.length
        if (spans.any { m.range.first < it.end && it.start < tokenEnd }) continue
        // 残缺的会话 mention 片段（含 scheme 但没被上面两种形态合法收编）按普通文本对待，不出文件 chip
        if (token.contains(SESSION_SCHEME)) continue
        val raw = if (token.startsWith("@\"")) token else TRAILING_PUNCT.replace(token, "")
        if (raw.length <= 1) continue
        val path = raw.substring(1).trim('"')
        val folder = path.endsWith("/")
        val label = path.split('/', '\\').filter { it.isNotEmpty() }.lastOrNull() ?: raw.substring(1)
        spans.add(
            UserRefSpan(
                m.range.first,
                m.range.first + raw.length,
                if (folder) FolderRef(path) else FileRef(path),
                label,
            ),
        )
    }
    return spans.sortedBy { it.start }
}

/**
 * 解码会话 URI 为 sessionId（uri.ts:26-41 decodeSessionReferenceUri）：
 * payload 须为 base64url，解码结果须是 JSON 字符串，且回编后与原 URI 一致（canonical）；
 * 任一失败返回 null（畸形不抛异常）。
 */
private fun decodeSessionUri(uri: String): String? {
    if (!uri.startsWith(SESSION_SCHEME)) return null
    val payload = uri.substring(SESSION_SCHEME.length)
    if (payload.isEmpty() || !payload.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return null
    val bytes = base64UrlDecode(payload) ?: return null
    val parsed = try {
        Json.parseToJsonElement(String(bytes, Charsets.UTF_8))
    } catch (_: Exception) {
        return null
    }
    val sessionId = (parsed as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return if (encodeSessionUri(sessionId) == uri) sessionId else null
}

/** sessionId → canonical `dsh-session:` URI（uri.ts:16-19：JSON 字符串的 base64url）。 */
private fun encodeSessionUri(sessionId: String): String =
    SESSION_SCHEME + base64UrlEncode(JsonPrimitive(sessionId).toString().toByteArray(Charsets.UTF_8))

// ---- base64url（标准库无 Android 无关的 base64url 入口，手写避免 android.util 依赖）----

private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

private fun base64UrlDecode(input: String): ByteArray? {
    val rem = input.length % 4
    if (rem == 1) return null // 任何 base64 长度 mod 4 == 1 都非法
    var out = ByteArray(input.length * 3 / 4 + 4)
    var outLen = 0
    var buffer = 0
    var bits = 0
    for (c in input) {
        val v = when (c) {
            in 'A'..'Z' -> c - 'A'
            in 'a'..'z' -> c - 'a' + 26
            in '0'..'9' -> c - '0' + 52
            '-' -> 62
            '_' -> 63
            else -> return null
        }
        buffer = (buffer shl 6) or v
        bits += 6
        if (bits >= 8) {
            bits -= 8
            out[outLen++] = ((buffer shr bits) and 0xff).toByte()
        }
    }
    // 末尾剩余 bits 必须全 0（否则是非 canonical 编码）
    if (bits > 0 && (buffer and ((1 shl bits) - 1)) != 0) return null
    return out.copyOf(outLen)
}

private fun base64UrlEncode(bytes: ByteArray): String {
    val sb = StringBuilder((bytes.size + 2) / 3 * 4)
    var buffer = 0
    var bits = 0
    for (b in bytes) {
        buffer = (buffer shl 8) or (b.toInt() and 0xff)
        bits += 8
        while (bits >= 6) {
            bits -= 6
            sb.append(ALPHABET[(buffer shr bits) and 0x3f])
        }
    }
    if (bits > 0) sb.append(ALPHABET[(buffer shl (6 - bits)) and 0x3f])
    return sb.toString()
}

/** label 反转义（uri.ts:93-95：`\x` → x）。 */
private fun unescapeLabel(label: String): String = label.replace(Regex("\\\\(.)"), "$1")
