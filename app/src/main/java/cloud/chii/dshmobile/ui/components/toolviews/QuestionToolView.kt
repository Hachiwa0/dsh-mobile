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
 * 任务 2.8：提问视图（ask_user_question，原生参照 toolviews/ask-question-row.tsx
 * + models/ask-question-card-model.ts）。展开区逐问两段：
 *  1. 问题文本（可选 header 作为小节标签）+ 选项列表（label 一行、description
 *     弱化一行，多选标记「多选」胶囊）；
 *  2. 已回答时：从 output 结果 JSON 的 answers 数组（PROTOCOL.md §14.2 核实结构
 *     {id, selected:[string], custom?}）按 id 配对显示所选答案——选项逐条 ✓，
 *     custom 补充文字另起一行；跳过（selected 空且无 custom）显示「已跳过」。
 * 收起态单行由 ToolResultRow 统一维护，本视图只画展开区。
 */

/** 一个问题的答案呈现（配对结果）：selected 选项 / custom 文本 / 跳过标记。 */
private data class AnswerView(val selected: List<String>, val custom: String?, val skipped: Boolean)

/** 按 id 找对应答案（answers 无该 id 时返回 null = 尚未回答）。 */
private fun answerOf(answers: List<AnswerEntry>, id: String): AnswerView? =
    answers.firstOrNull { it.id == id }?.let { AnswerView(it.selected, it.custom, it.skipped) }

/** 提问视图正文：ToolResultRow 分派处调用（与 BashToolViewBody 同形态）。 */
@Composable
fun QuestionToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：arguments / output 不变时不重复计算
    val summary = remember(item.arguments, item.output) {
        questionSummary(item.arguments, item.output)
    }
    Column(modifier.fillMaxWidth()) {
        if (summary.questions.isEmpty()) {
            // 构造侧畸形（无 questions 数组）：至少提示有这一问，不整段空白
            Text(
                text = "（无问题明细）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
        summary.questions.forEach { q ->
            // 1. 问题文本（header 作为小节标签，缺省固定「问题」）
            ViewSectionLabel(q.header ?: "问题")
            Spacer(Modifier.height(2.dp))
            Text(
                text = q.question,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelPrimary,
                modifier = Modifier.fillMaxWidth(),
            )
            if (q.multiSelect) {
                Spacer(Modifier.height(2.dp))
                PillRow { StatPill(label = "多选", tone = c.accent) }
            }
            // 2. 选项列表（可缺：无 options 的问题只显示问题文本）
            q.options.forEach { option ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "○",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                    Column(Modifier.padding(start = 6.dp)) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        option.description?.let { d ->
                            Text(
                                text = d,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.labelTertiary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            // 3. 已回答：显示所选答案（✓ 逐条 + custom 补充 / 跳过标记）
            answerOf(summary.answers, q.id)?.let { a ->
                Spacer(Modifier.height(4.dp))
                if (a.skipped) {
                    Text(
                        text = "已跳过",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                } else {
                    a.selected.forEach { sel ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "✓",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.success,
                            )
                            Text(
                                text = sel,
                                style = MaterialTheme.typography.labelMedium,
                                color = c.labelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                    a.custom?.let { custom ->
                        Text(
                            text = "补充：$custom",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
