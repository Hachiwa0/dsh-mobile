package cloud.chii.dshmobile

import cloud.chii.dshmobile.ui.components.toolviews.detailsSummary
import cloud.chii.dshmobile.ui.components.toolviews.questionSummary
import cloud.chii.dshmobile.ui.components.toolviews.searchSummary
import cloud.chii.dshmobile.ui.components.toolviews.todoListSummary
import cloud.chii.dshmobile.ui.components.toolviews.webSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 任务 2.5-2.9：五类新视图的纯数据层解析测试（普通 JUnit，不起 Compose）。
// 数据来源口径见 ToolViewDataViews.kt 头注释（golden 只实抓到 bash，这里按
// 原生 model 文件字段构造样例 + 畸形输入的防御断言）。
class ToolViewDataViewsTest {

    // ---- 2.5 search ----

    @Test
    fun `searchSummary meta matches 形态 按文件分组`() {
        val meta = """
            {"truncated":false,"total":3,"shape":"matches","files":[
              {"path":"/a.kt","matches":[{"lineNumber":1,"line":"val x = 1"},
                                         {"lineNumber":5,"line":"val y = x"}]},
              {"path":"/b.kt","matches":[{"lineNumber":2,"line":"x"}]}]}
        """.trimIndent()
        val s = searchSummary("""{"pattern":"x","include":"*.kt"}""", meta, null)
        assertEquals(2, s.groups.size)
        assertEquals("/a.kt", s.groups[0].path)
        assertEquals(2, s.groups[0].matches.size)
        assertEquals(1L, s.groups[0].matches[0].lineNumber)
        assertEquals("x", s.pattern)
        assertEquals("*.kt", s.include)
        assertEquals(3L, s.total)
        assertFalse(s.needsCountPill)
    }

    @Test
    fun `searchSummary meta paths 形态 glob`() {
        val meta = """{"truncated":true,"total":10,"shape":"paths","paths":["/x/a","/x/b"]}"""
        val s = searchSummary("""{"pattern":"**" }""", meta, null)
        assertEquals(2, s.groups.size)
        assertTrue(s.needsCountPill) // truncated=true
        assertEquals(10L, s.total)
    }

    @Test
    fun `searchSummary output 兜底 grep 行解析与超长截断`() {
        // 12 条 path:line:text 命中：只展示前 SEARCH_MAX_LINES 行，胶囊出总数
        val output = (1..12).joinToString("\n") { "/f.kt:$it:line $it" }
        val s = searchSummary(null, null, output)
        // 展示上限 8 行（SEARCH_MAX_LINES，原生 CHAT_SEARCH_MAX_LINES 同值）
        assertEquals(8, s.shownLines)
        assertEquals(12L, s.total)
        assertTrue(s.needsCountPill)
        assertEquals("/f.kt", s.groups[0].path)
        // glob / ls 类：整行作为条目
        val ls = searchSummary(null, null, "a.txt\nb.txt")
        assertEquals(2, ls.groups.size)
        assertEquals("a.txt", ls.groups[0].path)
    }

    @Test
    fun `searchSummary 全空防御`() {
        val s = searchSummary(null, null, null)
        assertEquals(0, s.groups.size)
        assertFalse(s.needsCountPill)
        assertEquals(0L, s.total) // 兜底解析的空输出总数为 0（不是元数据缺失的 null）
        // 畸形 JSON 不抛
        searchSummary("broken", "not json", "x")
    }

    // ---- 2.6 web ----

    @Test
    fun `webSummary search 形态 sources 与 answer`() {
        val meta = """
            {"truncated":false,"sources":[
              {"url":"https://a.example","title":"A","snippet":"first"},
              {"url":"https://b.example"}],
             "answer":"综合结论"}
        """.trimIndent()
        val s = webSummary("""{"queries":["dsh android","kotlin"]}""", meta, null)
        assertEquals("search", s.kind)
        assertEquals(listOf("dsh android", "kotlin"), s.queries)
        assertEquals(2, s.sources.size)
        assertEquals("A", s.sources[0].title)
        assertEquals("综合结论", s.answer)
    }

    @Test
    fun `webSummary fetch 形态 状态码与 url 链接`() {
        val s = webSummary("""{"url":"https://x.example/page"}""", """{"url":"https://x.example/page","statusCode":200,"truncated":false}""", null)
        assertEquals("fetch", s.kind)
        assertEquals(200L, s.statusCode)
        assertEquals("https://x.example/page", s.url)
    }

