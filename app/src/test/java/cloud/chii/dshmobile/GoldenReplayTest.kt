package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.ChatNodeFolder
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.toolItems
import cloud.chii.dshmobile.model.ChatNode
import cloud.chii.dshmobile.model.ChatNodeRenderers
import cloud.chii.dshmobile.model.NodeRenderer
import cloud.chii.dshmobile.model.NodeRendererRegistry
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.NodeKeys
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 任务 5.1（审计方案风险节要求提前到阶段 0）：Golden 回放测试。
 *
 * 素材：spike/golden 目录下的 local-follow.jsonl 与 public-deflate-tool-follow.jsonl
 * 回放方式：逐行解析 jsonl，按抓包顺序把
 *   - kind=event          → applyFrame({type:"event", event:…})
 *   - kind=assistant-stream → applyFrame({type:"assistant-stream", frame:…})
 * 喂给 [SessionReducer]（与 SessionReducerTest 的喂法一致）。
 *
 * 稳定性：回放是纯函数式的——不走网络、不看壁钟。reducer 的计时（turn 起点/durationMs）
 * 已改为事件级时间兜底（见 SessionReducer.kt 内注释），快照断言不含任何时间文本以外的
 * 壁钟产物；流式草稿不进断言（提交后的 items 才是权威面）。
 *
 * 注：抓包里的 kind=snapshot 行是 spike 采集时的「摘要」（只有 records 条数，无完整
 * records 载荷），无法重放，回放时跳过并计数；会话内容全部由后续 kind=event 增量覆盖。
 */
class GoldenReplayTest {

    private val json = Json

    // ==================== 未知事件白名单（审计方案 §2 未处理事件清单） ====================

    /**
     * 抓包中存在、reducer 当前「不渲染」的顶层事件类型白名单。
     * 每个条目必须注释为什么暂不渲染；回放断言「实际未见处理的事件 ⊆ 本清单」，
     * 出现清单外新事件 = reducer 静默吞掉了未知类型，测试立即失败（防止将来 wire
     * 新增事件被无声丢弃）。
     */
    private val unknownEventWhitelist: Set<String> = setOf(
        // 用户 prompt 的 inbox 拼接日志（inserted/removedCount），内容已由 user/message 事件呈现
        "agent/inbox/spliced",
        // 请求诊断：本次 LLM 请求的路由/工具表头部（超长工具 schema 回显，log-only）
        "request/header",
        // 请求诊断：provider/model/上下文窗口（已在快照 projections.modelSelection 投影，无需落行）
        "request/context",
        // 会话标题 LLM 请求的内部参数（标题结果由 session/title 事件呈现）
        "session/title-llm-request",
        // ---- 阶段 1.3 后仍登记「未实现但已知」的条目（含理由）----
        // team/*（dsh-agent-team）：团队模式/成员快照/任务板，展示形态是任务板卡片 —— 阶段 4 团队外围
        "team/mode", "team/member", "team/task",
        // 子智能体描述符（随 catalog 事件由 subagent/catalog 行 + 阶段 4.6 子智能体面板覆盖）
        "subagent/descriptor",
        // 审批策略变更（dsh-user-approval approval/policy）：策略条而非审批记录行，归阶段 3.6
        "approval/policy",
        // 重试成功后的 attempt 启动标记（dsh-llm-retry retry-started）：llm/retry 行已覆盖重试感知
        "llm/retry-started",
        // 压缩生命周期括号（start/end/prune）：compaction/summary + compact-checkpoint 已覆盖展示
        "compaction/start", "compaction/end", "compaction/prune",
        // 沙箱模式变更（log-only 状态；无用户可感知文本形态，阶段 4 外围）
        "sandbox/mode",
        // 消息赞踩（dsh feedback）：消息动作栏归阶段 3.8
        "feedback/record",
        // agent 预设选择（快照 header.agentPreset 已投影）
        "agent-preset/selected",
        // 工作目录变更（log-only 状态行，阶段 4 外围）
        "working-directory/change",
        // 交付物登记（present 工具 → 交付卡归阶段 4.7）
        "deliverables/presented",
        // hook 调用审计（log-only，对用户不可感知）
        "hook/invoked", "hook/result",
        // workflow 工具审计（workflow-run 三层折叠已判掉，只读展示归阶段 4）
        "tool-workflow/run-start", "tool-workflow/run-end", "tool-workflow/agent-start", "tool-workflow/agent-end",
    )

