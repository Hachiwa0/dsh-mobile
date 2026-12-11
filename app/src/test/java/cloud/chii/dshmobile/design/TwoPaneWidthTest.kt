package cloud.chii.dshmobile.design

import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * U10 两栏分界纯函数测试：只有 Expanded（≥840dp，M3 规范）进两栏；
 * Compact/Medium 保持现状单栏 + Modal 抽屉。分界本身只允许出现在
 * design/WindowSizeClass.kt 一处（不许 dp 阈值散落）。
 */
class TwoPaneWidthTest {

    @Test
    fun `only Expanded enters two pane`() {
        assertTrue(isTwoPaneWidth(WindowWidthSizeClass.Expanded))
        assertFalse(isTwoPaneWidth(WindowWidthSizeClass.Compact))
        assertFalse(isTwoPaneWidth(WindowWidthSizeClass.Medium))
    }

    @Test
    fun `official width buckets map to expected two pane decision`() {
        // 官方分档示例宽（dp）：手机竖屏 411 / 手机横屏 800 / 平板 1000
        fun ofWidth(dp: Int) = isTwoPaneWidth(windowWidthSizeClassOf(dp.toFloat()))
        assertTrue("1000dp（平板）应为两栏", ofWidth(1000))
        assertFalse("800dp（手机横屏 / Medium）应保持单栏", ofWidth(800))
        assertFalse("411dp（手机竖屏 / Compact）应保持单栏", ofWidth(411))
        // 分界点两侧：599 单栏 / 600 仍是 Medium 单栏 / 840 才两栏
        assertFalse(ofWidth(599))
        assertFalse(ofWidth(600))
        assertTrue(ofWidth(840))
    }
}
