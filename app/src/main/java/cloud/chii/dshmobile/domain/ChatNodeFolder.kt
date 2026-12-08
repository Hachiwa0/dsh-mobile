package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.model.AssistantPart
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNode
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.NodeKeys

/**
 * 任务 1.1（审计方案 §5 阶段 1）：事件 → ChatNode 折叠器。
 *
 * 实现选择（方案给的两条路，选成本最低且不为双写引入状态分叉的那条）：
 * 不复制 SessionReducer 的事件解析（那会在 command/compaction/trigger 等带配对逻辑的
 * 分支上造成两份状态机，必然分叉），而是把 reducer 已折叠产出的 ChatItem 列表投影成
 * ChatNode 列表。理由：
 *  1. reducer 的 13 处 _items 写点全部经过 applyFrame/addOlder/reset 三个公共入口收口，
 *     在入口处同步一次投影即可，零解析代码复制；
 *  2. 投影是纯函数（ChatItem → ChatNode，key 原样透传），双写一致性由构造保证，
 *     golden 回放断言 (key, kind) 一一对应才有意义地约束后续卡的 payload 拆分；
 *  3. 后续卡把某个 kind 的 payload 换成专用 NodePayload 时，只改本文件对应分支，
 *     reducer 事件解析不动。
 *
 * 第二阶段（0.9.8）：本文件同时承担**过程分组**，对标原生 `conversation-nodes/
 * process-groups.ts` 的 `rebuild()`——原生 reducer 从不折叠，分组是独立投影 pass：
 *  - 一条 `assistant-step` 拆两行：推理段进「步骤串」、回复段留在组外
 *    （process-groups.ts:156-163「One Node, two rows」）；
 *  - 连续的步骤串成员（工具行 + 推理段）合成一个过程组，键为 `pg<turn>`
 *    （原生 GroupKey = `['process', firstKey, groupPart]`，本端按回合归一，使运行中
 *    合成的组与 turn/end 后 reducer 落的组同键，避免列表项重建导致滚动跳动）；
 *  - 投影入口带 `groupProcess` 开关（= 原生 `stepGrouping !== 'none'`）：冗长档不分组，
 *    推理块与工具行保持旧有的平铺形态。
 */
object ChatNodeFolder {

    /** 旧 ChatItem → node kind 对应表（NodeKeys 常量；与 reducer 事件分支一一对应）。 */
    fun kindOf(item: ChatItem): String = when (item) {
        is ChatItem.User -> NodeKeys.USER // user/message（source.kind=user）
        is ChatItem.Assistant -> NodeKeys.ASSISTANT_STEP // assistant/message 提交（+流式收束）
        is ChatItem.ToolResult -> NodeKeys.TOOL_CALL // tool/call + tool/result 折叠
        is ChatItem.ProcessGroup -> NodeKeys.PROCESS_GROUP // turn/end 回合折叠（或投影层合成）
        is ChatItem.CommandRow -> NodeKeys.COMMAND // command/run|done
        is ChatItem.CompactionMarker -> NodeKeys.COMPACTION // compact-checkpoint + compaction/summary
        is ChatItem.TriggerRow -> NodeKeys.TRIGGER // B5 触发来源行
        is ChatItem.System -> NodeKeys.SYSTEM
        is ChatItem.AttachmentImage -> NodeKeys.ATTACHMENT_IMAGE // S3.6 图片引用
        // ---- 任务 1.3（阶段 1.3）新增事件分支 ----
        is ChatItem.SteeringRow -> NodeKeys.STEERING
        // ---- A8 决策后保留的乙类（降噪）与 A2 实卡 payload ----
        is ChatItem.GoalRow -> NodeKeys.GOAL
        is ChatItem.ApprovalGroup -> NodeKeys.APPROVAL // 投影层折叠产物（kind 不变，仅换 payload）
        is ChatItem.GoalGroup -> NodeKeys.GOAL
        is ChatItem.NoteRow -> item.nodeKind // A8 后仅剩 APPROVAL 一类（见 NoteRow 注释）
        is ChatItem.RetryCard -> NodeKeys.MODEL_RETRY
        is ChatItem.JobCard -> NodeKeys.JOB
        is ChatItem.ScheduleCard -> NodeKeys.SCHEDULE
        is ChatItem.SubagentCatalogCard -> NodeKeys.SUBAGENT_CATALOG
        // 任务 4.7：turn 尾变更文件卡（原生 turn-tail 节点的 reducer 产物形态）
        is ChatItem.DeliverablesCard -> NodeKeys.TURN_TAIL
        // A6：计划正文卡（原生 turn-tail 挂载点 PlanCards 的 reducer 产物形态）
        is ChatItem.PlanCard -> NodeKeys.PLAN
    }