    /**
     * assistant-stream 内层 chunk 类型白名单：reducer 只消费 delta/usage 四类，
     * 其余（块边界/结束帧）无需渲染 —— finish 后 assistant/message 会提交完整块。
     * 任务 1.4：外层 start/end 帧已由 SessionReducerStream.kt 正式消费（开启/结算分代），
     * 不再属于「未处理」范围，不进本白名单（白名单只覆盖 chunk 内层类型）。
     */
    private val streamChunkWhitelist: Set<String> = setOf(
        "text-delta", "reasoning-delta", "tool-call-delta", "usage", // reducer 消费
        "block-start", "block-end", "finish", // 块边界/结束帧：提交由 assistant/message 兜底
    )

    /** assistant-stream 外层帧类型白名单：start/end/chunk 三类，任务 1.4 起 reducer 全部消费。 */
    private val streamFrameWhitelist: Set<String> = setOf("start", "chunk", "end")

    /** reducer onEvent 已识别（有专门分支）的顶层事件类型——与 SessionReducer.kt when 分支一一对应。 */
    private val reducerHandledEvents: Set<String> = setOf(
        "user/message", "assistant/message", "tool/call", "tool/result",
        "step/start", "step/end", "turn/start", "turn/end",
        "command/run", "command/done", "compaction/summary", "session/title",
        // ---- 任务 1.3（阶段 1.3）新增分支（A8 决策后 plan/mode、todo/write 分支已删：
        //      事件由 store 层投影承载，transcript 零产出——两份 golden 均不含这两类事件）----
        "goal/change", // steering 无独立 wire 类型（user/message 分支内判定）
        "system/message", "developer/message", "model/selection", "permission/preset",
        "approval/asked", "approval/decided", "assistant/attempt", "llm/retry",
        "image/offload", "job/registered", "job/settled", "schedule/change", "subagent/catalog",
    )

    // ==================== 回放骨架 ====================

    /** 一次回放的观测结果。 */
    private class Replay(
        val items: List<ChatItem>,
        /** 任务 1.1 双写面：reducer.nodes 投影出的 ChatNode 序列（与 items 由同一事件流推导）。 */
        val nodes: List<ChatNode>,
        val title: String?,
        val running: Boolean,
        /** 顶层事件里 reducer 未识别的类型集合（= 应落入白名单的）。 */
        val unhandledEventTypes: Set<String>,
        /** 流式 chunk 类型集合（应 ⊆ streamChunkWhitelist）。 */
        val chunkTypes: Set<String>,
        /** 任务 1.4：外层流式帧类型集合（应 ⊆ streamFrameWhitelist）。 */
        val streamFrameTypes: Set<String>,
        val eventCount: Int,
        val streamFrameCount: Int,
        val snapshotStubCount: Int,
    )

    /** 在仓库内向上定位 spike/golden/<name>（gradle 单测工作目录是 app/，需回退一级）。 */
    private fun goldenFile(name: String): File {
        var dir = File(System.getProperty("user.dir"))
        repeat(4) {
            val f = File(dir, "spike/golden/$name")
            if (f.isFile) return f
            val parent = dir.parentFile ?: return@repeat
            dir = parent
        }
        throw IllegalStateException("找不到 golden 文件 spike/golden/$name（工作目录 ${System.getProperty("user.dir")}）")
    }

