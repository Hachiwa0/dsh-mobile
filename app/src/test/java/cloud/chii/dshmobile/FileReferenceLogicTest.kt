package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.FileRefCandidate
import cloud.chii.dshmobile.store.FileReferenceLogic
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.2「@ 引用」纯逻辑单测：@ token 提取（对照原生 dsh-file-reference/src/grammar.ts
 * activeAtToken，grammar.ts:26-38）、注入文本构造（formatFileMention，grammar.ts:48-60）、
 * 目录展开（drill）/选中注入（pick）、fileReferences/list 回值解析。
 */
class FileReferenceLogicTest {

    // ---- query 提取（@abc 空格截止；@ 须在行首/空白后；引号形态 @"）----

    @Test
    fun `draft starting with at word extracts query`() {
        val t = FileReferenceLogic.activeAtToken("@src")
        assertEquals("@src", t?.prefix)
        assertEquals("src", t?.query)
        assertEquals(false, t?.quoted)
    }

    @Test
    fun `trailing at word after chinese text extracts query`() {
        val t = FileReferenceLogic.activeAtToken("看一下 @app/s")
        assertEquals("app/s", t?.query)
    }

    @Test
    fun `at token ends at whitespace`() {
        // @词后已有空白且光标在尾部 → token 已终止（不再触发菜单）
        assertNull(FileReferenceLogic.activeAtToken("@src main"))
    }

    @Test
    fun `at inside email does not trigger`() {
        // @ 不在行首/空白后（邮箱 a@b）→ 不触发（对照原生 (?:^|\s) 前置约束）
        assertNull(FileReferenceLogic.activeAtToken("联系 a@b.com"))
    }

    @Test
    fun `bare at lists root with empty query`() {
        val t = FileReferenceLogic.activeAtToken("看 @")!!
        assertEquals("", t.query)
        assertEquals("@", t.prefix)
    }

    @Test
    fun `quoted form captures path with spaces and marks quoted`() {
        val t = FileReferenceLogic.activeAtToken("@\"my dir/fi")
        assertTrue(t!!.quoted)
        assertEquals("@\"my dir/fi", t.prefix)
        assertEquals("my dir/fi", t.query)
    }

    @Test
    fun `no trigger without at`() {
        assertNull(FileReferenceLogic.activeAtToken("普通消息"))
    }

    // ---- 注入文本构造（对照原生 formatFileMention）----

    @Test
    fun `file mention is plain at path`() {
        assertEquals("@src/main.kt", FileReferenceLogic.formatMention("src/main.kt", isDirectory = false))
    }

    @Test
    fun `directory mention keeps trailing slash`() {
        assertEquals("@src/", FileReferenceLogic.formatMention("src", isDirectory = true))
    }

    @Test
    fun `path with whitespace uses quoted grammar`() {
        assertEquals("@\"a b.txt\"", FileReferenceLogic.formatMention("a b.txt", isDirectory = false))
        // 目录含空白：引号保持开着（@"a /），可继续下钻（对照原生 `@"${path}` 分支）
        assertEquals("@\"a b/", FileReferenceLogic.formatMention("a b", isDirectory = true))
    }

    @Test
    fun `preserveQuote keeps quote open for plain directory`() {
        assertEquals("@\"src/", FileReferenceLogic.formatMention("src", isDirectory = true, preserveQuote = true))
        assertEquals("@\"src\"", FileReferenceLogic.formatMention("src", isDirectory = false, preserveQuote = true))
    }

    @Test
    fun `path with quote char cannot be represented`() {
        assertNull(FileReferenceLogic.formatMention("a\"b.txt", isDirectory = false))
    }

    // ---- 目录展开（默认动词）与选中注入（次级动词）----

    private fun token() = FileReferenceLogic.activeAtToken("看 @sr")!!

    @Test
    fun `drill replaces token with directory path and keeps menu query`() {
        // 默认动词「进入目录」：@sr → @app/，尾部斜杠使 token 不终止 → 菜单继续按 app/ 过滤
        val out = FileReferenceLogic.applyDrill("看 @sr", token(), "app")
        assertEquals("看 @app/", out)
        assertEquals("app/", FileReferenceLogic.activeAtToken(out)?.query)
    }

    @Test
    fun `pick replaces token with atomic reference`() {
        // 次级动词「选中此项」：token 换成完整引用文本，草稿其余部分保留
        assertEquals("看 @src/main.kt", FileReferenceLogic.applyPick("看 @sr", token(), "src/main.kt", isDirectory = false))
        assertEquals("看 @app/", FileReferenceLogic.applyPick("看 @sr", token(), "app", isDirectory = true))
    }

    @Test
    fun `quoted token drills keep quote open`() {
        val draft = "@\"my "
        val tok = FileReferenceLogic.activeAtToken(draft)!!
        assertTrue(tok.quoted)
        val out = FileReferenceLogic.applyDrill(draft, tok, "a b")
        assertEquals("@\"a b/", out) // 引号不闭合，继续下钻（对照原生目录 + preserveQuote 分支）
    }

    @Test
    fun `unsafe path pick leaves draft unchanged`() {
        assertEquals("看 @sr", FileReferenceLogic.applyPick("看 @sr", token(), "a\"b", isDirectory = false))
    }

    // ---- 回值解析（防御式）----

    @Test
    fun `parse candidates from wire value array`() {
        // typert unary 回值形状 {value: [...]}；防御式：残缺元素跳过，根异常 → 空表
        val ok = kotlinx.serialization.json.buildJsonArray {
            add(buildJsonObject { put("path", "app"); put("kind", "directory") })
            add(buildJsonObject { put("path", "README.md"); put("kind", "file") })
            add(buildJsonObject { put("path", ""); put("kind", "file") }) // 空 path 跳过
        }
        val wire = kotlinx.serialization.json.buildJsonObject { put("value", ok) }
        assertEquals(
            listOf(FileRefCandidate("app", true), FileRefCandidate("README.md", false)),
            FileReferenceLogic.parseCandidates(wire),
        )
        // value 不是数组 → 空表；根为 null → 空表
        val bad = buildJsonObject { putJsonObject("value") { put("path", "x") } }
        assertEquals(0, FileReferenceLogic.parseCandidates(bad).size)
        assertEquals(0, FileReferenceLogic.parseCandidates(null).size)
    }

    @Test
    fun `candidate kind other than directory is file`() {
        val ok = kotlinx.serialization.json.buildJsonArray {
            add(buildJsonObject { put("path", "x.bin"); put("kind", "symlink") })
        }
        val wire = kotlinx.serialization.json.buildJsonObject { put("value", ok) }
        assertEquals(listOf(FileRefCandidate("x.bin", false)), FileReferenceLogic.parseCandidates(wire))
    }
}
