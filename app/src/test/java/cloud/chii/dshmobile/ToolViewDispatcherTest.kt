package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.components.toolviews.ToolView
import cloud.chii.dshmobile.ui.components.toolviews.toolView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 任务 2.1 + 2.5-2.9：分派表覆盖测试（普通 JUnit，不起 Compose）。
// 每类视图取代表性工具名断言路由（专名精确匹配 + details 前缀路由）；
// 全部未命中的名字必须回落 null（= UI 侧 GenericToolCard 兜底）。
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
    fun `任务25 检索视图路由 grep glob ls`() {
        assertEquals(ToolView.Search, toolView("grep"))
        assertEquals(ToolView.Search, toolView("glob"))
        // ls 类纯文本输出走同视图的 output 兜底解析（任务 2.5「grep/glob/ls 类」口径）
        assertEquals(ToolView.Search, toolView("ls"))
    }

    @Test
    fun `任务26 网页视图路由 web_search web_fetch`() {
        assertEquals(ToolView.Web, toolView("web_search"))
        assertEquals(ToolView.Web, toolView("web_fetch"))
    }

    @Test
    fun `任务27 清单视图路由 todo_write`() {
        assertEquals(ToolView.Todo, toolView("todo_write"))
    }

    @Test
    fun `任务28 提问视图路由 ask_user_question`() {
        assertEquals(ToolView.Question, toolView("ask_user_question"))
    }

    @Test
    fun `任务29 详情视图路由 专名与前缀`() {
        // 专名精确匹配（原生 control-details-model.ts switch 清单的散名）
        assertEquals(ToolView.Details, toolView("subagent"))
        assertEquals(ToolView.Details, toolView("list_agents"))
        assertEquals(ToolView.Details, toolView("wait_agent"))
        assertEquals(ToolView.Details, toolView("create_goal"))
        assertEquals(ToolView.Details, toolView("lsp"))
        // 前缀路由：未知 schedule / job / workflow 等系列名归 Details
        assertEquals(ToolView.Details, toolView("schedule_unknown_xyz"))
        assertEquals(ToolView.Details, toolView("job_output"))
        assertEquals(ToolView.Details, toolView("workflow"))
        assertEquals(ToolView.Details, toolView("office_render"))
        assertEquals(ToolView.Details, toolView("terminal_read"))
        assertEquals(ToolView.Details, toolView("team_task_list"))
        assertEquals(ToolView.Details, toolView("goal_unknown"))
        assertEquals(ToolView.Details, toolView("subagent_flash"))
    }

    @Test
    fun `未注册名回落 null`() {
        // 完全未知、非前缀命中、大小写不同的名字一律兜底
        assertNull(toolView("totally_unknown_tool"))
        assertNull(toolView("agents")) // 前缀是 subagent_ / 精确是 list_agents，不带前缀不命中
        assertNull(toolView("Web_search"))
        assertNull(toolView("Bash"))
    }
}
