package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.data.parseSessionSummary
import cloud.chii.dshmobile.domain.SearchHit
import cloud.chii.dshmobile.domain.UNGROUPED_KEY
import cloud.chii.dshmobile.domain.UNGROUPED_TITLE
import cloud.chii.dshmobile.domain.PendingInteraction
import cloud.chii.dshmobile.domain.WorkspaceInfo
import cloud.chii.dshmobile.domain.buildSessionGroups
import cloud.chii.dshmobile.domain.cwdBasename
import cloud.chii.dshmobile.domain.displayTitle
import cloud.chii.dshmobile.domain.isSessionVisible
import cloud.chii.dshmobile.domain.parseWorkspaceInfo
import cloud.chii.dshmobile.domain.pendingKindBySession
import cloud.chii.dshmobile.domain.pendingKindOf
import cloud.chii.dshmobile.domain.pickReusableBlank
import cloud.chii.dshmobile.domain.relativeTime
import cloud.chii.dshmobile.domain.runningSubagentCounts
import cloud.chii.dshmobile.domain.searchSessions
import cloud.chii.dshmobile.domain.subagentChipOf
import cloud.chii.dshmobile.domain.visibleSessions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话目录纯函数测试（fix-session；原生对标差异 §1 A1-A9）。
 * 行为真源：@deepseek-ai/dsh-client-ui-workspace/src/client/tree.ts
 * （sessionVisible:229 / groupByWorkspace / deriveSearchResults）。
 */
class SessionDirectoryTest {

    // ---- 构造器 ----

    private fun s(
        id: String,
        title: String? = null,
        updatedAt: Long = 1_000L,
        running: Boolean = false,
        blank: Boolean = false,
        origin: String? = null,
        parent: String? = null,
        cwd: String? = null,
    ) = SessionSummary(
        sessionId = id, title = title, updatedAt = updatedAt, running = running,
        blank = blank, usage = null, model = null,
        origin = origin, parentSessionId = parent, cwd = cwd,
    )

    // ---- A4 displayTitle ----

    @org.junit.Test
    fun displayTitlePrefersTrimmedProjectionTitle() {
        assertEquals("修复会话列表", displayTitle(s("id1", title = "  修复会话列表  ")))
        // trim 后为空不算标题 → 回退 cwd basename / id 前缀
        assertEquals("abcdefgh", displayTitle(s("abcdefgh1234", title = "   ")))
    }

    @org.junit.Test
    fun displayTitleFallsBackToCwdBasenameThenIdPrefix() {
        assertEquals("dsh-android", displayTitle(s("abcdefgh1234", title = null, cwd = "/home/u/dsh-android")))
        // Windows 反斜杠路径同样取 basename
        assertEquals("work", cwdBasename("C:\\Users\\u\\work"))
        // 无 cwd → sessionId 前 8 位
        assertEquals("abcdefgh", displayTitle(s("abcdefgh1234", title = null, cwd = null)))
        // 根路径无 basename → null（回退 id 前缀）
        assertNull(cwdBasename("/"))
        assertEquals("abcdefgh", displayTitle(s("abcdefgh1234", cwd = "/")))
    }

    // ---- A1/A2 过滤 ----

    @org.junit.Test
    fun subagentRowsAreAlwaysHidden() {
        val list = listOf(
            s("p1", title = "父"),
            s("c1", title = "子", origin = "subagent", parent = "p1"),
        )
        val visible = visibleSessions(list, "p1")
        assertEquals(listOf("p1"), visible.map { it.sessionId })
        // 即使是"当前打开"的子会话也隐藏（原生 Web 行为一致）
        assertTrue(visible.none { it.origin == "subagent" })
        assertFalse(isSessionVisible(s("c1", origin = "subagent"), "c1"))
    }

    @org.junit.Test
    fun blankKeptOnlyWhenCurrent() {
        val list = listOf(
            s("b1", blank = true, updatedAt = 300),
            s("b2", blank = true, updatedAt = 200),
            s("n1", title = "普通", updatedAt = 100),
        )
        // 无当前打开 → 全部 blank 隐藏
        assertEquals(listOf("n1"), visibleSessions(list, null).map { it.sessionId })
        // 当前打开 b1 → 只保留 b1 一条 blank
        assertEquals(listOf("b1", "n1"), visibleSessions(list, "b1").map { it.sessionId })
        // 当前打开的是普通会话 → blank 全隐藏
        assertEquals(listOf("n1"), visibleSessions(list, "n1").map { it.sessionId })
    }

    @org.junit.Test
    fun pickReusableBlankOnlyReturnsVisibleBlank() {
        val list = listOf(s("b1", blank = true), s("b2", blank = true))
        assertNull(pickReusableBlank(list, null)) // 无打开会话 → 不复用
        assertNull(pickReusableBlank(list, "n1"))
        assertEquals("b1", pickReusableBlank(list, "b1"))
    }

    // ---- A3 分组 ----

