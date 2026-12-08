package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.R
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.GoalState

/**
 * GoalBar（任务 3.3，方案 §5 阶段 3.3，原生参照 dsh-client-ui-goal/src/client/GoalBar.tsx）：
 * composer 上方目标条。
 *
 *  - 显示：目标文本（最多 2 行省略）+ 相位徽标（进行中/已暂停/已阻塞）；
 *  - 操作：编辑（卡内改文本 → goals/edit CAS）、暂停/恢复（goals/pause|resume）、
 *    清除（goals/clear）；
 *  - wire 通道（原生核实）：全部走专用 RPC goals 命名空间（CAS ref={id,revision}），非 /goal 命令；
 *    /goal 指令气泡由 1.3 GoalRow transcript 行承担，与本条互不影响；
 *  - 无 goal（null）与 complete 相位不渲染（原生 GoalBar.tsx：loading/null/complete → null）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalBar(
    goal: GoalState?,
    onEdit: (objective: String) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    if (goal == null || !goal.visible) return // 无目标 / 已完成：不占位
    var editing by remember(goal.id) { mutableStateOf(false) }
    var editDraft by remember(goal.id) { mutableStateOf("") }

    Surface(
        color = c.bgLayer,
        border = BorderStroke(1.dp, c.border),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            val (label, color) = when (goal.phase) {
                "paused" -> "已暂停的目标" to c.labelSecondary
                "blocked" -> "受阻的目标" to MaterialTheme.colorScheme.error
                else -> "进行中的目标" to c.accent
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_dsh_card_goal), null, Modifier.size(16.dp), tint = color)
                Text(label, style = MaterialTheme.typography.labelMedium, color = color)
            }
            if (editing) {
                OutlinedTextField(
                    value = editDraft, onValueChange = { editDraft = it },
                    label = { Text("目标内容") }, modifier = Modifier.fillMaxWidth(),
                    minLines = 2, maxLines = 4,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GoalCardAction(R.drawable.ic_dsh_card_check, "保存目标", enabled = editDraft.isNotBlank()) {
                        onEdit(editDraft.trim()); editing = false
                    }
                    GoalCardAction(R.drawable.ic_dsh_card_close, "取消编辑") { editing = false }
                }
            } else {
                Text(goal.objective, style = MaterialTheme.typography.bodySmall, color = c.labelPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    GoalCardAction(R.drawable.ic_dsh_card_edit, "编辑目标") {
                        editDraft = goal.objective; editing = true
                    }
                    GoalCardAction(R.drawable.ic_dsh_card_trash, "清除目标", action = onClear)
                    if (goal.phase == "active") {
                        GoalCardAction(R.drawable.ic_dsh_card_pause, "暂停目标", action = onPause)
                    } else {
                        GoalCardAction(R.drawable.ic_dsh_card_play, "恢复目标", action = onResume)
                    }
                }
            }
        }
    }
}

@Composable
private fun GoalCardAction(icon: Int, label: String, enabled: Boolean = true, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(16.dp))
    }
}
