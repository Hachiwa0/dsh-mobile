package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.7：todo_write 工具行内清单视图（原生参照 toolviews/todo-row.tsx）。
 * 数据来源：arguments 的 todos 数组（构造侧，原生 todosDetail 同字段），
 * meta 里的 todos 形态作防御兼容兜底。展示与 1.3 会话流 TodoCardView 同视觉——
 * 首行计数「完成 n · 进行 n · 待办 n」，逐条三态点符号 + 文本（完成态弱化）。
 * 注意：1.3 的 TodoCard 是 todo/write 事件流的整表快照节点，本视图是工具调用行
 * 展开区，两者并存（同一份数据的两个视角，视觉保持一致）。
 * 收起态单行由 ToolResultRow 统一维护，本视图只画展开区。
 */

/** 清单视图正文：ToolResultRow 分派处调用（与 BashToolViewBody 同形态）。 */
@Composable
fun TodoToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：arguments / meta 不变时不重复计算
    val summary = remember(item.arguments, item.meta) {
        todoListSummary(item.arguments, item.meta)
    }
    Column(modifier.fillMaxWidth()) {
        // 首行计数（TodoCardView 同文案形态）：空清单也要给「无清单」提示
        if (summary.todos.isEmpty()) {
            Text(
                text = "（无清单）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        } else {
            Text(
                text = "清单 · 完成 ${summary.done} · 进行 ${summary.doing} · 待办 ${summary.pending}",
                style = MaterialTheme.typography.labelMedium,
                color = c.labelSecondary,
            )
            // 逐条：三态符号（✓ / ▶ / ○）+ 文本；未知状态按 ○ 处理
            summary.todos.forEach { t ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when (t.status) {
                            "completed" -> "✓"
                            "in_progress" -> "▶"
                            else -> "○"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when (t.status) {
                            "completed" -> c.accent
                            "in_progress" -> c.labelPrimary
                            else -> c.labelTertiary
                        },
                    )
                    Spacer(Modifier.height(0.dp))
                    Text(
                        text = t.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (t.status == "completed") c.labelTertiary else c.labelPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}