    @org.junit.Test
    fun groupingFollowsWorkspaceOrderAndManualSessionOrder() {
        val list = listOf(
            s("new", title = "最新", updatedAt = 400), // 未分组（不在任何 workspace）
            s("b", title = "B", updatedAt = 300),
            s("a", title = "A", updatedAt = 200),
            s("c", title = "C", updatedAt = 100),
        )
        val workspaces = listOf(
            WorkspaceInfo("w1", "/repo", "仓库", sessionIds = listOf("c", "a", "b")), // 手动序
            WorkspaceInfo("w2", "/docs", "文档", sessionIds = listOf("a")), // a 已被 w1 记账
        )
        val groups = buildSessionGroups(list, workspaces, pinned = emptySet(), archived = emptySet(), currentSessionId = null)
        // 组序 = follow 流顺序；**组内按更新时间倒序**（对标原生 tree.ts orderByRecency：
        // updatedAt 降序、同值按 sessionId 升序 tie-break），不再沿用服务端 sessionIds 的手动顺位；
        // w2 同样按自己的 sessionIds 记账（a 可见于两组）；散落的 new → 未分组桶
        assertEquals(listOf("w1", "w2", UNGROUPED_KEY), groups.map { it.key })
        assertEquals(listOf("b", "a", "c"), groups[0].sessions.map { it.sessionId })
        assertEquals(listOf("a"), groups[1].sessions.map { it.sessionId }) // w2 自己的成员表
        assertEquals(listOf("new"), groups[2].sessions.map { it.sessionId }) // 组外散落 → 未分组桶
        assertEquals("未分组", groups[2].title)
    }

    @org.junit.Test
    fun pinnedRowsLeadWithinGroup() {
        val list = listOf(
            s("x", title = "X", updatedAt = 300),
            s("y", title = "Y", updatedAt = 200),
            s("z", title = "Z", updatedAt = 100),
        )
        val workspaces = listOf(WorkspaceInfo("w", "/p", "W", sessionIds = listOf("z", "y", "x")))
        val groups = buildSessionGroups(list, workspaces, pinned = setOf("x", "y"), archived = emptySet(), currentSessionId = null)
        // 置顶行领先；**两个分区内部各自按更新时间倒序**（原生 sectionMembers：pinned rows lead
        // their section in the local order，local order = orderByRecency）
        assertEquals(listOf("x", "y", "z"), groups[0].sessions.map { it.sessionId })
    }

    @org.junit.Test
    fun archivedRowsHiddenButSubagentAndBlankStillFiltered() {
        val list = listOf(
            s("keep", title = "K", updatedAt = 400),
            s("arch", title = "归档行", updatedAt = 300),
            s("sub", title = "子", updatedAt = 200, origin = "subagent", parent = "keep"),
            s("bl", title = null, updatedAt = 100, blank = true),
        )
        val workspaces = listOf(
            WorkspaceInfo("w", "/p", "W", sessionIds = listOf("keep", "arch", "sub", "bl")),
        )
        val groups = buildSessionGroups(list, workspaces, pinned = emptySet(), archived = setOf("arch"), currentSessionId = "bl")
        // 归档隐藏；subagent 隐藏；blank 当前选中保留；普通行照常显示
        assertEquals(listOf("keep", "bl"), groups[0].sessions.map { it.sessionId })
    }

    @org.junit.Test
    fun degradedWithoutWorkspacesGroupsByCwdBasename() {
        val list = listOf(
            s("1", title = "1", updatedAt = 100, cwd = "/repo/android"),
            s("2", title = "2", updatedAt = 300, cwd = "/repo/android"),
            s("3", title = "3", updatedAt = 200, cwd = "/repo/web"),
            s("4", title = "4", updatedAt = 50, cwd = null),
        )
        val groups = buildSessionGroups(list, workspaces = null, pinned = emptySet(), archived = emptySet(), currentSessionId = null)
        // 虚拟组序 = 组内最新 updatedAt 降序：android(300) → web(200) → 未分组(50)
        assertEquals(listOf("cwd:android", "cwd:web", UNGROUPED_KEY), groups.map { it.key })
        assertEquals("android", groups[0].title)
        assertEquals("未分组", groups[2].title)
        assertEquals(listOf("4"), groups[2].sessions.map { it.sessionId })
    }

    // ---- A5 搜索合并 ----

    @org.junit.Test
    fun searchMergesLocalAndContentWithDedup() {
        val list = listOf(
            s("local", title = "网关修复", updatedAt = 300, cwd = "/repo"),
            s("both", title = "压缩", updatedAt = 200, cwd = "/repo"),
            s("content", title = "无关标题", updatedAt = 100),
            s("sub", title = "子", updatedAt = 90, origin = "subagent"),
            s("bl", title = null, updatedAt = 80, blank = true),
        )
        val out = searchSessions(
            sessions = list,
            workspaces = null,
            archived = emptySet(),
            currentSessionId = null,
            query = "压缩",
            content = listOf(SearchHit("content", "…正在压缩上下文"), SearchHit("both", "压缩检查点"), SearchHit("ghost", "不在列表")),
        )
        // 本地命中（both 标题）在前；内容命中补进（content），本地已含的 both 不重复且带 snippet；
        // ghost 无 summary 不出现；subagent/blank 不参与
        assertEquals(listOf("both", "content"), out.rows.map { it.sessionId })
        assertEquals("压缩检查点", out.rows[0].snippet)
        assertEquals("…正在压缩上下文", out.rows[1].snippet)
        assertFalse(out.hasMore)
    }