    @Test
    fun `webSummary meta 缺失时 output 抓 URL 兜底`() {
        val s = webSummary("""{"url":"https://only.example"}""", null, "见 https://a.example/x 和 https://b.example。")
        assertEquals(2, s.sources.size)
        assertEquals("https://a.example/x", s.sources[0].url)
        // 行尾标点被截掉
        assertEquals("https://b.example", s.sources[1].url)
    }

    @Test
    fun `webSummary 全空防御`() {
        val s = webSummary(null, null, null)
        assertNull(s.kind)
        assertEquals(0, s.sources.size)
        webSummary("broken", "broken", "text")
    }

    // ---- 2.7 todo ----

    @Test
    fun `todoListSummary arguments todos 三态计数`() {
        val args = """
            {"todos":[{"content":"a","status":"completed"},
                      {"content":"b","status":"in_progress"},
                      {"content":"c","status":"pending"}]}
        """.trimIndent()
        val s = todoListSummary(args, null)
        assertEquals(3, s.todos.size)
        assertEquals(1, s.done)
        assertEquals(1, s.doing)
        assertEquals(1, s.pending)
        assertTrue(s.todos[1].known)
    }

    @Test
    fun `todoListSummary arguments 畸形时退回 meta`() {
        val meta = """{"todos":[{"content":"m","status":"completed"}]}"""
        assertEquals("m", todoListSummary("broken", meta).todos[0].content)
        // 缺 status 默认 pending；content 空白 / 非对象条目跳过
        val s = todoListSummary("""{"todos":[{"content":"  "},{"content":"ok"},{"status":"pending"}]}""", null)
        assertEquals(1, s.todos.size)
        assertEquals("pending", s.todos[0].status)
        assertEquals(0, todoListSummary(null, null).todos.size)
    }

    // ---- 2.8 question ----

    @Test
    fun `questionSummary 问题选项与多选标记`() {
        val args = """
            {"questions":[{"id":"q1","question":"选哪个?","header":"Confirm",
              "multi_select":true,
              "options":[{"label":"A","description":"first"},{"label":"B"}]}]}
        """.trimIndent()
        val s = questionSummary(args, null)
        assertEquals(1, s.questions.size)
        val q = s.questions[0]
        assertEquals("q1", q.id)
        assertEquals("Confirm", q.header)
        assertTrue(q.multiSelect)
        assertEquals(2, q.options.size)
        assertEquals("first", q.options[0].description)
        assertEquals(0, s.answeredCount) // 未回答
    }

    @Test
    fun `questionSummary output answers 已回答配对与跳过`() {
        val args = """{"questions":[{"id":"q1","question":"Q"},{"id":"q2","question":"Q2"}]}"""
        // PROTOCOL.md §14.2 核实结构：selected 空 + 无 custom = 跳过
        val output = """{"answers":[{"id":"q1","selected":["A"],"custom":"补充"},{"id":"q2","selected":[]}]}"""
        val s = questionSummary(args, output)
        assertEquals(2, s.answers.size)
        assertEquals(listOf("A"), s.answers[0].selected)
        assertEquals("补充", s.answers[0].custom)
        assertFalse(s.answers[0].skipped)
        assertTrue(s.answers[1].skipped)
        // output 非 JSON / 畸形 → 静默为未回答
        assertEquals(0, questionSummary(args, "not json").answers.size)
    }

    // ---- 2.9 details ----

    @Test
    fun `detailsSummary 标量键值表 跳过嵌套与超长`() {
        val args = """
            {"description":"跑一个子任务","prompt":"很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。很长的提示词，超过两百字的会被跳过。",
             "nested":{"a":1},"arr":[1,2],"count":3,"flag":true}
        """.trimIndent()
        val meta = """{"name":"agent-1","status":"completed"}"""
        val s = detailsSummary("subagent", args, meta, null)
        assertEquals("跑一个子任务", s.title) // description 作主打标题
        val labels = s.fields.map { it.label }
        assertTrue("name" in labels)
        assertTrue("status" in labels)
        assertTrue("count" in labels)
        assertTrue("flag" in labels)
        // 超长 prompt / 嵌套 nested / 数组 arr 都不进表
        assertFalse("prompt" in labels)
        assertFalse("nested" in labels)
        assertFalse("arr" in labels)
    }

    @Test
    fun `detailsSummary 无标量时 output 截断正文兜底`() {
        val s = detailsSummary("wait_agent", null, null, "x".repeat(500))
        assertNull(s.title)
        assertEquals(0, s.fields.size)
        assertEquals(401, s.body!!.length) // 400 字 + 省略号
        assertTrue(s.body!!.endsWith("…"))
        // 什么都没有：标题退回工具名
        val empty = detailsSummary("unknown_tool", null, null, null)
        assertEquals("unknown_tool", empty.title)
        assertTrue(empty.isEmpty)
    }
}
