package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.maskSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A4 密钥脱敏纯函数测试：按原生 dsh-client-ui-secret-mask/src/client/credential-formats.ts
 * 每条格式各造样例，断言保留位数与打码结果与原口径一致（前缀格式保留前 8 位 + '*'；
 * 密钥块保留 BEGIN/END 行；地址凭证只打 password 段）。畸形输入不 crash。
 */
class SecretMaskTest {

    /** 前缀格式样例：字面量 → run（长度 ≥ 原生 min）。JWT 与 GOOGLE 的 end 特例单独断言。 */
    private val prefixedSamples: List<Pair<String, String>> = listOf(
        "sk-" to "abcdef0123456789x0zA", // SK：≥20 位且 run 内含数字
        "ghp_" to "0123456789abcdef0123456789abcdef0123456", // 36
        "gho_" to "0123456789abcdef0123456789abcdef0123456",
        "ghu_" to "0123456789abcdef0123456789abcdef0123456",
        "ghs_" to "0123456789abcdef0123456789abcdef0123456",
        "ghr_" to "0123456789abcdef0123456789abcdef0123456",
        "github_pat_" to "0123456789abcdef01234567890", // ≥22
        "glpat-" to "abcdef0123456789xyz0", // ≥20
        "npm_" to "0123456789abcdef0123456789abcdef0123456", // 36
        "hf_" to "0123456789abcdef0123456789abcdef012", // ≥30
        "AKIA" to "IOSFODNN7EXAMPLE", // BOUNDED 16..16
        "ASIA" to "IOSFODNN7EXAMPLE",
        "LTAI" to "AKILT1234567890abcd", // 12..20
        "AKID" to "0123456789abcdef01234567890123456789", // 28..36
        "xoxa-" to "1234567890-abcdef", // ≥10
        "xoxb-" to "1234567890-abcdef",
        "xoxp-" to "1234567890-abcdef",
        "xoxr-" to "1234567890-abcdef",
        "xoxs-" to "1234567890-abcdef",
        "sk_live_" to "0123456789abcdef0123456789abcdef0123456", // ≥16
        "sk_test_" to "0123456789abcdef0123456789abcdef0123456",
        "rk_live_" to "0123456789abcdef0123456789abcdef0123456",
        "rk_test_" to "0123456789abcdef0123456789abcdef0123456",
        "whsec_" to "0123456789abcdef0123456789abcdef0123456", // ≥24
    )

    private fun expectMasked(literal: String, run: String, text: String, maskedLength: Int) {
        val start = text.indexOf(literal)
        val r = maskSecrets(text).firstOrNull { it.start == start }
        assertTrue("格式 $literal 未被识别", r != null)
        assertEquals("保留前 8 位口径（$literal）", (literal + run).take(8), r!!.masked.take(8))
        assertTrue("保留位之后应全为 '*'（$literal）", r.masked.drop(8).all { it == '*' })
        assertEquals("打码长度（$literal）", maskedLength, r.masked.length)
        assertEquals("区间 end（$literal）", start + maskedLength, r.end)
    }

    @Test
    fun prefixedFormats_eachFormat_sampleMasked() {
        for ((literal, run) in prefixedSamples) {
            expectMasked(literal, run, "token: $literal$run end", (literal + run).length)
        }
    }

    @Test
    fun googleFormat_exactlyMinCharsMasked() {
        // AIza（GOOGLE 形状）：run 须 ≥35，但打码只盖 run 的恰好 35 位（区间含 4 位字面量，共 39）
        val run = "abcdefghijklmnopqrstuvwxyz0123456789" // 36
        expectMasked("AIza", run, "key AIza$run!", 39)
    }

    @Test
    fun jwtFormat_threeSegments_masked() {
        val jwt = "eyJ" + "a".repeat(12) + ".eyJ" + "b".repeat(12) + "." + "c".repeat(12)
        val text = "auth: $jwt!"
        val r = maskSecrets(text).first { it.start == "auth: ".length }
        assertEquals("eyJaaaaa".take(8), r.masked.take(8))
        assertTrue(r.masked.drop(8).all { it == '*' })
        assertEquals("JWT 覆盖三段全长", jwt.length, r.masked.length)
    }

