package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.ChatNodeFolder
import cloud.chii.dshmobile.model.AssistantPart
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.NodeKeys
import cloud.chii.dshmobile.model.ToolStatus
import cloud.chii.dshmobile.model.reasoningTexts
import cloud.chii.dshmobile.model.toolItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 投影层过程分组（0.9.8）：对标原生 `conversation-nodes/process-groups.ts` 的 `rebuild()`。
 *
 * 三层断言，对应原生三条容易读漏的规则：
 *  1. 一条 assistant-step 拆两行——推理段进组、回复段留在组外
 *     （process-groups.ts:156-163「One Node, two rows」）；
 *  2. 连续的组成员（工具行 + 推理段）合成一个组，遇到组外行即 flush
 *     （process-groups.ts:147-164）；
 *  3. `stepGrouping: none`（冗长档）不分组，形态与 0.9.7 一致。
 */
class ChatNodeFolderComposeTest {

    private fun assistant(
        key: String,
        reasoning: String? = null,
        text: String? = null,
        turn: Long? = 1L,
    ) = ChatItem.Assistant(
        key = key,
        blocks = buildList {
            reasoning?.let { add(ContentBlock.Reasoning(it)) }
            text?.let { add(ContentBlock.Text(it)) }
        },
        turn = turn,
    )

    private fun tool(key: String, turn: Long? = 1L) = ChatItem.ToolResult(
        key = key,
        callId = key,
        name = "bash",
        status = ToolStatus.Done,
        summary = "{}",
        turn = turn,
    )

    /** 规则 1：推理进组、回复留在组外，且组出现在回复之前（原生 control 行 anchor 在回复之前）。 */
    @Test
    fun `推理段折进过程组 回复段独立成行`() {
        val nodes = ChatNodeFolder.project(
            listOf(tool("tc1"), assistant("a1", reasoning = "想一想", text = "答案")),
            groupProcess = true,
        )
        assertEquals(2, nodes.size)
        val group = nodes[0]
        assertEquals(NodeKeys.PROCESS_GROUP, group.kind)
        val payload = group.payload as ChatItem.ProcessGroup
        // 被后续回复挤出去的段是「已结算」段——组头出活动摘要而不是实时活动语
        assertTrue("已结算段", payload.closed)
        assertFalse("不是回合级控制行", payload.control)
        // 成员按发生顺序：先工具（tc1 在推理之前入组），再推理——顺序必须与输入行序一致
        assertEquals(
            listOf("tool:tc1", "reason:想一想"),
            payload.members.map { m -> when (m) {
                is ChatItem.ProcessMember.Tool -> "tool:" + m.item.key
                is ChatItem.ProcessMember.Reasoning -> "reason:" + m.text
            } },
        )

        val reply = nodes[1]
        assertEquals(NodeKeys.ASSISTANT_STEP, reply.kind)
        val item = reply.payload as ChatItem.Assistant
        assertEquals(AssistantPart.Response, item.part)
        // 推理块已交出去，回复行只剩正文——这是「简洁档还能看到推理」的堵点
        assertTrue(item.blocks.none { it is ContentBlock.Reasoning })
        assertEquals(listOf("答案"), item.blocks.map { (it as ContentBlock.Text).text })
    }

    /** 规则 2：只有推理、没有正文的助手步是纯组成员，不与后续工具行断开。 */
    @Test
    fun `纯推理助手步与后续工具行并成同一组`() {
        val nodes = ChatNodeFolder.project(
            listOf(assistant("a1", reasoning = "先看看"), tool("tc1"), tool("tc2")),
            groupProcess = true,
        )
        assertEquals(1, nodes.size)
        val payload = nodes[0].payload as ChatItem.ProcessGroup
        assertEquals(
            listOf("reason:先看看", "tool:tc1", "tool:tc2"),
            payload.members.map { m -> when (m) {
                is ChatItem.ProcessMember.Tool -> "tool:" + m.item.key
                is ChatItem.ProcessMember.Reasoning -> "reason:" + m.text
            } },
        )
    }

    /** 规则 2：回复行是分界——工具→回复→工具产生两个组，第二组键带序号，避免 LazyColumn 键冲突。 */
    @Test
    fun `回复行切断过程组 同一回合可有两组`() {
        val nodes = ChatNodeFolder.project(
            listOf(tool("tc1"), assistant("a1", text = "第一段"), tool("tc2"), assistant("a2", text = "第二段")),
            groupProcess = true,
        )
        assertEquals(listOf("pg1", "a1", "pg1#1", "a2"), nodes.map { it.key })
    }

    /** 已由 reducer 折叠的回合：组自带推理成员，助手行不再重复推理段。 */
    @Test
    fun `已折叠回合不重复渲染推理`() {
        val folded = ChatItem.ProcessGroup(
            key = "pg1",
            turn = 1L,
            title = "已完成，用时 3秒",
            durationMs = 3000L,
            members = listOf(
                ChatItem.ProcessMember.Tool(tool("tc1")),
                ChatItem.ProcessMember.Reasoning("想一想"),
            ),
            closed = true,
        )
        val nodes = ChatNodeFolder.project(
            listOf(assistant("a1", reasoning = "想一想", text = "答案"), folded),
            groupProcess = true,
        )
        assertEquals(2, nodes.size)
        assertEquals(NodeKeys.ASSISTANT_STEP, nodes[0].kind)
        assertTrue((nodes[0].payload as ChatItem.Assistant).blocks.none { it is ContentBlock.Reasoning })
        val group = nodes[1].payload as ChatItem.ProcessGroup
        assertEquals("已完成，用时 3秒", group.title)
        // 只出现一次推理成员
        assertEquals(1, group.reasoningTexts().size)
    }

