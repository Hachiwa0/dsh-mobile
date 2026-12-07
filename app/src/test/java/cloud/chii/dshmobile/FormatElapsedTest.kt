package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.formatElapsed
import org.junit.Assert.assertEquals
import org.junit.Test

/** B6「深度求索中，用时 X」计时格式化（原生分+秒口径）。 */
class FormatElapsedTest {
    @Test
    fun `under a minute shows seconds only`() = assertEquals("34秒", formatElapsed(34))

    @Test
    fun `minutes and seconds`() = assertEquals("3分34秒", formatElapsed(214))

    @Test
    fun `zero seconds still renders zero`() = assertEquals("0秒", formatElapsed(0))

    @Test
    fun `hours segment included`() = assertEquals("1时2分3秒", formatElapsed(3723))

    @Test
    fun `whole minute omits seconds-none case`() = assertEquals("2分0秒", formatElapsed(120))
}
