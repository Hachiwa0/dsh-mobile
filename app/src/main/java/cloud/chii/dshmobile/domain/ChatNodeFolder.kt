package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNode
import cloud.chii.dshmobile.model.NodeKeys

/**
 * 任务 1.1（审计方案 §5 阶段 1）：精简的事件 → ChatNode 折叠器。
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
 */
object ChatNodeFolder {

    /** 旧 ChatItem → node kind 对应表（NodeKeys 常量；与 reducer 事件分支一一对应）。 */
    fun kindOf(item: ChatItem): String = when (item) {
        is ChatItem.User -> NodeKeys.USER // user/message（source.kind=user）
        is ChatItem.Assistant -> NodeKeys.ASSISTANT_STEP // assistant/message 提交（+流式收束）
        is ChatItem.ToolResult -> NodeKeys.TOOL_CALL // tool/call + tool/result 折叠
        is ChatItem.ProcessGroup -> NodeKeys.PROCESS_GROUP // turn/end 回合工具折叠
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
     * 纯投影：ChatItem 序列 → ChatNode 序列（key 顺序一一对应，payload = 原 item）。
     * A8 乙类降噪：连续同类（APPROVAL / GOAL）记录 ≥2 条时合并为一张 [ChatItem.ApprovalGroup]
     * / [ChatItem.GoalGroup] 节点（kind 不变、key 取首条），默认折叠渲染——reducer 产物与
     * golden 快照不受影响（合并只发生在投影层）。单条出现不合并（保留原 payload）。
     */
    fun project(items: List<ChatItem>): List<ChatNode> {
        val out = ArrayList<ChatNode>(items.size)
        var i = 0
        while (i < items.size) {
            val item = items[i]
            val kind = kindOf(item)
            val mergeable = (item is ChatItem.NoteRow && item.nodeKind == NodeKeys.APPROVAL) ||
                item is ChatItem.GoalRow
            if (!mergeable) {
                out += ChatNode(item.key, kind, item)
                i++
                continue
            }
            // 收集连续同类段（kind 相同即连续：APPROVAL 行只可能来自 approval/*，GOAL 只来自 goal/change）
            var j = i + 1
            while (j < items.size && kindOf(items[j]) == kind) j++
            if (j - i == 1) {
                out += ChatNode(item.key, kind, item)
            } else {
                val run = items.subList(i, j)
                val group: ChatItem = when (kind) {
                    NodeKeys.APPROVAL -> ChatItem.ApprovalGroup(
                        key = item.key,
                        rows = run.filterIsInstance<ChatItem.NoteRow>(),
                    )
                    else -> ChatItem.GoalGroup(
                        key = item.key,
                        rows = run.filterIsInstance<ChatItem.GoalRow>(),
                    )
                }
                out += ChatNode(item.key, kind, group)
            }
            i = j
        }
        return out
    }
}
