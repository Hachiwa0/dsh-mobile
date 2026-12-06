package cloud.chii.dshmobile.domain

/**
 * 密钥脱敏（指导书 A4）：纯函数层，无 Android 依赖。
 *
 * 移植自原生 dsh-client-ui-secret-mask：
 *  - credential-formats.ts（格式表：前缀字面量 + 校验形状 + 保留位数口径）；
 *  - format-tables.ts（字符类位表，这里折叠为 Kotlin 判定函数，语义逐条对照）；
 *  - credential-scanner.ts（扫描：字面量定位 → 候选区间 → 就近合并）；
 *  - credential-masks.ts（打码显示：保留前 8 位 + '*'，密钥块保留 BEGIN/END 行）。
 *
 * 与原生的口径差异（均为渲染层简化，不影响"保留位数"）：
 *  - 原生用字面量尾部索引表做前缀剪枝的线性扫描；这里对每条字面量做 indexOf 全量
 *    定位（transcript 文本量级足够，结果等价：候选按 start 排序就近合并）；
 *  - 原生带 memo 的 sticky run；这里直接逐字符推进，无状态。
 *
 * 只在渲染层使用：wire 数据不经过本文件，永不回传打码结果（A4 要点 4）。
 */

/** 一段被识别为凭证的原文区间及其打码后的显示文本。 */
data class MaskedRange(
    /** 区间起点（含），原始 text 的字符偏移。 */
    val start: Int,
    /** 区间终点（不含），原始 text 的字符偏移。 */
    val end: Int,
    /** 显示文本：保留段 + '*'，换行符原位保留（多行密钥块保持排版）。 */
    val masked: String,
)

// ---- 字面量种类（credential-formats.ts:32-36）----
private const val KIND_KEY_BLOCK = 0 // `-----BEGIN … PRIVATE KEY-----` 私钥块
private const val KIND_ADDRESS = 1 // 带凭证 URL 的 password 段（scheme://user:password@）
private const val KIND_PREFIXED = 2 // 固定前缀后的 provider key/token

// ---- 前缀格式 run 的校验形状（credential-formats.ts:40-48）----
private const val SHAPE_RUN = 0 // 整段 run，至少 min
private const val SHAPE_BOUNDED = 1 // min..max 且 run 结尾是词边界
private const val SHAPE_SK = 2 // 至少 min 且 run 前 256 字符内含数字
private const val SHAPE_GOOGLE = 3 // 恰好 min 位（run 需 ≥ min，打码只盖 min 位）
private const val SHAPE_JWT = 4 // 三段 run 以 ".eyJ" 与 "." 相连

/** 前缀 key 保留可读的位数（credential-masks.ts:10 VISIBLE_PREFIX = 8）。 */
private const val VISIBLE_PREFIX = 8

/** '*' 替换符（credential-masks.ts:8）。 */
private const val MASK_CHAR = '*'

/** 单条格式：字面量 + 种类 + run 形状/字符类 + 长度口径。 */
private data class CredentialFormat(
    val literal: String,
    val kind: Int,
    val shape: Int,
    val run: Int,
    val min: Int,
    val max: Int = 0,
)

// ---- run 字符类编号（对应 credential-formats.ts 的位常量）----
private const val RUN_KEY = 1 // [A-Za-z0-9_-]
private const val RUN_ALNUM = 2 // [A-Za-z0-9]
private const val RUN_WORD = 3 // \w
private const val RUN_ALNUM_DASH = 4 // [A-Za-z0-9-]
private const val RUN_UPPER_ALNUM = 5 // [A-Z0-9]

/**
 * 全部格式表（credential-formats.ts:67-100 逐条照搬，共 30 条：
 * 2 条结构格式 + 28 条前缀格式；保留位数严格按原生 min/max）。
 */