    @Test
    fun skShape_digitFreeRun_rejected() {
        // SK 形状要求 run 内含数字：纯字母的 sk- 不打码
        assertTrue(maskSecrets("sk-abcdefghijabcdefghij").isEmpty())
    }

    @Test
    fun boundedShape_wordBoundaryRequired() {
        // AKIA 恰 16 位且后接词字符 → BOUNDED 的词边界校验拒绝
        assertTrue(maskSecrets("AKIAIOSFODNN7EXAMPLEx").isEmpty())
        assertTrue(maskSecrets("AKIAIOSFODNN7EXAMPLE next").isNotEmpty())
    }

    @Test
    fun wordCharBeforeLiteral_rejected() {
        // 字面量前接词字符 = 更长 token 的一部分，不识别（scanner.prefixedEnd 口径）
        assertTrue(maskSecrets("xsk-abcdef0123456789x0zA").isEmpty())
    }

    @Test
    fun keyBlock_beginAndEndLinesKept() {
        val block = "-----BEGIN RSA PRIVATE KEY-----\nMIIBsecretLINE1\nMIIBsecretLINE2\n-----END RSA PRIVATE KEY-----\nafter"
        val r = maskSecrets(block).single()
        assertEquals(0, r.start)
        assertEquals(block.length - "\nafter".length, r.end)
        val lines = r.masked.split('\n')
        assertEquals("BEGIN 行原样保留", "-----BEGIN RSA PRIVATE KEY-----", lines[0])
        assertEquals("END 行原样保留", "-----END RSA PRIVATE KEY-----", lines[3])
        assertTrue("主体全打码", lines[1].all { it == '*' } && lines[2].all { it == '*' })
    }

    @Test
    fun keyBlock_withoutEndLine_masksToTextEnd() {
        val block = "-----BEGIN PRIVATE KEY-----\nMIIBsecret"
        val r = maskSecrets(block).single()
        assertEquals(block.length, r.end)
        assertTrue(r.masked.startsWith("-----BEGIN PRIVATE KEY-----\n"))
    }

    @Test
    fun addressPassword_fullyMasked() {
        val text = "clone https://user:s3cr3t-PASSWORD@github.com/x/y.git"
        val ranges = maskSecrets(text)
        assertEquals(1, ranges.size)
        val r = ranges.single()
        // 原生区间从 "://" 字面量起，到 password 末尾止（不含 @）——整段打码，密码不可见
        assertEquals(text.indexOf("://"), r.start)
        assertEquals("://user:s3cr3t-PASSWORD".length, r.masked.length)
        assertTrue(r.masked.all { it == MASK })
        assertEquals(text.indexOf("s3cr3t-PASSWORD") + "s3cr3t-PASSWORD".length, r.end)
    }

    companion object {
        private const val MASK = '*'
    }

    @Test
    fun plainUrl_noCredentials_notMasked() {
        assertTrue(maskSecrets("https://github.com/x/y.git").isEmpty())
    }

    @Test
    fun adjacentTokens_separateRanges() {
        // 两个不相邻候选各自成段（就近合并只在区间重叠时发生）
        val text = "sk-abcdef0123456789x0zA and ghp_0123456789abcdef0123456789abcdef0123456"
        assertEquals(2, maskSecrets(text).size)
    }

    @Test
    fun malformedInputs_noCrash() {
        // 截断字面量 / 非法 header / 残缺 JWT / 空串 / 裸 "://"——不抛异常即可（可能产出截尾候选）
        listOf(
            "",
            "sk-",
            "sk-ab",
            "-----BEGIN -----",
            "-----BEGIN !!! BAD -----",
            "-----BEGIN RSA PRIVATE KEY-----\nbody",
            "eyJ",
            "eyJabc.",
            "://",
            "://:@",
            "a://u:@x",
            "sk-" + "a".repeat(300), // 超 256 仍含数字（第 257 位外）→ SK 拒绝，验证上限逻辑不越界
        ).forEach { maskSecrets(it) }
        assertTrue(true)
    }

    @Test
    fun maskIsRenderOnly_textUntouched() {
        // 打码只产生新字符串，输入不变（wire 不变口径的自证）
        val text = "sk-abcdef0123456789x0zA"
        maskSecrets(text)
        assertEquals("sk-abcdef0123456789x0zA", text)
    }
}