    /** 轨迹末尾那一段：会话仍在跑 → 未结算（组头实时活动语）。 */
    @Test
    fun `运行中轨迹末尾的组未结算`() {
        val nodes = ChatNodeFolder.project(
            listOf(tool("tc1"), assistant("a1", text = "中间回复"), tool("tc2")),
            groupProcess = true,
            running = true,
        )
        val last = nodes.last().payload as ChatItem.ProcessGroup
        assertEquals(listOf("tc2"), last.toolItems().map { it.callId })
        assertFalse("末尾段未结算", last.closed)
        val first = nodes.first().payload as ChatItem.ProcessGroup
        assertTrue("被回复挤出的段已结算", first.closed)
    }

    /** 规则 3：冗长档（stepGrouping=none）不分组，助手行保持「推理+正文」原样。 */
    @Test
    fun `不分组的档位保持原形态`() {
        val nodes = ChatNodeFolder.project(
            listOf(tool("tc1"), assistant("a1", reasoning = "想一想", text = "答案")),
            groupProcess = false,
        )
        assertEquals(listOf("tc1", "a1"), nodes.map { it.key })
        assertEquals(NodeKeys.TOOL_CALL, nodes[0].kind)
        val item = nodes[1].payload as ChatItem.Assistant
        assertEquals(AssistantPart.Both, item.part)
        assertEquals(listOf("想一想", "答案"), item.blocks.map { (it as? ContentBlock.Reasoning)?.text ?: (it as ContentBlock.Text).text })
    }

    /**
     * 无回合归属的工具行照样入组。
     *
     * 曾经把 turn==null 的行原样放出——而组外的非运行工具行不渲染任何内容，
     * 于是每条这样的行都变成"只占 12dp 间距的空白"，真机上就是消息之间的大片留白。
     */
    @Test
    fun `无回合归属的工具行照样入组`() {
        val nodes = ChatNodeFolder.project(
            listOf(tool("tc0", turn = null), tool("tc1"), tool("tc2", turn = null)),
            groupProcess = true,
        )
        assertEquals(1, nodes.size)
        val payload = nodes[0].payload as ChatItem.ProcessGroup
        assertEquals(listOf("tc0", "tc1", "tc2"), payload.toolItems().map { it.callId })
    }

    @Test
    fun `已完成回合保留回复之间的两段运行`() {
        val first = tool("tc1")
        val second = tool("tc2")
        val group = ChatItem.ProcessGroup(
            key = "pg1", turn = 1, title = "已完成", durationMs = 2000,
            control = true,
            members = listOf(ChatItem.ProcessMember.Tool(first), ChatItem.ProcessMember.Tool(second)),
            runs = listOf(
                ChatItem.ProcessRun(listOf(ChatItem.ProcessMember.Tool(first))),
                ChatItem.ProcessRun(listOf(ChatItem.ProcessMember.Tool(second)), afterReplyKey = "a1"),
            ),
        )
        val nodes = ChatNodeFolder.project(
            listOf(group, assistant("a1", text = "中间回复"), assistant("a2", text = "最终回复")),
            groupProcess = true,
        )
        assertEquals(listOf("pg1#run0", "pg1", "a1", "pg1#run1", "a2"), nodes.map { it.key })
        assertEquals(listOf("tc1"), (nodes[0].payload as ChatItem.ProcessGroup).toolItems().map { it.key })
        assertEquals(listOf("tc2"), (nodes[3].payload as ChatItem.ProcessGroup).toolItems().map { it.key })
        assertTrue((nodes[1].payload as ChatItem.ProcessGroup).members.isEmpty())
    }

    @Test
    fun `下次输入前仅最新完成回合平铺`() {
        val member = ChatItem.ProcessMember.Tool(tool("tc1"))
        val group = ChatItem.ProcessGroup(
            key = "pg1", turn = 1, title = "已完成", durationMs = null,
            control = true, members = listOf(member), runs = listOf(ChatItem.ProcessRun(listOf(member))),
        )
        val latest = ChatNodeFolder.project(listOf(group, assistant("a1", text = "答案")),
            groupProcess = true, deferLatestCompleted = true)
        assertEquals(listOf("pg1#run0", "a1"), latest.map { it.key })
        assertTrue((latest[0].payload as ChatItem.ProcessGroup).flat)
        val historical = ChatNodeFolder.project(listOf(group, assistant("a1", text = "答案"), ChatItem.User("u2", "新输入")),
            groupProcess = true, deferLatestCompleted = true)
        assertEquals(listOf("pg1#run0", "pg1", "a1", "u2"), historical.map { it.key })
        assertFalse((historical[0].payload as ChatItem.ProcessGroup).flat)
    }

    /** job 记录不渲染，也就不该留在节点流里占间距（真机空白来源之一）。 */
    @Test
    fun `job 记录不产生节点`() {
        val job = ChatItem.JobCard(
            key = "job1",
            jobId = "job1",
            label = "ls",
            kind = "bash",
            status = "completed",
            startedAt = 0L,
            finishedAt = 10L,
            detail = "exit code: 0",
        )
        val nodes = ChatNodeFolder.project(listOf(job, tool("tc1")), groupProcess = true)
        assertEquals(1, nodes.size)
        assertEquals(NodeKeys.PROCESS_GROUP, nodes[0].kind)
    }
}
