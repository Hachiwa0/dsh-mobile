package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.components.toolviews.DiffStat
import cloud.chii.dshmobile.ui.components.toolviews.bashCommand
import cloud.chii.dshmobile.ui.components.toolviews.countDiffLines
import cloud.chii.dshmobile.ui.components.toolviews.diffStatFromMeta
import cloud.chii.dshmobile.ui.components.toolviews.looksLikeUnifiedDiff
import cloud.chii.dshmobile.ui.components.toolviews.needsCapsule
import cloud.chii.dshmobile.ui.components.toolviews.mutationPath
import cloud.chii.dshmobile.ui.components.toolviews.parseBashExit
import cloud.chii.dshmobile.ui.components.toolviews.readSummary
import cloud.chii.dshmobile.ui.components.toolviews.unifiedDiffStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 任务 2.2-2.4：工具视图纯数据层单测（普通 JUnit）——
// 覆盖 bash 退出状态提取（含 golden 实样：标记缺失 = 成功不出胶囊）、
// diff 增删统计（meta.diffs 主路径 + 统一 diff 文本降级路径）、
// 防御式解析的畸形输入不 crash。
class ToolViewDataTest {

    // ---- diff 统计基准函数（任务 2.4 统计口径）----

    @Test
    fun `countDiffLines 行数口径 - added 等于 newText 行数 removed 等于 oldText 行数`() {
        // 单行替换：+1 / −1
        assertEquals(DiffStat(1, 1), countDiffLines("old", "new"))
        // 多行块替换：+3 / −2
        assertEquals(DiffStat(3, 2), countDiffLines("a\nb", "x\ny\nz"))
        // 纯新增（oldText=null，write / 新文件场景）：+N / −0
        assertEquals(DiffStat(2, 0), countDiffLines(null, "a\nb"))
        // 空文本写入：+0 / −0（isEmpty 不出胶囊）
        assertEquals(DiffStat(0, 0), countDiffLines(null, ""))
    }

    @Test
    fun `diffStatFromMeta 解析 dsh-tool-fs 的 meta diffs 主路径`() {
        val meta = """{"path":"a.kt","diffs":[
            {"path":"a.kt","oldText":"fun a() {}","newText":"fun b() {\n}\n"},
            {"path":"a.kt","oldText":null,"newText":"tail"}]}"""
        assertEquals(DiffStat(4, 1), diffStatFromMeta(meta))
    }

    @Test
    fun `diffStatFromMeta 畸形或缺 diffs 返回 null 走降级`() {
        assertNull(diffStatFromMeta(null))
        assertNull(diffStatFromMeta(""))
        assertNull(diffStatFromMeta("不是JSON"))
        assertNull(diffStatFromMeta("""{"cwd":"/tmp"}"""))                 // bash 的 meta，无 diffs
        assertNull(diffStatFromMeta("""{"diffs":[]}"""))                   // 空数组
        assertNull(diffStatFromMeta("""{"diffs":[{"newText":123}]}"""))    // newText 非字符串
        assertNull(diffStatFromMeta("""{"diffs":"x"}"""))                  // diffs 非数组
    }

    @Test
    fun `unifiedDiffStat 统一 diff 文本降级路径统计`() {
        val diff = """
            diff --git a/f.kt b/f.kt
            +++ b/f.kt
            --- a/f.kt
            @@ -1,3 +1,3 @@
             context
            -removed
            +added1
            +added2
        """.trimIndent()
        assertEquals(DiffStat(2, 1), unifiedDiffStat(diff))
        assertTrue(looksLikeUnifiedDiff(diff))
        // 没有 ± 行 → 不是 diff，返回 null
        assertNull(unifiedDiffStat("普通输出\n两行"))
        assertFalse(looksLikeUnifiedDiff("普通输出"))
        assertNull(unifiedDiffStat(null))
    }

    // ---- bash 退出状态（任务 2.2，golden 实样口径）----

    @Test
    fun `parseBashExit 尾部 exit code 标记被剥出`() {
        val info = parseBashExit("out line\n[exit code: 2]", null)
        assertEquals("out line", info.output)
        assertTrue(info.exit.needsCapsule())
    }

    @Test
    fun `parseBashExit 零退出码不出胶囊`() {
        val info = parseBashExit("ok\n[exit code: 0]", null)
        assertEquals("ok", info.output)
        assertFalse(info.exit.needsCapsule())
    }

    @Test
    fun `parseBashExit 信号与缺失码出胶囊`() {
        val s = parseBashExit("x\n[killed by signal: SIGKILL]", null)
        assertTrue(s.exit.needsCapsule())
        val m = parseBashExit("y\n[exit code: null]", null)
        assertTrue(m.exit.needsCapsule())
    }

    @Test
    fun `parseBashExit 无标记 - 按 golden 实样视为成功不出胶囊`() {
        // golden public-deflate-tool-follow.jsonl 的 bash result：正文末尾无标记行
        val info = parseBashExit("总计 8\ndrwx------ 2 hachiware hachiware 4096\n", """{"cwd":"/tmp/ws"}""")
        assertFalse(info.exit.needsCapsule())
        assertEquals("总计 8\ndrwx------ 2 hachiware hachiware 4096\n", info.output)
    }

    @Test
    fun `parseBashExit 空输出与畸形 meta 不 crash`() {
        assertFalse(parseBashExit(null, null).exit.needsCapsule())
        assertFalse(parseBashExit("", "not json").exit.needsCapsule())
        // meta 兼容路径：output 无标记但 meta 带 exitCode
        assertTrue(parseBashExit("boom", """{"exitCode":127}""").exit.needsCapsule())
    }

    // ---- read / fs 路径与摘要的防御式解析 ----

    @Test
    fun `readSummary 路径优先 arguments 退回 meta`() {
        val s = readSummary(
            """{"file_path":"/w/a.kt","offset":10}""",
            """{"path":"/w/a.kt","offset":10,"totalLines":42,"lines":[]}""",
        )
        assertEquals("/w/a.kt", s.path)
        assertEquals(42L, s.totalLines)
        assertEquals(10L, s.offset)
        // arguments 畸形时退回 meta.path
        assertEquals("/w/b.kt", readSummary("broken", """{"path":"/w/b.kt"}""").path)
        assertNull(readSummary(null, null).path)
    }

    @Test
    fun `mutationPath 与 bashCommand 防御式取值`() {
        assertEquals("/w/c.kt", mutationPath("""{"file_path":"/w/c.kt"}""", null))
        assertEquals("/w/d.kt", mutationPath(null, """{"path":"/w/d.kt"}"""))
        assertNull(mutationPath(null, null))
        assertEquals("ls -la", bashCommand("""{"command":"ls -la"}"""))
        assertNull(bashCommand(null))
    }
}