    /**
     * 纯投影：ChatItem 序列 → ChatNode 序列。
     *
     * @param groupProcess true = 按原生 `stepGrouping: collapsed` 口径分组（简洁/标准/详细档），
     *   false = 不分组的平铺形态（冗长档 `stepGrouping: none`，也是 reducer 快照投影的默认口径）。
     */
    fun project(
        items: List<ChatItem>, groupProcess: Boolean = false, running: Boolean = false,
        deferLatestCompleted: Boolean = false,
        historyGrouping: Boolean = false,
    ): List<ChatNode> {
        val rows = mergeAdjacent(items)
        if (!groupProcess) return rows.map { ChatNode(it.key, kindOf(it), it) }
        return compose(rows, running, deferLatestCompleted, historyGrouping)
    }

    /**
     * 连续同类（APPROVAL / GOAL）记录 ≥2 条时合并为一张默认折叠卡。
     * A8 乙类降噪：合并只发生在投影层，reducer 产物与 golden 快照不受影响。
     */
    private fun mergeAdjacent(items: List<ChatItem>): List<ChatItem> {
        val out = ArrayList<ChatItem>(items.size)
        var i = 0
        while (i < items.size) {
            val item = items[i]
            val kind = kindOf(item)
            val mergeable = (item is ChatItem.NoteRow && item.nodeKind == NodeKeys.APPROVAL) ||
                item is ChatItem.GoalRow
            if (!mergeable) {
                out += item
                i++
                continue
            }
            // 收集连续同类段（kind 相同即连续：APPROVAL 行只可能来自 approval/*，GOAL 只来自 goal/change）
            var j = i + 1
            while (j < items.size && kindOf(items[j]) == kind) j++
            if (j - i == 1) {
                out += item
            } else {
                val run = items.subList(i, j)
                out += when (kind) {
                    NodeKeys.APPROVAL -> ChatItem.ApprovalGroup(
                        key = item.key,
                        rows = run.filterIsInstance<ChatItem.NoteRow>(),
                    )
                    else -> ChatItem.GoalGroup(
                        key = item.key,
                        rows = run.filterIsInstance<ChatItem.GoalRow>(),
                    )
                }
            }
            i = j
        }
        return out
    }

    /** 运行中合成的暂态组（尚未有 turn/end 结算）的累计器。 */
    private class Run {
        var turn: Long? = null
        /** 成员按**发生顺序**累计（推理与工具交错），与原生 GroupSnapshot.members 同构。 */
        val members = ArrayList<ChatItem.ProcessMember>()
        fun isEmpty(): Boolean = members.isEmpty()
        fun firstKey(): String = when (val m = members.firstOrNull()) {
            is ChatItem.ProcessMember.Tool -> m.item.key
            is ChatItem.ProcessMember.Reasoning -> "r${m.text.hashCode()}"
            null -> "unknown"
        }
    }

