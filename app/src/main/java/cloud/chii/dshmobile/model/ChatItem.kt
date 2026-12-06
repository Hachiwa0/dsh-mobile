package cloud.chii.dshmobile.model

import androidx.compose.runtime.Immutable

/**
 * 归一化后的对话领域模型（手机端只认这些，不认 DSH 的原始事件）。
 * 与 spike/golden/*.jsonl 的对应关系：
 *  - user/message(source.kind=user)            → User
 *  - assistant-stream chunk(block-*/…-delta)   → Assistant 的草稿块（按 attemptId/revision 重组）
 *  - assistant/message 提交                    → 用最终文本整段替换草稿
 *  - tool/call + tool/result                   → ToolResult
 *  - turn/end（B3，对标 TurnProcessNodeView）   → 本回合工具行折叠为 ProcessGroup
 *  - command/run + command/done（B4）           → CommandRow
 *  - compaction/summary + compact-checkpoint    → CompactionMarker
 *  - user/message(source.kind 非 user，B5)      → TriggerRow
 */
@Immutable
sealed interface ContentBlock {
    data class Reasoning(val text: String) : ContentBlock
    data class Text(val text: String) : ContentBlock
    data class ToolCall(val callId: String, val name: String, val arguments: String) : ContentBlock
}

@Immutable
enum class ToolStatus { Running, Done, Error }

/**
 * 乐观发送展示状态（修改计划-v2 §8.2，S2 接线）：与 domain/OutgoingState 一一对应，
 * 但放在 model 层避免 model → domain 反向依赖；仅 VM 生成的 opt- 前缀 User 项携带。
 */
@Immutable
enum class SendState { Sending, Sent, Failed }

@Immutable
sealed interface ChatItem {
    val key: String

    /** [sendState] 非空表示乐观发送项（key 以 "opt-" 开头），气泡下方渲染状态行（S2）。 */
    data class User(
        override val key: String,
        val text: String,
        val sendState: SendState? = null,
    ) : ChatItem

    data class Assistant(
        override val key: String,
        val blocks: List<ContentBlock>,
        val streaming: Boolean = false,
    ) : ChatItem

    /**
     * 工具调用结果行。[turn] 为 tool/call 事件 data.turn 的回合归属（B3 对标
     * dsh-session/types.ts:369；历史分页等缺 turn 的行保持 null，不参与回合折叠）。
     */
    data class ToolResult(
        override val key: String,
        val callId: String,
        val name: String,
        val status: ToolStatus,
        val summary: String,
        val turn: Long? = null,
        /**
         * 真输出文本（0.1 修工具结果丢失）：tool/result 的 message.content 里 type=text
         * 块 text 拼接（dsh-session/types.ts:383-393）；无文本块/尚未结算为 null。
         */
        val output: String? = null,
        /** 工具私有表现层 payload（如 dsh-tool-fs 的 diff），存原样 JSON 字符串；无则为 null。 */
        val meta: String? = null,
        /** 顶层 error 的 name/code/reason 拼接（失败原因一句话）；无则为 null。 */
        val errorMessage: String? = null,
        /** tool/call 的入参原样 JSON；无则为 null（与收起态 [summary] 分开，不再互冒充）。 */
        val arguments: String? = null,
    ) : ChatItem

    /**
     * 回合过程折叠组（B3，对标原生 TurnProcessNodeView + 关闭态 ProcessGroupHeader）：
     * turn/end 后把本回合已完成工具行收进 [items]，折叠标题为「已停止/处理失败/
     * 已读取文件并执行了命令，用时 X秒」式；点折叠行展开/收起原工具行。
     * [autoExpand] = reason∈{aborted,interrupted,error}（原生对停败回合保持展开）。
     */
    data class ProcessGroup(
        override val key: String,
        val turn: Long,
        val title: String,
        val durationMs: Long?,
        val items: List<ToolResult>,
        val autoExpand: Boolean = false,
    ) : ChatItem

    /**
     * 命令行（B4，对标 CommandNodeView / CompactionCommandCard）：command/run 起一行
     * running 态（compact→「正在压缩…」，其余→「执行中…」），command/done 原位结算。
     */
    data class CommandRow(
        override val key: String,
        val name: String,
        val args: String?,
        val running: Boolean,
        /** null=运行中；true=success；false=error。 */
        val success: Boolean? = null,
        /** command/done 的 text（成功时若有则展示；失败时随「命令失败」展示）。 */
        val outcomeText: String? = null,
    ) : ChatItem

    /**
     * 上下文压缩标记（B4，对标 CompactionItem/locale.ts:155）：compact-checkpoint 的
     * user/message 与 compaction/summary 配对后落此行；未配对成功则计数/摘要为 null
     * （无计数版「上下文已压缩」）。
     */
    data class CompactionMarker(
        override val key: String,
        val compactionId: String,
        /** shadowedSeqs.size；未配对为 null。 */
        val itemCount: Int?,
        /** shadowedTokenCount；未配对为 null。 */
        val tokenCount: Long?,
        /** summary blocks 的 text 拼接；未配对为 null。 */
        val summaryText: String?,
    ) : ChatItem

    /**
     * 回合触发来源行（B5，对标 turn-trigger.ts）：goal/schedule/subagent 等非用户
     * user/message 折叠为小行灰字；kind 保留供 UI 选图标。
     */
    data class TriggerRow(
        override val key: String,
        val label: String,
        val kind: String? = null,
        /** subagent 结束原因（reason/stopReason），供图标细分（可选）。 */
        val reason: String? = null,
    ) : ChatItem

    data class System(override val key: String, val text: String) : ChatItem

    /**
     * 图片附件项（S3.6 §14.4 接收端，独立于 ContentBlock）：assistant/message content 里的
     * 图片引用 {type:"image", attachment:{…}} 渲染为单独消息项；base64 经 session/attachment 读回。
     * [bytes] 为引用的编码字节长度（session/attachment 请求会做字节长度校验，必须原样回传）。
     */
    data class AttachmentImage(
        override val key: String,
        val attachmentId: String,
        val mediaType: String,
        val width: Int,
        val height: Int,
        val bytes: Long = 0,
    ) : ChatItem
}