    /** 全量回放一个 golden jsonl：逐行、按抓包顺序喂 reducer。卡4 增加 collapse/reply 预设入参。 */
    private fun replay(
        name: String,
        collapseMode: cloud.chii.dshmobile.domain.CollapseMode? = null,
        replyFilter: cloud.chii.dshmobile.domain.ReplyFilterMode? = null,
        foldCompletedTurns: Boolean = true,
    ): Replay {
        val r = SessionReducer("golden-$name")
        // 卡4：两个存值设置的折叠决策入参（ChatStore 接线后经同名字段传入，同口径直测）
        collapseMode?.let { r.collapseMode = it }
        replyFilter?.let { r.replyFilter = it }
        r.foldCompletedTurns = foldCompletedTurns
        val eventTypes = linkedSetOf<String>()
        val chunkTypes = linkedSetOf<String>()
        val streamFrameTypes = linkedSetOf<String>()
        var events = 0
        var streamFrames = 0
        var snapshotStubs = 0
        for (line in goldenFile(name).readLines()) {
            if (line.isBlank()) continue
            val rec = json.parseToJsonElement(line).jsonObject
            when (rec["kind"]?.toString()?.trim('"')) {
                "event" -> {
                    val ev = rec["event"] as? JsonObject ?: continue
                    events++
                    ev["type"]?.toString()?.trim('"')?.let { eventTypes += it }
                    // 回放不抛异常：任何解析/折叠异常直接让测试红（applyFrame 内不吞异常）
                    r.applyFrame(buildJsonObject {
                        put("type", "event")
                        put("event", ev)
                    })
                }
                "assistant-stream" -> {
                    val frame = rec["frame"] as? JsonObject ?: continue
                    streamFrames++
                    frame["type"]?.toString()?.trim('"')?.let { streamFrameTypes += it }
                    if (frame["type"]?.toString()?.trim('"') == "chunk") {
                        (frame["chunk"] as? JsonObject)?.get("type")?.toString()
                            ?.trim('"')?.let { chunkTypes += it }
                    }
                    r.applyFrame(buildJsonObject {
                        put("type", "assistant-stream")
                        put("frame", frame)
                    })
                }
                // snapshot 行是采集摘要（无完整 records），无法重放——跳过并计数
                "snapshot" -> snapshotStubs++
                else -> { /* list/create/prompt 等采集侧动作行，不进 reducer */ }
            }
        }
        return Replay(
            items = r.items(),
            nodes = r.nodes.value,
            title = r.meta().title,
            running = r.meta().running,
            unhandledEventTypes = eventTypes - reducerHandledEvents,
            chunkTypes = chunkTypes,
            streamFrameTypes = streamFrameTypes,
            eventCount = events,
            streamFrameCount = streamFrames,
            snapshotStubCount = snapshotStubs,
        )
    }

    /**
     * 节点序列摘要：key|类型|关键字段（UI 无关的确定性投影，供硬编码快照比对）。
     * 注意：ChatItem.User 的摘要**只取 text，不含 refs**（A3）——refs 是渲染层 chip 的
     * 存在性标记（位置/label 由渲染层再取 parseUserRefs(text) 的 span），纳入摘要会让
     * 快照因渲染功能而漂移；golden 回放断言保持"只看 reducer 文本态"的口径不变。
     */
    private fun snapshotOf(items: List<ChatItem>): List<String> = items.map { it ->
        when (it) {
            is ChatItem.User -> "${it.key}|User|${it.text}" // refs 故意不入摘要（见上注释）
            is ChatItem.Assistant -> "${it.key}|Assistant|" +
                it.blocks.joinToString("§") { b ->
                    when (b) {
                        is ContentBlock.Reasoning -> "reasoning:${b.text.take(20)}"
                        is ContentBlock.Text -> "text:${b.text}"
                        is ContentBlock.ToolCall -> "tool-call:${b.name}:${b.callId}"
                    }
                }
            is ChatItem.ToolResult -> "${it.key}|ToolResult|${it.name}:${it.status}:${it.callId}"
            // 卡4（p92-steps）：ProcessGroup 摘要追加「#r<折进组的回复数>#可展开」——
            // ui_step_reply_filter 折叠决策入组（默认 All 档恒 r0#open，既有 golden 期望
            // 相应更新一次，此后锁住新字段不漂移）
            is ChatItem.ProcessGroup -> "${it.key}|ProcessGroup|${it.title}#turn${it.turn}#" +
                it.toolItems().joinToString("§") { t -> "${t.key}|${t.name}|${t.status}" } +
                "#r${it.replies.size}#" + if (it.expandable) "open" else "sealed"
            is ChatItem.CommandRow -> "${it.key}|CommandRow|${it.name}"
            is ChatItem.CompactionMarker -> "${it.key}|CompactionMarker|${it.compactionId}"
            is ChatItem.TriggerRow -> "${it.key}|TriggerRow|${it.label}"
            is ChatItem.System -> "${it.key}|System|${it.text.take(40)}"
            is ChatItem.AttachmentImage -> "${it.key}|AttachmentImage|${it.attachmentId}"
            // ---- 任务 1.3（阶段 1.3）新增类型（A8 后 PlanModeRow/TodoCard 已删）----
            is ChatItem.SteeringRow -> "${it.key}|SteeringRow|${it.text}"
            is ChatItem.GoalRow -> "${it.key}|GoalRow|${it.operation}:${it.objective ?: "-"}"
            is ChatItem.NoteRow -> "${it.key}|NoteRow|${it.nodeKind}|${it.text}"
            // A6：计划正文卡摘要（标题 + callId；正文不入摘要——快照只需确定性投影）
            is ChatItem.PlanCard -> "${it.key}|PlanCard|${it.callId}|${it.title ?: "-"}"
            // ---- A8/A2 后新增类型 ----
            is ChatItem.ApprovalGroup -> "${it.key}|ApprovalGroup|${it.rows.size}"
            is ChatItem.GoalGroup -> "${it.key}|GoalGroup|${it.rows.size}"
            is ChatItem.RetryCard -> "${it.key}|RetryCard|turn${it.turn}|${it.attempts.size}|${it.settled}"
            is ChatItem.JobCard -> "${it.key}|JobCard|${it.label}|${it.status}|${it.detail ?: "-"}"
            is ChatItem.ScheduleCard -> "${it.key}|ScheduleCard|${it.operation}|${it.scheduleJson != null}"
            is ChatItem.SubagentCatalogCard -> "${it.key}|SubagentCatalogCard|${it.children.size}"
            // 任务 4.7：turn 尾变更文件卡（DeliverablesCard）。快照分支只为 when 穷尽性补齐——
            // 两份 golden 都不含 write/edit/apply_patch 工具调用（public-deflate 只有 bash，
            // 已核实：grep 工具名仅命中 request/header 工具表与 bash 一例），reducer 的
            // emitTurnDeliverables 无可聚合路径不落卡，故两份 golden 快照期望**不变**。
            is ChatItem.DeliverablesCard -> "${it.key}|DeliverablesCard|turn${it.turn}|${it.paths.size}"
        }
    }

