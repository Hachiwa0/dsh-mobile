package cloud.chii.dshmobile.domain

import androidx.compose.runtime.Immutable

/**
 * 乐观发送状态机（修改计划-v2 §8.2）：
 * Sending（已上屏，rpc 未回）→ Sent（rpc ok，等 follow 事件确认）→ 确认后移除；
 * 任一时刻 rpc 失败 → Failed（保留在列表，点按可重试，重试后回到 Sending）。
 */
@Immutable
enum class OutgoingState { Sending, Sent, Failed }

/**
 * 乐观发送模型（修改计划-v2 §8.2）：prompt 已发出但尚未被 follow 流确认的用户消息。
 * 与 reducer.items() 并行存放；follow 流出现同文本 user/message 事件时移除对应项，
 * 由正式消息流（key="u<seq>"）接管展示，避免重复。
 */
@Immutable
data class OutgoingMessage(
    val id: String,
    val text: String,
    val state: OutgoingState,
)
