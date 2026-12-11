package cloud.chii.dshmobile

import cloud.chii.dshmobile.design.DshFontDelta
import org.junit.Assert.assertEquals
import org.junit.Test

/** U6 字号 delta 机制（design/DshFontDelta.kt 纯函数）：delta / 字号 / 行高 1.714 比例联动。 */
class DshFontDeltaTest {
    @Test
    fun `delta is setting minus 14`() {
        assertEquals(-2, DshFontDelta.of(12))
        assertEquals(0, DshFontDelta.of(14))
        assertEquals(6, DshFontDelta.of(20))
    }

    @Test
    fun `font scales by delta`() {
        assertEquals(14, DshFontDelta.fontSp(16, -2))
        assertEquals(16, DshFontDelta.fontSp(16, 0))
        assertEquals(22, DshFontDelta.fontSp(16, 6))
    }

    @Test
    fun `line height follows at 1_714 ratio`() {
        // 1.714 × 2 = 3.428 → 四舍五入 3
        assertEquals(29, DshFontDelta.lineSp(26, 2))
        // 1.714 × (-2) = -3.428 → 四舍五入 -3
        assertEquals(17, DshFontDelta.lineSp(20, -2))
        // delta 0 不动
        assertEquals(26, DshFontDelta.lineSp(26, 0))
    }
}