    /** 通用断言：无白名单外未知事件 + chunk 白名单 + 快照残根计数。 */
    private fun assertReplayHealthy(rp: Replay, goldenName: String) {
        assertTrue(
            "$goldenName 出现白名单外未知事件（reducer 静默吞掉）：${rp.unhandledEventTypes}",
            rp.unhandledEventTypes.all { it in unknownEventWhitelist },
        )
        assertTrue(
            "$goldenName 出现白名单外流式 chunk 类型：${rp.chunkTypes - streamChunkWhitelist}",
            rp.chunkTypes.all { it in streamChunkWhitelist },
        )
        // 任务 1.4：外层 start/end/chunk 帧已全部消费，白名单外类型立即红
        assertTrue(
            "$goldenName 出现白名单外流式外层帧类型：${rp.streamFrameTypes - streamFrameWhitelist}",
            rp.streamFrameTypes.all { it in streamFrameWhitelist },
        )
        assertEquals("$goldenName snapshot 摘要残根应为 1 行", 1, rp.snapshotStubCount)
        assertTrue("$goldenName 应有事件被回放", rp.eventCount > 0)
    }

    // ==================== golden 1：local-follow（无工具的纯文本回合） ====================

    /** local-follow：一次「请只回复一个字：好」的完整回合（user→reasoning+text 提交）。 */
    @Test
    fun `local-follow 全量回放节点序列快照`() {
        val rp = replay("local-follow.jsonl")
        assertReplayHealthy(rp, "local-follow.jsonl")
        // 节点序列（人工核对：用户气泡在首、最后一条是助手消息、无工具/无 Error 行）
        // 0.9.8：本回合虽无工具调用，但有推理块——推理是过程内容，原生同样给这一回合
        // 一条 turn-process 行（「已完成，用时 3秒」），位置在第一个过程证据之前、
        // 回复行之前（turn-process.ts:337 controlAnchorSeq - 0.1）。
        assertEquals(
            listOf(
                // 任务 1.3：system/message 现在落 System 行（prompt 回显截断 160 字符）
                "sys8|System|You are an AI agent powered by DeepSeek ",
                "u9|User|请只回复一个字：好",
                "pg1|ProcessGroup|已完成，用时 3秒#turn1##r0#open",
                "a18|Assistant|reasoning:The user asks for ex§text:好",
            ),
            snapshotOf(rp.items),
        )
        // 标题取最后一个 session/title（人工核对与抓包一致）
        assertEquals("单字回复测试", rp.title)
        // 结尾是助手消息且无 Error 状态行
        assertTrue("最后一条应为助手消息", rp.items.last() is ChatItem.Assistant)
        assertTrue("不应出现 Error 状态的工具行", rp.items.none {
            it is ChatItem.ToolResult && it.status == ToolStatus.Error
        })
    }

