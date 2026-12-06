package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.components.toolviews.presentedFiles
import cloud.chii.dshmobile.ui.components.toolviews.toolView
import cloud.chii.dshmobile.ui.components.toolviews.ToolView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.7「present 交付卡」数据来源单测。
 * 数据模型核实（2026-12-06）：dsh-tool-present/src/index.ts 入参 schema
 * `files:[{path(必填), description?}]`，output.render 产出每文件一行 `Presented <path>`；
 * golden 无实抓 present tool/call（只在 request/header 工具表出现），按原生模型防御式实现。
 */
class PresentCardParseTest {

    @Test
    fun `分派表注册 present 到交付视图`() {
        assertEquals(ToolView.Deliverable, toolView("present"))
    }

    @Test
    fun `结构化来源 arguments_files 提取路径与描述`() {
        val entries = presentedFiles(
            """{"files":[
                {"path":"docs/报告.pdf","description":"建模论文"},
                {"path":"figures/tech.pdf"}
            ]}""",
            null,
        )
        assertEquals(2, entries.size)
        assertEquals("docs/报告.pdf", entries[0].path)
        assertEquals("建模论文", entries[0].description)
        assertEquals("figures/tech.pdf", entries[1].path)
        assertEquals(null, entries[1].description)
    }

    @Test
    fun `回退来源 output 的 Presented 行`() {
        val entries = presentedFiles(null, "Presented a.txt\nPresented b/c.png\n无关行")
        assertEquals(listOf("a.txt", "b/c.png"), entries.map { it.path })
    }

    @Test
    fun `畸形输入防御式降级`() {
        assertTrue(presentedFiles("not-json", null).isEmpty())
        assertTrue(presentedFiles("""{"files":[{"description":"缺路径"}]}""", null).isEmpty())
        // 结构化来源存在但全坏 → 回退 output 行
        val entries = presentedFiles("""{"files":[{}]}""", "Presented x.txt")
        assertEquals(listOf("x.txt"), entries.map { it.path })
    }
}
