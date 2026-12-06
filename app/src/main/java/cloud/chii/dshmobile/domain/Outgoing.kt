package cloud.chii.dshmobile.domain

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.mutate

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

/**
 * 重连换新 reducer 实例时搬运未确认乐观项（§8.3 对账：不丢已显示消息）。
 * 批 3 自 SessionReducer.kt 原样外迁（同主题乐观发送；`outgoings` 字段随写点 internal 化，
 * 行为逐字一致，纯移动零逻辑改动）。
 */
fun SessionReducer.restoreOutgoings(pending: List<OutgoingMessage>) {
    if (pending.isEmpty()) return
    outgoings = outgoings.mutate { it.addAll(pending) }
}

/**
 * 重试：Failed → Sending（原地复活，不新增项、不改变顺序）。
 * 批 3 自 SessionReducer.kt 原样外迁（同主题乐观发送，行为逐字一致，纯移动零逻辑改动）。
 */
fun SessionReducer.markSending(id: String) {
    val i = outgoings.indexOfFirst { it.id == id && it.state == OutgoingState.Failed }
    if (i < 0) return
    outgoings = outgoings.set(i, outgoings[i].copy(state = OutgoingState.Sending))
}
