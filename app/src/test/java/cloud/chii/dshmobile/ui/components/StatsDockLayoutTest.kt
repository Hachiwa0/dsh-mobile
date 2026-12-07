package cloud.chii.dshmobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** StatsDock 等比缩放/宽度估算纯函数单测（user 12-06 反馈：胶囊右侧溢出、轮/步大间隔的回归保护）。 */
class StatsDockLayoutTest {

    private fun assertNear(expected: Float, actual: Float, tol: Float = 0.01f) {
        assertTrue("expected=$expected actual=$actual", abs(expected - actual) <= tol)
    }

    // ---------- 字符宽度系数 ----------

    @Test
    fun charWidthFactor_cjkIsFullEm() {
        assertNear(1.0f, dockCharWidthFactor('轮'))
        assertNear(1.0f, dockCharWidthFactor('步'))
    }

    @Test
    fun charWidthFactor_asciiDigitsAreNarrowerThanCjk() {
        assertTrue(dockCharWidthFactor('3') < dockCharWidthFactor('轮'))
        assertTrue(dockCharWidthFactor('/') < dockCharWidthFactor('3'))
    }

    // ---------- 文本宽度估算 ----------

    @Test
    fun estimateTextWidth_scalesLinearlyWithFontSize() {
        val w12 = estimateTextWidthDp("123轮", 12f)
        val w24 = estimateTextWidthDp("123轮", 24f)
        assertNear(w12 * 2f, w24)
    }

    @Test
    fun estimateTextWidth_emptyTextIsZero() {
        assertNear(0f, estimateTextWidthDp("", 12f))
    }

    // ---------- 胶囊需求宽 ----------

    @Test
    fun pillRequiredWidth_singleSegment_noSeparatorGaps() {
        // 1 段：icon + icon-文字间距 + 文本宽 + 左右内边距，无「·」与段间距
        val expected = 16f + DockLayout.ICON_TEXT_GAP_DP +
            estimateTextWidthDp("12/34", 12f) + DockLayout.PILL_HPADDING_DP * 2
        assertNear(expected, pillRequiredWidthDp(listOf("12/34"), 12f, 16f))
    }

    @Test
    fun pillRequiredWidth_twoSegments_includesSeparatorAndGaps() {
        // 2 段：夹 1 个「·」（含分隔符宽度），共 3 个段间距（seg · seg）
        val textW = estimateTextWidthDp("3轮2步", 12f) + estimateTextWidthDp("·", 12f) + estimateTextWidthDp("45.2 tok/s", 12f)
        val expected = 16f + DockLayout.ICON_TEXT_GAP_DP + textW +
            DockLayout.SEGMENT_GAP_DP * 3 + DockLayout.PILL_HPADDING_DP * 2
        assertNear(expected, pillRequiredWidthDp(listOf("3轮2步", "45.2 tok/s"), 12f, 16f))
    }

    @Test
    fun pillRequiredWidth_emptySegmentsIsZero() {
        assertNear(0f, pillRequiredWidthDp(emptyList(), 12f, 16f))
    }

    // ---------- 缩放系数 ----------

    @Test
    fun dockScale_wideEnoughReturnsOne() {
        assertNear(1f, dockScaleFactor(availableWidthDp = 400f, requiredWidthDp = 200f))
    }

    @Test
    fun dockScale_narrowScalesProportionally() {
        assertNear(0.5f, dockScaleFactor(availableWidthDp = 100f, requiredWidthDp = 200f))
    }

    @Test
    fun dockScale_degenerateInputsReturnOne() {
        assertNear(1f, dockScaleFactor(0f, 200f))
        assertNear(1f, dockScaleFactor(300f, 0f))
    }

    @Test
    fun dockScale_scaledWidthNeverExceedsAvailable() {
        val scale = dockScaleFactor(availableWidthDp = 90f, requiredWidthDp = 300f)
        assertTrue(300f * scale <= 90f + 0.01f)
    }

    // ---------- 字号/图标下限 ----------

    @Test
    fun fontSize_hasFloorAtMin() {
        assertNear(DockLayout.FONT_MIN_SP, dockFontSizeSp(0.1f))
        assertNear(DockLayout.FONT_BASE_SP, dockFontSizeSp(1f))
    }

    @Test
    fun iconSize_hasFloorAtMin() {
        assertNear(DockLayout.ICON_MIN_DP, dockIconSizeDp(0.1f))
        assertNear(DockLayout.ICON_BASE_DP, dockIconSizeDp(1f))
    }

    // ---------- 胶囊文字段 ----------

    @Test
    fun activitySegments_noSpacesAroundTurnStep() {
        val segs = activityPillSegments(turns = 3, steps = 12, speed = "45.2 tok/s", compact = false)
        assertEquals(listOf("3轮12步", "45.2 tok/s"), segs)
        assertTrue(segs.none { it.contains(" ") && it.startsWith("3") }) // 轮/步紧排，不再有空格间隔
    }

    @Test
    fun activitySegments_zeroStepsHidden() {
        assertTrue(activityPillSegments(3, 0, "45 tok/s", compact = false).isEmpty())
    }

    @Test
    fun activitySegments_compactKeepsSlashForm() {
        assertEquals(listOf("3/12"), activityPillSegments(3, 12, null, compact = true))
    }

    @Test
    fun activitySpeedText_gatedByLlmMsAndDecodeTokens() {
        assertEquals("45 tok/s", activitySpeedText(llmMs = 1000, decodeTokens = 45)) // 整数速度不带小数
        assertEquals(null, activitySpeedText(llmMs = 0, decodeTokens = 45))
        assertEquals(null, activitySpeedText(llmMs = 1000, decodeTokens = 0))
    }

    @Test
    fun usageSegments_fullAndCompact() {
        assertEquals(listOf("12.2K tok", "命中87%"), usagePillSegments(12200, "87", compact = false))
        assertEquals(listOf("12.2K"), usagePillSegments(12200, "87", compact = true))
    }

    @Test
    fun usageSegments_withoutCacheHitSingleSegment() {
        assertEquals(listOf("300 tok"), usagePillSegments(300, null, compact = false))
    }
}