    @org.junit.Test
    fun searchMatchesCwdLabelAndIdAndTruncates() {
        val list = (1..25).map { i -> s("id%02d".format(i), title = null, updatedAt = i.toLong(), cwd = "/repo") }
        val out = searchSessions(list, null, emptySet(), null, "repo", emptyList())
        // cwd basename（组标签）命中全部 25 条 → 截断到 20
        assertEquals(20, out.rows.size)
        val byId = searchSessions(list, null, emptySet(), null, "ID05", emptyList())
        assertEquals(listOf("id05"), byId.rows.map { it.sessionId }) // sessionId 子串（大小写不敏感）
        assertEquals("repo", cwdBasename("/repo/"))
    }

    // ---- A8/A10/C1 计数 ----

    @org.junit.Test
    fun runningSubagentCountsGroupByParent() {
        val list = listOf(
            s("p1", title = "P1"),
            s("c1", origin = "subagent", parent = "p1", running = true),
            s("c2", origin = "subagent", parent = "p1", running = true),
            s("c3", origin = "subagent", parent = "p1", running = false),
            s("c4", origin = "subagent", parent = "p2", running = true),
            s("c5", origin = null, parent = "p1", running = true), // 非 subagent 行不计数
        )
        assertEquals(mapOf("p1" to 2, "p2" to 1), runningSubagentCounts(list))
        val chip = subagentChipOf(list, "p1")
        assertEquals(3, chip?.total)
        assertEquals(2, chip?.running)
        assertNull(subagentChipOf(list, "nobody"))
    }

    @org.junit.Test
    fun pendingInteractionsMapToSessionKinds() {
        val approval = PendingInteraction("e1", "approval/request", "s1", null, sessionId = "s1")
        val question = PendingInteraction("e2", "user-questions/request", "s2", buildJsonObject {
            putJsonArray("questions") { add(buildJsonObject { put("id", "q1") }) }
        }, sessionId = "s2")
        val plan = PendingInteraction("e3", "user-questions/request", "s3", buildJsonObject {
            putJsonArray("questions") {
                add(buildJsonObject { put("id", "q1"); put("intent", buildJsonObject { put("kind", "plan-review") }) })
            }
        }, sessionId = "s3")
        // 集成修正：sessionId=null 时不再回退 agentId（agentId 是 Agent 身份非会话 id，
        // 归属由 AppViewModel.resolveInteractionSession 启发式解析后写入 sessionId）。
        val orphan = PendingInteraction("e4", "approval/request", "s4", null, sessionId = null)
        val map = pendingKindBySession(mapOf("e1" to approval, "e2" to question, "e3" to plan, "e4" to orphan))
        assertEquals("approval", map["s1"])
        assertEquals("question", map["s2"])
        assertEquals("plan-review", map["s3"])
        assertNull(map["s4"]) // 无归属不误标任何行
        assertEquals("approval", pendingKindOf(approval))
    }

    // ---- 相对时间 ----

    @org.junit.Test
    fun relativeTimeBuckets() {
        val now = 1_000_000_000L
        assertEquals("刚刚", relativeTime(now - 30_000, now))
        assertEquals("5 分钟前", relativeTime(now - 5 * 60_000, now))
        assertEquals("3 小时前", relativeTime(now - 3 * 3_600_000, now))
        assertEquals("2 天前", relativeTime(now - 2 * 86_400_000, now))
        assertEquals("", relativeTime(0, now))
    }

    // ---- wire 解析 ----

    @org.junit.Test
    fun parseSessionSummaryReadsOriginParentCwd() {
        val json = Json.parseToJsonElement(
            """{"sessionId":"s1","updatedAt":123,"running":true,"blank":false,
                "origin":"subagent","parentSessionId":"p1","cwd":"/home/u/proj",
                "projections":{"values":{"title":"标题"}}}""".replace("\n", " "),
        )
        val sum = parseSessionSummary(json as kotlinx.serialization.json.JsonObject)
        assertEquals("subagent", sum.origin)
        assertEquals("p1", sum.parentSessionId)
        assertEquals("/home/u/proj", sum.cwd)
        assertEquals("标题", sum.title)
    }

    @org.junit.Test
    fun parseWorkspaceInfoReadsSessionIdsAndTitle() {
        val o = buildJsonObject {
            put("workspaceId", "w1")
            put("path", "/repo")
            put("title", "仓库")
            put("createdAt", "2026-12-05T00:00:00Z")
            putJsonArray("sessionIds") { add("a"); add("b") }
        }
        val w = parseWorkspaceInfo(o)
        assertEquals("w1", w?.workspaceId)
        assertEquals(listOf("a", "b"), w?.sessionIds)
        assertEquals("仓库", w?.title)
        assertNull(parseWorkspaceInfo(buildJsonObject { put("path", "/no-id") }))
    }
}