    // ==================== golden 2：public-deflate-tool-follow（带工具调用回合） ====================

    /** public-deflate：bash 工具回合——工具行折叠为 ProcessGroup 且 output/arguments 已回填（0.1 字段链路）。 */
    @Test
    fun `public-deflate-tool-follow 全量回放节点序列快照`() {
        val rp = replay("public-deflate-tool-follow.jsonl")
        assertReplayHealthy(rp, "public-deflate-tool-follow.jsonl")
        // 节点序列（人工核对：用户气泡在首；第一段助手消息含 reasoning + tool-call 块；
        // turn/end 后工具行原位折叠为 ProcessGroup「已完成，用时 4秒」（事件时间差
        // 1796366524925-1796366520824≈4.1s）；最后一条是助手消息「完成」；无 Error 状态行）
        assertEquals(
            listOf(
                // 任务 1.3：system/message 现在落 System 行；job/registered|settled 同 key 结算为一行。
                // A2.2 golden 变化：job 行由 NoteRow 小行升级为 JobCard 实卡
                //（label/status/detail 字段化；文案拆分改在 renderer，快照投影字段随之更新）
                "sys8|System|You are an AI agent powered by DeepSeek ",
                "u9|User|请用 bash 工具执行 `ls -la` 查看当前目录，然后只回复两个字：完成",
                "a18|Assistant|reasoning:The user wants me to§tool-call:bash:call_13abd3767eb5416eb6beb9fb",
                // 卡4 golden 变化：ProcessGroup 摘要追加「#r0#open」（默认 All 档无折进回复、可展开）
                "pg1|ProcessGroup|已完成，用时 4秒#turn1#tccall_13abd3767eb5416eb6beb9fb|bash|Done#r0#open",
                "jobbash-86e9eceed2dd44c0|JobCard|ls -la|completed|exit code: 0",
                "a25|Assistant|text:完成",
            ),
            snapshotOf(rp.items),
        )
        assertEquals("执行 ls 命令查看目录", rp.title)
    }

    /** 0.1 字段链路验证：折叠组内 ToolItem 的 output/arguments 已被真实抓包数据填充。 */
    @Test
    fun `public-deflate 工具行的 output 与 arguments 已回填`() {
        val rp = replay("public-deflate-tool-follow.jsonl")
        val group = rp.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        val tool = group.toolItems().single()
        assertEquals(ToolStatus.Done, tool.status)
        // arguments：tool/call 的原始入参 JSON（非截断摘要）
        assertNotNull("arguments 应被填充（0.1 字段链路）", tool.arguments)
        assertTrue(tool.arguments!!.contains("ls -la"))
        assertTrue(tool.arguments!!.contains("\"command\""))
        // output：tool/result message.content 的真输出文本
        assertNotNull("output 应被填充（0.1 字段链路）", tool.output)
        assertTrue(tool.output!!.startsWith("总计 8"))
        assertTrue(tool.output!!.contains("drwx"))
        // meta（工具私有 payload）原样保存；无错误
        assertNotNull(tool.meta)
        assertEquals(null, tool.errorMessage)
    }

    /** 回放为纯函数式：同一 golden 回放两次，节点序列完全一致（无壁钟/随机性泄漏）。 */
    @Test
    fun `回放可复现两次回放快照一致`() {
        for (name in listOf("local-follow.jsonl", "public-deflate-tool-follow.jsonl")) {
            assertEquals(snapshotOf(replay(name).items), snapshotOf(replay(name).items))
        }
    }

    /** 回放收束：抓包都以 turn/end 结束 → reducer 不应残留未提交流式草稿（running=false）。 */
    @Test
    fun `回放结束后无残留流式草稿`() {
        for (name in listOf("local-follow.jsonl", "public-deflate-tool-follow.jsonl")) {
            val rp = replay(name)
            assertFalse("$name 结束后仍在 running（draft 未被 turn/end 收束）", rp.running)
        }
    }

    // ==================== 卡4（p92-steps）：两个存值设置的折叠行为 ====================

