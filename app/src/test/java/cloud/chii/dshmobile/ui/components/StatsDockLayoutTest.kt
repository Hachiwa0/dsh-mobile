package cloud.chii.dshmobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Dock 布局常量守卫（守护测试）。
 *
 * 背景：dock 曾实现一套「等比缩小」逻辑（字号 12→10、图标 16→12、手写字符宽度估算表），
 * 结果窄屏仍裁字、胶囊高度不固定。原生 `dsh-client-ui-chat/src/client/chat/StatsPills.module.css`
 * **没有缩放机制**：字号 12px、图标 14×14 恒定，溢出交给 `text-overflow: ellipsis`。
 *
 * 本测试锁死与原生一致的常量，任何"再引入缩放"的改动都会在这里变红。
 * 原生出处见 [DockLayout] 的文档注释。
 */
class StatsDockLayoutTest {

    @Test
    fun contextPercentRoundsAndClampsProviderOccupancy() {
        assertEquals(29, contextPercent(286_000, 1_000_000))
        assertEquals(100, contextPercent(Long.MAX_VALUE, 1))
        assertEquals(0, contextPercent(0, 1))
        assertEquals(null, contextPercent(10, 0))
        assertEquals(null, contextPercent(null, 100))
    }

    @Test
    fun fontIsTwelveSp_neverScaled() {
        // 原生 .anchor font-size: calc(13px - 1px)
        assertEquals(12f, DockLayout.FONT_SP, 0f)
    }

    @Test
    fun iconIsFourteenDp_neverScaled() {
        // 原生 .pill svg { width: 14px; height: 14px }
        assertEquals(14f, DockLayout.ICON_DP, 0f)
    }

    @Test
    fun pillHeightIsTwentyTwo() {
        // 原生 .pill line-height 20px + padding 1px×2
        assertEquals(22f, DockLayout.PILL_HEIGHT_DP, 0f)
        assertEquals(20f + 1f * 2f, DockLayout.PILL_HEIGHT_DP, 0f)
    }

    @Test
    fun gapsMatchNative() {
        assertEquals("dock gap（原生 12px）", 12f, DockLayout.CAPSULE_GAP_DP, 0f)
        assertEquals("icon-文字 gap（原生 .pill gap 6px）", 6f, DockLayout.ICON_TEXT_GAP_DP, 0f)
        assertEquals("「·」两侧间距（原生 .sep margin 0 6px）", 6f, DockLayout.SEGMENT_GAP_DP, 0f)
        assertEquals("胶囊水平内边距（原生 padding 1px 8px）", 8f, DockLayout.PILL_HPADDING_DP, 0f)
        assertEquals("dock 上内边距（原生 padding-top 4px）", 4f, DockLayout.DOCK_TOP_PADDING_DP, 0f)
    }

    @Test
    fun activityPillSegments_keepNativeShape() {
        // 常规：轮/步紧排 + 速度段
        assertEquals(
            listOf("3轮5步", "12.5 tok/s"),
            activityPillSegments(turns = 3, steps = 5, speed = "12.5 tok/s", compact = false),
        )
        // 紧凑：只留合并计数
        assertEquals(
            listOf("3/5"),
            activityPillSegments(turns = 3, steps = 5, speed = "12.5 tok/s", compact = true),
        )
        // 无步骤 → 胶囊整体隐藏
        assertEquals(emptyList<String>(), activityPillSegments(turns = 0, steps = 0, speed = null, compact = false))
    }

    @Test
    fun usagePillSegments_keepNativeShape() {
        assertEquals(listOf("1.2K tok", "命中87%"), usagePillSegments(1200L, "87", compact = false))
        assertEquals(listOf("1.2K"), usagePillSegments(1200L, "87", compact = true))
    }

    @Test
    fun speedTextOmitsWhenNoData() {
        assertEquals(null, activitySpeedText(llmMs = 0, decodeTokens = 0))
        assertEquals(null, activitySpeedText(llmMs = 1000, decodeTokens = 0))
        assertEquals("10 tok/s", activitySpeedText(llmMs = 1000, decodeTokens = 10))
    }
}
