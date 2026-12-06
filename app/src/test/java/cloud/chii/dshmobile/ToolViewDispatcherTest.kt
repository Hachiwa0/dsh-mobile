package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.components.toolviews.ToolView
import cloud.chii.dshmobile.ui.components.toolviews.toolView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 任务 2.1：分派表覆盖测试（普通 JUnit，不起 Compose）。
// 每类视图取代表性工具名断言路由；未注册名（含原生有视图但本阶段未落的 grep / ls）
// 必须回落 null（= UI 侧 GenericToolCard 兜底）。
class ToolViewDispatcherTest {

    @Test
    fun `bash 路由到终端视图`() {
        assertEquals(ToolView.Bash, toolView("bash"))
    }

    @Test
    fun `read 路由到读取视图`() {
        assertEquals(ToolView.Read, toolView("read"))
    }

    @Test
    fun `write edit apply_patch 路由到文件变更视图`() {
        assertEquals(ToolView.FileMutation, toolView("write"))
        assertEquals(ToolView.FileMutation, toolView("edit"))
        assertEquals(ToolView.FileMutation, toolView("apply_patch"))
    }

    @Test
    fun `未注册名回落 null`() {
        // ls：原生也没有专门视图（用户要求验证的「ls 类」）；
        // grep：原生有 search-row，但阶段 2.5 才落，本阶段必须兜底；
        // 完全未知的名字同样兜底。
        assertNull(toolView("ls"))
        assertNull(toolView("grep"))
        assertNull(toolView("totally_unknown_tool"))
        // 大小写敏感：工具名是小写字面量
        assertNull(toolView("Bash"))
    }
}
