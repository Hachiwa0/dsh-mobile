package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.parseUserRefs
import cloud.chii.dshmobile.model.FileRef
import cloud.chii.dshmobile.model.FolderRef
import cloud.chii.dshmobile.model.SessionRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A3 用户引用解析测试（指导书验收：文件/目录/会话/混合/畸形 5 种输入）。
 * wire 形态对照原生：
 *  - 文件 `@path` / `@"path with spaces"`（dsh-file-reference/src/grammar.ts formatFileMention）；
 *  - 目录带尾 `/`（dsh-client-ui-reference/src/client/user-text-rules.ts nextPath）；
 *  - 会话 `@[label](dsh-session:BASE64URL)`（dsh-session-reference/src/uri.ts，payload =
 *    sessionId 的 JSON 字符串 base64url，须 canonical）。
 */
class ParseUserRefsTest {

    /** 与原生 encodeSessionReferenceUri 同口径：JSON 字符串 → base64url。 */
    private fun sessionUri(sessionId: String): String {
        val payload = kotlinx.serialization.json.JsonPrimitive(sessionId).toString()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 6) {
                bits -= 6
                sb.append(alphabet[(buffer shr bits) and 0x3f])
            }
        }
        if (bits > 0) sb.append(alphabet[(buffer shl (6 - bits)) and 0x3f])
        return "dsh-session:$sb"
    }

    @Test
    fun fileRef_plainAndQuoted() {
        // 普通路径 token
        parseUserRefs("看一下 @app/src/main.kt 再说").let { spans ->
            assertEquals(1, spans.size)
            val s = spans.single()
            assertEquals(FileRef("app/src/main.kt"), s.ref)
            assertEquals("main.kt", s.label)
            assertEquals("看一下 ".length, s.start)
            assertEquals("看一下 @app/src/main.kt".length, s.end)
        }
        // 含空白路径用引号文法
        parseUserRefs("@\"docs/a b.md\" 就这个").let { spans ->
            assertEquals(1, spans.size)
            assertEquals(FileRef("docs/a b.md"), spans.single().ref)
            assertEquals("a b.md", spans.single().label)
        }
        // 尾部标点被剥掉（user-text-rules 口径），但 end 只盖到剥标点前的 token
        parseUserRefs("看看 @README.md。").let { spans ->
            assertEquals(FileRef("README.md"), spans.single().ref)
            assertEquals("看看 @README.md".length, spans.single().end)
        }
    }

    @Test
    fun folderRef_trailingSlash() {
        val spans = parseUserRefs("提交 @app/src/ 下的东西")
        assertEquals(1, spans.size)
        val s = spans.single()
        assertEquals(FolderRef("app/src/"), s.ref)
        assertEquals("src", s.label)
    }

    @Test
    fun sessionRef_markdownMention() {
        val uri = sessionUri("abc-session-1")
        val mention = "@[早前会话]($uri)"
        val spans = parseUserRefs("参考 $mention 里的讨论")
        assertEquals(1, spans.size)
        val s = spans.single()
        assertTrue(s.ref is SessionRef)
        assertEquals("abc-session-1", (s.ref as SessionRef).sessionId)
        assertEquals("早前会话", (s.ref as SessionRef).label)
        assertEquals("早前会话", s.label)
        // span 恰好盖住 mention token
        assertEquals("参考 ".length, s.start)
        assertEquals("参考 $mention".length, s.end)
    }

    @Test
    fun sessionRef_labelEscaping() {
        // label 里的 `\` 与 `]` 按 uri.ts 口径反斜杠转义，解析时还原
        val uri = sessionUri("sid-2")
        val mention = "@[dir\\]one\\\\two]($uri)"
        val spans = parseUserRefs(mention)
        assertEquals(1, spans.size)
        assertEquals("dir]one\\two", (spans.single().ref as SessionRef).label)
    }

    @Test
    fun mixed_fileFolderSession_sortedNonOverlapping() {
        val uri = sessionUri("mix-1")
        val mention = "@[上一轮]($uri)"
        val text = "@app/a.kt 和 @$uri 以及 @app/lib/"
        val withSession = "@app/a.kt 和 $mention 以及 @app/lib/"
        val spans = parseUserRefs(withSession)
        assertEquals(3, spans.size)
        assertEquals(listOf("a.kt", "上一轮", "lib"), spans.map { it.label })
        assertTrue(FileRef("app/a.kt") == spans[0].ref)
        assertTrue(spans[1].ref is SessionRef)
        assertTrue(FolderRef("app/lib/") == spans[2].ref)
        // 位置升序且互不重叠
        assertTrue(spans.zipWithNext().all { (a, b) -> a.end <= b.start })
        // 畸形混排（裸 URI 无 mention 也能识别为会话引用）
        val bare = parseUserRefs(text)
        assertEquals(3, bare.size)
        assertTrue(bare[1].ref is SessionRef)
        assertEquals("mix-1", (bare[1].ref as SessionRef).sessionId)
    }

    @Test
    fun malformed_inputs_noRefs_noCrash() {
        // 孤立 @、未闭合引号、非法 URI payload、非 canonical base64、残缺 mention——全部不产引用
        listOf(
            "@",
            "@ ",
            "@[label](dsh-session:!!!)",
            "@[label](dsh-session:)",
            "@[unclosed(dsh-session:AAAA)",
            "@[label](dsh-session:AAAA)", // AAAA 解码非 JSON 字符串 / 非 canonical
            "mail me at someone@example.com",
        ).forEach { input ->
            assertEquals("输入「$input」不应产出引用", 0, parseUserRefs(input).size)
        }
        // 未闭合引号：与原生 nextPath 同口径——`@\S+` 分支仍按文件引用收编（parity，非畸形崩溃）
        assertEquals(FileRef("unterminated"), parseUserRefs("@\"unterminated").single().ref)
    }
}