    /**
     * ui_step_collapse=手动（Manual）：回合结束后不自动收起——组以展开态落位
     * （autoExpand=true，组头即手动折叠按钮），items 仍全部留在组内、顺序不变。
     */
    @Test
    fun `手动档回合结束后组保留展开`() {
        // 反馈修复卡 3：foldCompletedTurns=true（默认，简洁/标准/详细档的原生口径）时，
        // 已完成回合强制收起——Manual 的「保留展开」让位（成员行整体隐藏）。
        val rp = replay("public-deflate-tool-follow.jsonl", collapseMode = cloud.chii.dshmobile.domain.CollapseMode.Manual)
        val group = rp.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        assertFalse("foldCompletedTurns=true → 已完成组应收起", group.autoExpand)
        assertEquals("组内工具行不变", 1, group.toolItems().size)
        // foldCompletedTurns=false（原生 verbose 口径，安卓暂无对应档）→ Manual 保留展开
        val rpKeep = replay(
            "public-deflate-tool-follow.jsonl",
            collapseMode = cloud.chii.dshmobile.domain.CollapseMode.Manual,
            foldCompletedTurns = false,
        )
        val groupKeep = rpKeep.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        assertTrue("foldCompletedTurns=false → 手动档组保留展开（autoExpand）", groupKeep.autoExpand)
    }

    /**
     * ui_step_collapse=立即（Immediate）：每步完成即收进组——tool/result 结算后回放中途
     * 组已存在（不整回合等待）；turn/end 后与默认档终态一致。
     */
    @Test
    fun `立即档每步完成即收进组`() {
        val rp = replay("public-deflate-tool-follow.jsonl", collapseMode = cloud.chii.dshmobile.domain.CollapseMode.Immediate)
        val group = rp.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        assertEquals("组内工具行不变", 1, group.toolItems().size)
        assertFalse("回合已结束 → 组应收起", group.autoExpand)
    }

    /**
     * ui_step_reply_filter=仅最终回复（FinalOnly）：非最终助手回复折进组 replies
     * （展开可见），最终回复（最后一条助手消息）留在组外。
     */
    @Test
    fun `仅最终回复档非最终助手回复折进组`() {
        val rp = replay("public-deflate-tool-follow.jsonl", replyFilter = cloud.chii.dshmobile.domain.ReplyFilterMode.FinalOnly)
        val group = rp.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        assertEquals("第一段助手回复折进组", 1, group.replies.size)
        assertTrue("组外只剩最终回复（a25）", rp.items.none { it.key == "a18" })
        assertTrue(rp.items.any { it.key == "a25" && it is ChatItem.Assistant })
    }

    /** ui_step_reply_filter=仅摘要（Summary）：最终回复也折进组，组不可展开（只有 done-title 行）。 */
    @Test
    fun `仅摘要档组不可展开且回复全折进组`() {
        val rp = replay("public-deflate-tool-follow.jsonl", replyFilter = cloud.chii.dshmobile.domain.ReplyFilterMode.Summary)
        val group = rp.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        assertFalse("组不可展开", group.expandable)
        assertEquals("两条助手回复都折进组", 2, group.replies.size)
        assertTrue("组外无助手回复", rp.items.none { it is ChatItem.Assistant })
    }

    // ==================== 任务 1.1：ChatNode 双写一致性（本卡核心验收） ====================

    /**
     * 双写一致性（审计方案 §5 阶段 1 核心验收）：对每份 golden 回放后，ChatNode 序列的
     * (key, kind) 必须与 ChatItem 序列一一对应——数量相等、顺序一致、payload 即原 item
     * 实例（同 key 同对象）。双写面由同一事件流推导（ChatNodeFolder 纯投影），该断言
     * 锁住「投影不漂移」：后续卡改 reducer 或投影任一侧，漂移立即红。
     */
    @Test
    fun `双写一致性 ChatNode 与 ChatItem 序列一一对应`() {
        for (name in listOf("local-follow.jsonl", "public-deflate-tool-follow.jsonl")) {
            val rp = replay(name)
            // 数量相等
            assertEquals("$name 节点数与消息项数不等", rp.items.size, rp.nodes.size)
            // 顺序一致 + kind 对应表逐项核对
            rp.items.forEachIndexed { i, item ->
                val node = rp.nodes.getOrNull(i)
                assertNotNull("$name 第 $i 项缺对应 ChatNode", node)
                assertEquals("$name 第 $i 项 key 不一致", item.key, node!!.key)
                assertEquals("$name 第 $i 项 kind 不一致", ChatNodeFolder.kindOf(item), node.kind)
                // 关键载荷抽查：过渡期 payload 就是原 ChatItem 实例（同一对象）
                assertSame("$name 第 $i 项 payload 应为原 ChatItem 实例", item, node.payload)
            }
        }
    }

