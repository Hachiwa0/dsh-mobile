package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.GoalState

/**
 * GoalBar（任务 3.3，方案 §5 阶段 3.3，原生参照 dsh-client-ui-goal/src/client/GoalBar.tsx）：
 * composer 上方目标条。
 *
 *  - 显示：目标文本（最多 2 行省略）+ 相位徽标（进行中/已暂停/已阻塞）；
 *  - 操作：编辑（对话框改文本 → goals/edit CAS）、暂停/恢复（goals/pause|resume）、
 *    清除（二次确认 → goals/clear）；
 *  - wire 通道（原生核实）：全部走专用 RPC goals 命名空间（CAS ref={id,revision}），非 /goal 命令；
 *    /goal 指令气泡由 1.3 GoalRow transcript 行承担，与本条互不影响；
 *  - 无 goal（null）与 complete 相位不渲染（原生 GoalBar.tsx：loading/null/complete → null）。
 */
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
    var editing by remember { mutableStateOf(false) }
    var editDraft by remember { mutableStateOf("") }
    var confirmingClear by remember { mutableStateOf(false) }

    Surface(
        color = c.accent.copy(alpha = 0.08f),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 相位徽标（active/paused/blocked；complete 已在上层过滤）
            val (phaseLabel, phaseColor) = when (goal.phase) {
                "paused" -> "已暂停" to c.labelSecondary
                "blocked" -> "已阻塞" to MaterialTheme.colorScheme.error
                else -> "进行中" to c.accent
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = phaseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = phaseColor,
                )
                Text(
                    text = goal.objective,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelPrimary,
                    maxLines = 2, // 最多 2 行省略
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 编辑：对话框改文本（提交 = goals/edit CAS）
            IconButton(onClick = { editDraft = goal.objective; editing = true }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Edit, "编辑目标", Modifier.size(16.dp), tint = c.labelSecondary)
            }
            // 暂停 / 恢复（active → 暂停；其余 → 恢复，原生 resume 判定口径）
            val resume = goal.phase != "active"
            IconButton(
                onClick = { if (resume) onResume() else onPause() },
                modifier = Modifier.size(28.dp),
            ) {
                if (resume) {
                    Icon(Icons.Outlined.PlayArrow, "恢复目标", Modifier.size(16.dp), tint = c.labelSecondary)
                } else {
                    Icon(Icons.Outlined.Pause, "暂停目标", Modifier.size(16.dp), tint = c.labelSecondary)
                }
            }
            // 清除：二次确认
            IconButton(onClick = { confirmingClear = true }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Delete, "清除目标", Modifier.size(16.dp), tint = c.labelSecondary)
            }
        }
    }

    // 编辑对话框：改目标文本（CAS 提交后新投影由 goal/change 事件回推）
    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("编辑目标") },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6,
                )
            },
            confirmButton = {
                Button(
                    enabled = editDraft.isNotBlank(),
                    onClick = { onEdit(editDraft.trim()); editing = false },
                    colors = ButtonDefaults.buttonColors(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
        )
    }

    // 清除二次确认
    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text("清除目标") },
            text = { Text("确定清除当前目标？清除后需重新 /goal 设定。") },
            confirmButton = {
                Button(
                    onClick = { onClear(); confirmingClear = false },
                    colors = ButtonDefaults.buttonColors(),
                ) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirmingClear = false }) { Text("取消") } },
        )
    }
}
