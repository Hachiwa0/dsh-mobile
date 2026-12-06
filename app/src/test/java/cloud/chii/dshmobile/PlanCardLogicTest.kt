package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.parseSubmittedPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A6「计划正文卡」解析单测：exit_plan_mode tool/call 入参 → PlanCard 纯函数
 * （基准对照原生 PKGS/dsh-client-ui-plan/src/client/plan.ts submittedPlan：
 * arguments 为 JSON 字符串、plan 字段为全文、卡题取首个 `# ` 行标题、畸形一律 null）。
 */
class PlanCardLogicTest {

    @Test
    fun parsesPlanMarkdown_andFirstHeadingTitle() {
        val args = """{"plan":"# 重构方案\n\n## 步骤\n\n1. 先读\n2. 再改"}"""
        val card = parseSubmittedPlan("call-1", 7L, args)!!
        assertEquals("plancall-1", card.key)
        assertEquals("call-1", card.callId)
        assertEquals(7L, card.turn)
        assertEquals("重构方案", card.title)
        assertEquals("# 重构方案\n\n## 步骤\n\n1. 先读\n2. 再改", card.markdown)
    }

    @Test
    fun titleTakesFirstHashHeading_andTrims() {
        val args = """{"plan":"前言段落\n\n#   标题一  \n\n# 标题二"}"""
        assertEquals("标题一", parseSubmittedPlan("c", null, args)?.title)
        // turn 缺失（历史分页等）也落卡，仅 turn=null
        assertNull(parseSubmittedPlan("c", null, args)?.turn)
    }

    @Test
    fun malformedInputsReturnNull() {
        assertNull(parseSubmittedPlan("c", 1L, null)) // 无入参
        assertNull(parseSubmittedPlan("c", 1L, "")) // 空入参
        assertNull(parseSubmittedPlan("c", 1L, "not-json{")) // 非 JSON
        assertNull(parseSubmittedPlan("c", 1L, """{"other":1}""")) // 缺 plan 字段
        assertNull(parseSubmittedPlan("c", 1L, """{"plan":"   "}""")) // 空白正文
        assertNull(parseSubmittedPlan("c", 1L, """["array"]""")) // 非对象入参
    }

    @Test
    fun noHeadingPlanStillLandsCard_withNullTitle() {
        // 原生 firstHeading 找不到标题时 submittedPlan 返回 undefined（不落卡）；安卓放宽：
        // 正文可用即落卡、标题回退 UI 默认「执行计划」——差异登记 docs/COVERAGE.md
        val card = parseSubmittedPlan("c", 2L, """{"plan":"无标题正文"}""")!!
        assertNull(card.title)
        assertEquals("无标题正文", card.markdown)
    }
}