    /** kind 对应表抽查：两份 golden 覆盖的 kind 都落在 NodeKeys 常量表内（无越界字符串）。 */
    @Test
    fun `双写节点 kind 全部落在 NodeKeys 常量表`() {
        val allowed = setOf(
            NodeKeys.USER, NodeKeys.ASSISTANT_STEP, NodeKeys.TOOL_CALL,
            NodeKeys.PROCESS_GROUP, NodeKeys.COMMAND, NodeKeys.COMPACTION,
            NodeKeys.TRIGGER, NodeKeys.SYSTEM, NodeKeys.ATTACHMENT_IMAGE,
            // 任务 1.3（阶段 1.3）新增 kind（A8 决策后回落：删 5 个自造 kind，见 COVERAGE 登记）
            NodeKeys.STEERING, NodeKeys.GOAL, NodeKeys.APPROVAL,
            NodeKeys.MODEL_RETRY, NodeKeys.JOB, NodeKeys.SCHEDULE, NodeKeys.SUBAGENT_CATALOG,
        )
        for (name in listOf("local-follow.jsonl", "public-deflate-tool-follow.jsonl")) {
            val kinds = replay(name).nodes.map { it.kind }.toSet()
            assertTrue("$name 出现常量表之外的 kind：${kinds - allowed}", kinds.all { it in allowed })
        }
    }

    /**
     * 关键载荷抽查（语义级，非同一性）：两份 golden 的代表性节点字段——
     * user 节点带用户原文；assistant-step 节点 blocks 非空；tool-call 节点（折叠组内）
     * status/output 与 ChatItem 侧一致；process-group 节点带折叠标题。
     */
    @Test
    fun `双写节点关键载荷字段抽查`() {
        val local = replay("local-follow.jsonl")
        // user：同 key 的节点 payload 文本与 ChatItem.User 一致
        val userItem = local.items.filterIsInstance<ChatItem.User>().single()
        val userNode = local.nodes.single { it.key == userItem.key }
        assertEquals(NodeKeys.USER, userNode.kind)
        assertEquals(userItem.text, (userNode.payload as ChatItem.User).text)

        val pub = replay("public-deflate-tool-follow.jsonl")
        // assistant-step：与 ChatItem.Assistant 的 blocks 同引用
        val assistantItems = pub.items.filterIsInstance<ChatItem.Assistant>()
        for (a in assistantItems) {
            val n = pub.nodes.single { it.key == a.key }
            assertEquals(NodeKeys.ASSISTANT_STEP, n.kind)
            assertSame(a.blocks, (n.payload as ChatItem.Assistant).blocks)
        }
        // process-group：折叠标题透传（工具真输出已在既有 output/arguments 用例覆盖）
        val groupItem = pub.items.filterIsInstance<ChatItem.ProcessGroup>().single()
        val groupNode = pub.nodes.single { it.key == groupItem.key }
        assertEquals(NodeKeys.PROCESS_GROUP, groupNode.kind)
        assertEquals(groupItem.title, (groupNode.payload as ChatItem.ProcessGroup).title)
    }

    /** renderer 注册表：未知 kind 回落占位（不抛异常），register 可覆盖，单例 App 作用域可用。 */
    @Test
    fun `renderer 注册表 unknown 兜底与注册覆盖`() {
        // 未注册任何 kind：get 回落占位 renderer 且 registeredKinds 为空
        assertTrue(ChatNodeRenderers.registry.registeredKinds().isEmpty())
        val unknown = ChatNodeRenderers.registry.get("no-such-kind")
        assertEquals(
            "unknown kind 未回落到同一占位 renderer",
            ChatNodeRenderers.registry.get("another-unknown"), unknown,
        )
        // register 后按 kind 取到；未注册 kind 仍回落
        val reg = NodeRendererRegistry()
        val marker = NodeRenderer { _ -> }
        reg.register(NodeKeys.USER, marker)
        assertSame(marker, reg.get(NodeKeys.USER))
        assertNotSame(marker, reg.get(NodeKeys.ASSISTANT_STEP))
        // 覆盖注册：同名 kind 取新 renderer
        val marker2 = NodeRenderer { _ -> }
        reg.register(NodeKeys.USER, marker2)
        assertSame(marker2, reg.get(NodeKeys.USER))
    }
}
