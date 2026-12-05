package cloud.chii.dshmobile

import cloud.chii.dshmobile.feature.glm.parseGlmQuota
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GLM 额度解析单测（data/GlmClient.kt parseGlmQuota；样例 JSON 内嵌，
 * 字段语义对齐 dsh-glm-quota-command 插件实测：data.limits[] 中
 * unit==3&&number==5 = 5 小时窗口、type=CREDIT_LIMIT = 积分、data.level = 档位）。
 */
class GlmQuotaParseTest {

    private fun parse(s: String) = parseGlmQuota(Json.parseToJsonElement(s).jsonObject)

    /** 完整信封：5 小时窗口（unit=3 number=5）+ 积分（CREDIT_LIMIT），level 取 data.level。 */
    private val full = """
        {"code":200,"success":true,"msg":"ok","data":{"limits":[
            {"type":"TOKEN_LIMIT","unit":3,"number":5,"usage":300,"currentValue":500,
             "remaining":180,"percentage":40,"nextResetTime":1765000000000,"data":{"level":"lite"}},
            {"type":"CREDIT_LIMIT","unit":1,"number":1,"usage":456,"currentValue":1000,
             "remaining":544,"percentage":45.6,"nextResetTime":0,"data":{"level":"lite"}}
        ]}}
    """.trimIndent()

    @Test
    fun `完整信封解析窗口与积分`() {
        val v = parse(full)
        assertNotNull(v)
        assertEquals("lite", v!!.level)
        assertEquals(40.0, v.winUsedPct!!, 1e-9)
        assertEquals("180", v.winRemainingText) // formatTokens(180) = "180"
        assertEquals(1765000000000L, v.winResetAt)
        assertEquals("544", v.creditRemainingText)
        assertEquals(45.6, v.creditUsedPct!!, 1e-9)
        assertTrue(v.fetchedAtMs > 0)
    }

    @Test
    fun `仅有积分无窗口时窗口字段为空`() {
        val v = parse(
            """{"code":200,"data":{"limits":[
                {"type":"CREDIT_LIMIT","unit":1,"number":1,"remaining":1234,"percentage":0,"nextResetTime":0}
            ]}}""",
        )
        assertNotNull(v)
        assertNull(v!!.level) // 无 data.level → null
        assertNull(v.winUsedPct)
        assertNull(v.winRemainingText)
        assertNull(v.winResetAt)
        assertEquals("1,234", v.creditRemainingText) // 千分位分组
        assertEquals(0.0, v.creditUsedPct!!, 1e-9)
    }

    @Test
    fun `字符串数值与小数剩余`() {
        val v = parse(
            """{"limits":[
                {"type":"TOKEN_LIMIT","unit":3,"number":5,"remaining":180.5,"percentage":"62.4",
                 "nextResetTime":1765000000000.0,"data":{"level":"pro"}},
                {"type":"CREDIT_LIMIT","remaining":1234.5,"percentage":12.34}
            ]}""",
        )
        assertNotNull(v)
        assertEquals("pro", v!!.level)
        assertEquals(62.4, v.winUsedPct!!, 1e-9)
        assertEquals("180.5", v.winRemainingText) // 小数剩余保留 1 位
        assertEquals(1765000000000L, v.winResetAt) // 浮点毫秒 → Long
        assertEquals("1,234.5", v.creditRemainingText)
        assertEquals(12.34, v.creditUsedPct!!, 1e-9)
    }

    @Test
    fun `无 limits 空数组或无命中项返回 null`() {
        assertNull(parse("""{"code":200,"data":{}}""")) // 无 limits
        assertNull(parse("""{"code":200,"data":{"limits":[]}}""")) // 空数组
        assertNull(parse("""{"code":200,"data":{"limits":[
            {"type":"TOKEN_LIMIT","unit":2,"number":1,"remaining":10,"percentage":5}
        ]}}""")) // 无 5h 窗口也无积分
        assertNull(parseGlmQuota(kotlinx.serialization.json.buildJsonObject { })) // 空对象
    }

    /** 直接传 data 对象（无信封）同样受理；nextResetTime 缺失 → winResetAt null。 */
    @Test
    fun `裸 data 形态与缺失 nextResetTime`() {
        val v = parse(
            """{"limits":[
                {"type":"TOKEN_LIMIT","unit":3,"number":5,"remaining":10,"percentage":90}
            ]}""",
        )
        assertNotNull(v)
        assertEquals(90.0, v!!.winUsedPct!!, 1e-9)
        assertEquals("10", v.winRemainingText)
        assertNull(v.winResetAt)
        assertNull(v.creditRemainingText)
        assertNull(v.creditUsedPct)
    }
}