private val FORMATS: List<CredentialFormat> = listOf(
    CredentialFormat("-----BEGIN ", KIND_KEY_BLOCK, SHAPE_RUN, 0, 0),
    CredentialFormat("://", KIND_ADDRESS, SHAPE_RUN, 0, 0),
    // 模型服务：sk- 的 run 必须含数字（连字符标识符极少含数字，credential-formats.ts:70）
    CredentialFormat("sk-", KIND_PREFIXED, SHAPE_SK, RUN_KEY, 20),
    CredentialFormat("AIza", KIND_PREFIXED, SHAPE_GOOGLE, RUN_KEY, 35),
    // 代码托管与包仓库
    CredentialFormat("ghp_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("gho_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("ghu_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("ghs_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("ghr_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("github_pat_", KIND_PREFIXED, SHAPE_RUN, RUN_WORD, 22),
    CredentialFormat("glpat-", KIND_PREFIXED, SHAPE_RUN, RUN_KEY, 20),
    CredentialFormat("npm_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 36),
    CredentialFormat("hf_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 30),
    // 云厂商 access key id
    CredentialFormat("AKIA", KIND_PREFIXED, SHAPE_BOUNDED, RUN_UPPER_ALNUM, 16, 16),
    CredentialFormat("ASIA", KIND_PREFIXED, SHAPE_BOUNDED, RUN_UPPER_ALNUM, 16, 16),
    CredentialFormat("LTAI", KIND_PREFIXED, SHAPE_BOUNDED, RUN_ALNUM, 12, 20),
    CredentialFormat("AKID", KIND_PREFIXED, SHAPE_BOUNDED, RUN_ALNUM, 28, 36),
    // 协作与支付服务（Slack / Stripe / webhook）
    CredentialFormat("xoxa-", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM_DASH, 10),
    CredentialFormat("xoxb-", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM_DASH, 10),
    CredentialFormat("xoxp-", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM_DASH, 10),
    CredentialFormat("xoxr-", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM_DASH, 10),
    CredentialFormat("xoxs-", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM_DASH, 10),
    CredentialFormat("sk_live_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 16),
    CredentialFormat("sk_test_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 16),
    CredentialFormat("rk_live_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 16),
    CredentialFormat("rk_test_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 16),
    CredentialFormat("whsec_", KIND_PREFIXED, SHAPE_RUN, RUN_ALNUM, 24),
    CredentialFormat("eyJ", KIND_PREFIXED, SHAPE_JWT, RUN_KEY, 8, 2048),
)

// ---- 字符类判定（format-tables.ts charClasses 的逐位口径）----

private fun isAscii(code: Int): Boolean = code in 0..127

private fun isKeyChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90 || code in 97..122 || code == 95 || code == 45)

private fun isAlnumChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90 || code in 97..122)

private fun isWordChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90 || code in 97..122 || code == 95)

private fun isAlnumDashChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90 || code in 97..122 || code == 45)

private fun isUpperAlnumChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90)

private fun isLabelChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 65..90 || code == 32)

private fun isSchemeChar(code: Int): Boolean =
    isAscii(code) && (code in 48..57 || code in 97..122 || code == 43 || code == 46 || code == 45)

private fun isLowerChar(code: Int): Boolean = code in 97..122

/** ASCII 之上的 `\s`（credential-scanner.ts isWideSpace）。 */
private fun isWideSpace(code: Int): Boolean =
    code == 0xa0 || code == 0x1680 || code in 0x2000..0x200a || code == 0x2028 || code == 0x2029 ||
        code == 0x202f || code == 0x205f || code == 0x3000 || code == 0xfeff

/** 任意空白（ASCII + 宽空白），用于 user/password run 的终止判定。 */
private fun isAnySpace(code: Int): Boolean {
    if (isAscii(code)) return code == 32 || code in 9..13
    return isWideSpace(code)
}

/**
 * 扫描 [text]，返回所有被识别为凭证的区间与打码显示文本（按 start 升序，互不重叠）。
 * 任何畸形输入（截断的字面量、非法 header、残缺 JWT…）只会"不产生候选"，不抛异常。
 */
fun maskSecrets(text: String): List<MaskedRange> {
    if (text.isEmpty()) return emptyList()
    // 候选收集：每条字面量独立定位（原生前缀剪枝的等价朴素版）
    data class Cand(var start: Int, var end: Int, val kind: Int, var prefixed: Boolean)
    val cands = mutableListOf<Cand>()
    for ((index, f) in FORMATS.withIndex()) {
        var at = text.indexOf(f.literal)
        while (at >= 0) {
            val end = when (f.kind) {
                KIND_KEY_BLOCK -> keyBlockEnd(text, at)
                KIND_ADDRESS -> addressPasswordEnd(text, at)
                else -> prefixedEnd(text, FORMATS[index], at)
            }
            if (end > at) cands.add(Cand(at, end, f.kind, f.kind == KIND_PREFIXED))
            at = text.indexOf(f.literal, at + 1)
        }
    }
    // 就近合并（credential-scanner.match：最早 start 定种类，重叠候选延长 end；
    // 区间内混入非前缀格式则整段按结构格式打码）
    cands.sortWith(compareBy({ it.start }, { it.end }))
    val merged = mutableListOf<Cand>()
    for (c in cands) {
        val last = merged.lastOrNull()
        if (last != null && c.start < last.end) {
            if (c.end > last.end) last.end = c.end
            last.prefixed = last.prefixed && c.prefixed
        } else {
            merged.add(c)
        }
    }
    return merged.map { c ->
        MaskedRange(c.start, c.end, maskedDisplay(text, c.kind, c.prefixed, c.start, c.end))
    }
}

// ---- 各格式的候选 end 判定 ----

/** `-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY-----` 块的 end：首个完整 END 行之后，或文本尾（scanner.keyBlockEnd）。 */
private fun keyBlockEnd(text: String, at: Int): Int {
    val header = labelEnd(text, at + "-----BEGIN ".length)
    if (header < 0) return -1
    var line = text.indexOf("-----END ", header)
    while (line >= 0) {
        val end = labelEnd(text, line + "-----END ".length)
        if (end >= 0) return end
        line = text.indexOf("-----END ", line + 1)
    }
    return text.length
}

/** `[A-Z0-9 ]{0,40}PRIVATE KEY-----` 的 end，或 -1；最多读 52 字符（scanner.labelEnd）。 */
private fun labelEnd(text: String, start: Int): Int {
    if (start >= text.length) return -1
    val limit = minOf(text.length, start + 52)
    var index = start
    while (index < limit && isLabelChar(text[index].code)) index++
    // "PRIVATE KEY" 全是 label 字符，其后的 '-' 不是，run 恰好停在它后面
    val tail = index - "PRIVATE KEY".length
    val afterTail = tail + "PRIVATE KEY-----".length
    return if (index < start + 52 && tail >= start && afterTail <= text.length &&
        text.regionMatches(tail, "PRIVATE KEY-----", 0, "PRIVATE KEY-----".length)
    ) afterTail else -1
}

/** scheme://user:password@ 中 password 的 end（含 @ 校验），或 -1（scanner.addressPassword）。 */
private fun addressPasswordEnd(text: String, at: Int): Int {
    if (!schemeBefore(text, at)) return -1
    val userStart = at + "://".length
    val userEnd = runEnd(text, userStart) { !isAnySpace(it) && it != '/'.code && it != ':'.code && it != '@'.code && it != '?'.code && it != '#'.code }
    if (userEnd - userStart > 256) return -1
    if (userEnd >= text.length || text[userEnd] != ':') return -1
    val start = userEnd + 1
    val end = runEnd(text, start) { !isAnySpace(it) && it != '/'.code && it != '@'.code && it != '?'.code && it != '#'.code }
    if (end == start) return -1
    if (end >= text.length || text[end] != '@') return -1
    return end
}

/** `\b[a-z][a-z0-9+.-]{1,15}` 是否恰在 `at` 的 `://` 之前结束（scanner.schemeBefore）。 */
private fun schemeBefore(text: String, at: Int): Boolean {
    var start = at - 1
    while (start >= 0 && start >= at - 16) {
        val code = text[start].code
        if (!isSchemeChar(code)) return false
        if (isLowerChar(code) && at - start >= 2 && !isWordAt(text, start - 1)) return true
        start--
    }
    return false
}

/** 前缀格式字面量在 `at` 起始时凭证的 end，或 -1（scanner.prefixedEnd）。 */
private fun prefixedEnd(text: String, f: CredentialFormat, at: Int): Int {
    if (isWordAt(text, at - 1)) return -1 // 字面量前接词字符 → 是更长 token 的一部分，不算
    val start = at + f.literal.length
    if (start > text.length) return -1
    val runEndIndex = runEnd(text, start, f.run)
    val length = runEndIndex - start
    if (length < f.min) return -1
    return when (f.shape) {
        SHAPE_RUN -> runEndIndex
        SHAPE_GOOGLE -> start + f.min
        SHAPE_SK -> {
            // run 前 256 字符内须有数字（首个数字位置越过 run 即整段无数字 → 拒绝）
            var digit = start
            while (digit < runEndIndex && digit - start <= 255 && !(text[digit].code in 48..57)) digit++
            if (digit < runEndIndex && digit - start <= 255) runEndIndex else -1
        }
        SHAPE_BOUNDED ->
            if (length <= f.max && !isWordAt(text, runEndIndex)) runEndIndex else -1
        SHAPE_JWT -> {
            // [A-Za-z0-9_-]{8,2048}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}
            if (length > f.max || !text.regionMatches(runEndIndex, ".eyJ", 0, 4)) return -1
            val payloadStart = runEndIndex + ".eyJ".length
            val payloadEnd = runEnd(text, payloadStart, RUN_KEY)
            if (payloadEnd - payloadStart < f.min || payloadEnd >= text.length || text[payloadEnd] != '.') return -1
            val signatureEnd = runEnd(text, payloadEnd + 1, RUN_KEY)
            if (signatureEnd - (payloadEnd + 1) >= f.min) signatureEnd else -1
        }
        else -> -1
    }
}

// ---- run / 边界工具 ----

private fun runClassChar(code: Int, run: Int): Boolean = when (run) {
    RUN_ALNUM -> isAlnumChar(code)
    RUN_WORD -> isWordChar(code)
    RUN_ALNUM_DASH -> isAlnumDashChar(code)
    RUN_UPPER_ALNUM -> isUpperAlnumChar(code)
    else -> isKeyChar(code)
}

/** 从 [start] 起 run 字符类的连续段 end（越界即停）。 */
private fun runEnd(text: String, start: Int, run: Int): Int {
    var i = start
    while (i < text.length && runClassChar(text[i].code, run)) i++
    return i
}

/** 从 [start] 起 [pred] 连续为真的段 end（越界即停）。 */
private fun runEnd(text: String, start: Int, pred: (Int) -> Boolean): Int {
    var i = start
    while (i < text.length && pred(text[i].code)) i++
    return i
}

/** `\w` 于 [index]（越界 = 非词字符，scanner.isWordAt）。 */
private fun isWordAt(text: String, index: Int): Boolean =
    index in text.indices && isWordChar(text[index].code)

// ---- 打码显示（credential-masks.ts）----

/** [start,end) 内除换行外全部替换为 '*'（代理对按一个字符计）。 */
private fun maskRange(text: String, start: Int, end: Int): String {
    val sb = StringBuilder(end - start)
    var i = start
    while (i < end) {
        val code = text[i].code
        if (code == 10 || code == 13) {
            sb.appendCodePoint(code)
            i++
            continue
        }
        sb.append(MASK_CHAR)
        // 高代理 + 低代理 = 一个字符，只出一个 '*'
        if (code in 0xd800..0xdbff && i + 1 < end && text[i + 1].code in 0xdc00..0xdfff) i++
        i++
    }
    return sb.toString()
}

/**
 * 区间的显示文本（credential-masks.masked）：
 *  - ADDRESS：整段打码（含 : 分隔，password 完全不可见）；
 *  - PREFIXED：保留前 8 位字面量可见段，其余 '*'；
 *  - KEY_BLOCK：保留 BEGIN 行与 END 行，主体打码（多行时换行原位保留）。
 */
private fun maskedDisplay(text: String, kind: Int, prefixed: Boolean, start: Int, end: Int): String {
    if (kind == KIND_ADDRESS) return maskRange(text, start, end)
    if (kind == KIND_PREFIXED) {
        val visibleEnd = minOf(start + VISIBLE_PREFIX, end)
        return text.substring(start, visibleEnd) + maskRange(text, visibleEnd, end)
    }
    // 密钥块：bodyStart = BEGIN 行末（首个 \n 之后）；bodyEnd = 最后一个 END 行前
    var bodyStart = start
    for (i in start until end) {
        if (text[i].code == 10) {
            bodyStart = i + 1
            break
        }
    }
    var bodyEnd = end
    var i = end - "\n-----END".length
    while (i >= bodyStart) {
        if (text[i].code == 10 && text.regionMatches(i + 1, "-----END", 0, 8)) {
            bodyEnd = i
            break
        }
        i--
    }
    return text.substring(start, bodyStart) + maskRange(text, bodyStart, bodyEnd) + text.substring(bodyEnd, end)
}
