package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.ChatNodeFolder
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNode
import cloud.chii.dshmobile.model.NodeKeys
import cloud.chii.dshmobile.ui.components.relativeTime
import cloud.chii.dshmobile.ui.components.retryAttemptLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2「transcript 节点卡片化」+ A8「自造节点降噪决策」守护测试（指导书批 2/批 3）：
 *  - 乙类降噪：连续同类 APPROVAL / GOAL 在 ChatNodeFolder.project 折叠为一张默认折叠卡，
 *    单次出现不折叠；折叠发生在投影层，reducer 产物与 golden 快照不受影响；
 *  - NodeKeys 常量集回落断言：甲/丙删除的 5 个自造 kind 不再存在（防死代码回流）；
 *  - A2 卡片纯函数：retryAttemptLabel / relativeTime 文案口径。
 */
class NodeCardsFoldTest {

    // ---- 乙类：连续同类折叠 ----

    @Test
    fun `连续审批行折叠为 ApprovalGroup 默认折叠`() {
        val rows = listOf(
            ChatItem.NoteRow("ap1", NodeKeys.APPROVAL, "审批请求：bash → 已允许（一次）"),
            ChatItem.NoteRow("ap2", NodeKeys.APPROVAL, "审批请求：edit → 已拒绝"),
            ChatItem.NoteRow("ap3", NodeKeys.APPROVAL, "审批请求：write → 已允许（一次）"),
        )
        val nodes = ChatNodeFolder.project(rows)
        assertEquals(1, nodes.size) // 三条折叠为一卡
        assertEquals(NodeKeys.APPROVAL, nodes.single().kind)
        val group = nodes.single().payload as ChatItem.ApprovalGroup
        assertEquals(3, group.rows.size)
        // 折叠不丢行：展开明细齐全
        assertEquals(listOf("ap1", "ap2", "ap3"), group.rows.map { it.key })
    }

    @Test
    fun `单条审批不折叠`() {
        val nodes = ChatNodeFolder.project(
            listOf(ChatItem.NoteRow("ap1", NodeKeys.APPROVAL, "审批请求：bash")),
        )
        assertTrue(nodes.single().payload is ChatItem.NoteRow) // 单次保留原 payload
    }

    @Test
    fun `连续目标变更折叠为 GoalGroup`() {
        val rows = listOf(
            ChatItem.GoalRow("gl1", "create", "目标A"),
            ChatItem.GoalRow("gl2", "edit", "目标B"),
            ChatItem.GoalRow("gl3", "clear", null),
        )
        val nodes = ChatNodeFolder.project(rows)
        assertEquals(1, nodes.size)
        assertEquals(NodeKeys.GOAL, nodes.single().kind)
        assertEquals(3, (nodes.single().payload as ChatItem.GoalGroup).rows.size)
    }

    @Test
    fun `非同类行打断折叠且其余行不合并`() {
        val nodes = ChatNodeFolder.project(
            listOf(
                ChatItem.NoteRow("ap1", NodeKeys.APPROVAL, "审批1"),
                ChatItem.User("u1", "用户消息"),
                ChatItem.NoteRow("ap2", NodeKeys.APPROVAL, "审批2"),
            ),
        )
        assertEquals(3, nodes.size) // 被用户消息打断，不跨段合并
    }

    // ---- A8：NodeKeys 常量集回落（防死代码回流）----

    @Test
    fun `甲丙删除的自造 kind 常量不复存在`() {
        val names = NodeKeys::class.java.fields.filter { it.type == String::class.java }.map { it.name }.toSet()
        for (removed in setOf("MODEL_SELECTION", "PERMISSION_PRESET", "IMAGE_OFFLOAD", "TODO", "PLAN_MODE")) {
            assertTrue("NodeKeys 不应再有已删除常量：$removed", removed !in names)
        }
        val values = NodeKeys::class.java.fields.filter { it.type == String::class.java }.map { it.get(null) as String }.toSet()
        // A6 例外：原生同名词族 "plan" 以计划正文卡（ChatItem.PlanCard，exit_plan_mode
        // tool/call 落卡）回归——与被删的 PLAN_MODE（自造 transcript 行）不同源，不算回流
        for (removed in setOf("model-selection", "permission-preset", "image-offload", "todo")) {
            assertTrue("NodeKeys 值不应再有已删除 kind：$removed", removed !in values)
        }
        // 注册节点数 = 18（原生 15，指导书验收区间 15–18；17 + A6 的 plan）
        assertEquals(18, values.size)
    }

    @Test
    fun `四张实卡 key 与乙类 key 仍在常量表`() {
        val values = NodeKeys::class.java.fields
            .filter { it.type == String::class.java }
            .map { it.get(null) as String }.toSet()
        for (kept in setOf(
            NodeKeys.MODEL_RETRY, NodeKeys.JOB, NodeKeys.SCHEDULE, NodeKeys.SUBAGENT_CATALOG,
            NodeKeys.APPROVAL, NodeKeys.GOAL,
        )) {
            assertTrue(kept in values)
        }
    }

    // ---- A2 卡片纯函数口径 ----

    @Test
    fun `重试展开明细行文案`() {
        val a = ChatItem.RetryAttempt(retry = 2, maxRetries = 5, delayMs = 1500, reason = "rate limited")
        assertEquals("第 2/5 次 · 1500ms 后 · rate limited", retryAttemptLabel(0, a))
        // assistant/attempt（无 retry/reason）回退「尝试 N」
        val b = ChatItem.RetryAttempt(retry = null, maxRetries = null, delayMs = null, reason = null)
        assertEquals("尝试 1", retryAttemptLabel(0, b))
    }

    @Test
    fun `相对时间口径`() {
        val now = 1_000_000_000_000L
        assertEquals("刚刚", relativeTime(now - 30_000L, now))
        assertEquals("5 分钟前", relativeTime(now - 5 * 60_000L, now))
        assertEquals("3 小时前", relativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2 天前", relativeTime(now - 2 * 86_400_000L, now))
        assertEquals("", relativeTime(null, now))
    }
}
