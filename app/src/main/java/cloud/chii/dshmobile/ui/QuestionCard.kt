package cloud.chii.dshmobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.QuestionAnswer
import cloud.chii.dshmobile.domain.QuestionView
import cloud.chii.dshmobile.domain.buildAnswersJson
import kotlinx.serialization.json.JsonObject

/**
 * 追问卡（S3.5，修改计划-v2 §14.2）：问题逐个作答（一次显示一题 + 进度），
 * 单选 RadioButton / 多选 Checkbox，custom 自由输入框，提交/取消；提交中禁用。
 * intent=plan-review 也走通用卡（§14.2：intent 只改呈现不改协议；顶部加「计划评审」标记）。
 */
@Composable
fun QuestionCard(
    questions: List<QuestionView>,
    busy: Boolean,
    onSubmit: (answersJson: JsonObject) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    // 逐题作答状态：每题已选 label 集合 + 自由输入（key = question.id）
    val selected = remember(questions) { mutableStateOf(mapOf<String, Set<String>>()) }
    val customs = remember(questions) { mutableStateOf(mapOf<String, String>()) }
    var index by remember(questions) { mutableStateOf(0) }

    val q = questions.getOrNull(index) ?: return
    val picks = selected.value[q.id] ?: emptySet()
    val customText = customs.value[q.id].orEmpty()
    // 本题已答 = 有选中项或填了自定义文本；全部题已答才允许提交
    val answered = picks.isNotEmpty() || customText.isNotBlank()
    val allAnswered = questions.indices.all { i ->
        val qq = questions[i]
        (selected.value[qq.id]?.isNotEmpty() == true) || !customs.value[qq.id].isNullOrBlank()
    }

    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgLayer,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            // 标题行：plan-review 标记 + 进度
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (q.planReview) "计划评审 · 待确认" else "需要你的回答",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (q.planReview) c.accent else c.labelSecondary,
                )
                Spacer(Modifier.weight(1f))
                if (questions.size > 1) {
                    Text(
                        text = "${index + 1}/${questions.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                }
            }
            q.header?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = q.question,
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            q.detail?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            }

            // 选项：单选 RadioButton / 多选 Checkbox（§14.2）
            if (q.options.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                for (opt in q.options) {
                    val checked = opt.label in picks
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (q.multiSelect) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    if (!busy) {
                                        val next = (selected.value[q.id] ?: emptySet()).let { cur ->
                                            if (on) cur + opt.label else cur - opt.label
                                        }
                                        selected.value = selected.value + (q.id to next)
                                    }
                                },
                                enabled = !busy,
                            )
                        } else {
                            RadioButton(
                                selected = checked,
                                onClick = {
                                    if (!busy) selected.value = selected.value + (q.id to setOf(opt.label))
                                },
                                enabled = !busy,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = opt.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.labelPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            opt.description?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                            }
                        }
                    }
                }
            }

            // custom 自由输入框（§14.2：「其他」补充说明）
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = customText,
                onValueChange = { v -> if (!busy) customs.value = customs.value + (q.id to v) },
                enabled = !busy,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
                placeholder = { Text("其他：补充说明（可选）", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = c.accent,
                    unfocusedBorderColor = c.border,
                ),
                minLines = 1,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("取消", style = MaterialTheme.typography.labelLarge, color = if (busy) c.labelTertiary else c.labelSecondary)
                }
                if (index < questions.size - 1) {
                    // 多问题逐个作答（§14.2）：下一题需本题已答
                    Button(
                        onClick = { index++ },
                        enabled = !busy && answered,
                        colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("下一题", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Button(
                        onClick = {
                            // 组包 {"answers":[{id,selected,custom?}]}（PLAN-05，Web 同构）
                            val answers = questions.map { qq ->
                                QuestionAnswer(
                                    id = qq.id,
                                    selected = (selected.value[qq.id] ?: emptySet()).toList(),
                                    custom = customs.value[qq.id]?.takeIf { it.isNotBlank() },
                                )
                            }
                            onSubmit(buildAnswersJson(answers))
                        },
                        enabled = !busy && allAnswered,
                        colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (busy) "提交中…" else "提交", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