    /**
     * 原生 `rebuild()` 的等价实现：按行序把「过程成员」收成组。
     *
     * 分界规则（逐条对齐 process-groups.ts:147-164）：
     *  - 带 groupTree 的节点（user / turn-trigger / turn-process / turn-error / turn-tail…）
     *    在组外独占一行 → 先 flush；
     *  - assistant-step：推理段进组、回复段 flush 后独占一行；
     *  - 其余（工具行）进组；
     *  - 回合切换（turn 号变化）同样 flush，避免跨回合并组。
     */
    private fun compose(rows: List<ChatItem>, running: Boolean, deferLatestCompleted: Boolean,
                        historyGrouping: Boolean): List<ChatNode> {
        val out = ArrayList<ChatNode>(rows.size)
        val latestControl = rows.indexOfLast { it is ChatItem.ProcessGroup && it.control }
        val flatTurn = if ((deferLatestCompleted || historyGrouping) && latestControl >= 0 &&
            !running &&
            rows.drop(latestControl + 1).none { it is ChatItem.User || it is ChatItem.SteeringRow }) {
            (rows[latestControl] as ChatItem.ProcessGroup).turn
        } else null
        val foldedTurns = rows.filterIsInstance<ChatItem.ProcessGroup>().map { it.turn }.toSet()
        val rowIndex = rows.withIndex().associate { it.value.key to it.index }
        val delayedRuns = HashMap<String, MutableList<ChatNode>>()
        val perTurnRuns = HashMap<Long, Int>()
        var run = Run()

        fun flush(closed: Boolean = true) {
            if (run.isEmpty()) return
            val turn = run.turn
            val key = if (turn == null) {
                "pgr${run.firstKey()}"
            } else {
                val n = perTurnRuns[turn] ?: 0
                perTurnRuns[turn] = n + 1
                // 该回合已有 reducer 折叠组（键 pg<turn>）时，合成组一律带序号——
                // 否则两者同键，LazyColumn 会因重复 key 直接崩。
                if (turn in foldedTurns) "pg$turn#${n + 1}"
                else if (n == 0) "pg$turn" else "pg$turn#$n"
            }
            out += ChatNode(
                key,
                NodeKeys.PROCESS_GROUP,
                ChatItem.ProcessGroup(
                    key = key,
                    turn = turn ?: -1L,
                    title = "",
                    durationMs = null,
                    members = run.members.toList(),
                    // 运行中的组：原生 turn-process 节点自身不渲染，组头一行实时活动语，
                    // 组体按 stepGrouping 收起（compact/standard），点击才展开。
                    autoExpand = false,
                    expandable = true,
                    // 原生 rebuild()：被后续行挤出去的段是 closed 段（组头出活动摘要），
                    // 只有轨迹末尾、仍在积累的那一段才 closed=false（组头出实时活动语）
                    closed = closed,
                    control = false,
                ),
            )
            run = Run()
        }

        fun admitTool(item: ChatItem.ToolResult) {
            // 回合号只用来切断"跨回合"的合并；缺 turn（历史分页行 / 旧版 wire）时照常入组——
            // 否则这些行会落成独立节点，而成组外的非运行工具行是一条**不渲染任何内容**的
            // 空行：LazyColumn 的 12dp 间距照样占位，屏幕上就是一整块莫名其妙的白。
            if (run.turn != null && item.turn != null && run.turn != item.turn) flush()
            if (run.turn == null) run.turn = item.turn
            run.members += ChatItem.ProcessMember.Tool(item)
        }

        fun admitAssistant(item: ChatItem.Assistant) {
            val reasoningBlocks = item.blocks
                .filterIsInstance<ContentBlock.Reasoning>()
                .filter { it.text.isNotBlank() }
            // 回复段：推理块与 tool-call 块都不是「回复正文」——tool-call 由独立 ToolResult 行承载，
            // 原生 AssistantMarkdown 的 switch 对 tool-call 也是 skip（AssistantMarkdown.tsx:134-136）。
            val replyBlocks = item.blocks.filter { it !is ContentBlock.Reasoning && it !is ContentBlock.ToolCall }
            // 该回合的折叠组已由 reducer 建立：推理已被收进组，本行只留回复段（否则重复渲染）
            val covered = item.turn != null && item.turn in foldedTurns
            // 没有回复正文（只有推理 / 只有 tool-call / 空）时不占组外一行——
            // 原生 AssistantMarkdown 的 `hasVisible` 同样返回 null（AssistantMarkdown.tsx:73-76），
            // tool-call 块另有独立工具行承载。
            val emitReply = replyBlocks.isNotEmpty()
            when {
                reasoningBlocks.isEmpty() -> if (emitReply) {
                    flush()
                    out += ChatNode(
                        item.key, NodeKeys.ASSISTANT_STEP,
                        item.copy(blocks = replyBlocks, part = AssistantPart.Response),
                    )
                }
                covered -> if (emitReply) {
                    flush()
                    out += ChatNode(
                        item.key, NodeKeys.ASSISTANT_STEP,
                        item.copy(blocks = replyBlocks, part = AssistantPart.Response),
                    )
                }
                else -> {
                    if (run.turn == null) run.turn = item.turn
                    reasoningBlocks.forEach { run.members += ChatItem.ProcessMember.Reasoning(it.text) }
                    if (emitReply) {
                        flush()
                        out += ChatNode(
                            item.key, NodeKeys.ASSISTANT_STEP,
                            item.copy(blocks = replyBlocks, part = AssistantPart.Response),
                        )
                    }
                }
            }
        }

        fun emitFoldedRuns(group: ChatItem.ProcessGroup) {
            val sourceIndex = rowIndex[group.key] ?: return
            group.runs.forEachIndexed { index, segment ->
                val key = "${group.key}#run$index"
                val node = ChatNode(
                    key, NodeKeys.PROCESS_GROUP,
                    group.copy(
                        key = key, title = "", durationMs = null,
                        members = segment.members, runs = emptyList(), replies = emptyList(),
                        control = false, expandable = true, flat = group.turn == flatTurn,
                    ),
                )
                val anchor = segment.afterReplyKey
                if (anchor != null && (rowIndex[anchor] ?: -1) > sourceIndex) {
                    delayedRuns.getOrPut(anchor) { ArrayList() }.add(node)
                } else {
                    out += node
                }
            }
        }

        for (row in rows) {
            // job 事件在 transcript 里没有对应渲染（原生同样不渲染，见 NodeRenderers 注释），
            // 若留在节点流里会变成一条空行，只贡献 12dp 间距 → 屏上一块空白。
            if (row is ChatItem.JobCard) continue
            when (row) {
                is ChatItem.ToolResult -> admitTool(row)
                is ChatItem.Assistant -> {
                    admitAssistant(row)
                    delayedRuns.remove(row.key)?.let { out.addAll(it) }
                }
                is ChatItem.ProcessGroup -> {
                    flush()
                    if (row.runs.isNotEmpty()) {
                        emitFoldedRuns(row)
                        // The turn-level control remains a distinct row. Process members belong to
                        // the runs above, never to a second all-in-one body.
                        if (row.turn == flatTurn) {
                            row.replies.forEach { reply ->
                                val response = reply.blocks.filter { it !is ContentBlock.Reasoning && it !is ContentBlock.ToolCall }
                                if (response.isNotEmpty()) out += ChatNode(reply.key, NodeKeys.ASSISTANT_STEP,
                                    reply.copy(blocks = response, part = AssistantPart.Response))
                            }
                        } else {
                            out += ChatNode(row.key, NodeKeys.PROCESS_GROUP,
                                row.copy(members = emptyList(), runs = emptyList(), expandable = row.replies.isNotEmpty()))
                        }
                    } else {
                        out += ChatNode(row.key, NodeKeys.PROCESS_GROUP, row)
                    }
                }
                else -> {
                    flush()
                    out += ChatNode(row.key, kindOf(row), row)
                }
            }
        }
        // 轨迹末尾这一段：会话仍在跑 → 未结算（组头实时活动语）；否则已结算
        flush(closed = !running)
        return out
    }
}
