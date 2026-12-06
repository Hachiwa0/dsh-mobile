package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * TodoDock（任务 3.2，方案 §5 阶段 3.2）：composer 上方 todo 窄条 + 点开底部 sheet 完整清单。
 *
 *  - 收起态：进度「完成 n/总 m」+ 最近一条进行中事项文本 + 展开 chevron，占位高度 ≤36dp；
 *  - 展开态：ModalBottomSheet 逐条三态点 + 文本（与 1.3 TodoCardView 同视觉）；
 *  - 无 todos（清单为空/未收到 todo/write）不渲染，不占位（原生口径 empty → nothing）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoDock(
    todos: List<ChatItem.TodoEntry>?,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    if (todos.isNullOrEmpty()) return // 无清单：不占位
    var expanded by remember { mutableStateOf(false) }
    val done = todos.count { it.status == "completed" }
    // 最近一条进行中事项（无则不显示第二段）
    val doing = todos.firstOrNull { it.status == "in_progress" }?.content

    Surface(
        color = c.accent.copy(alpha = 0.08f),
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .heightIn(max = 36.dp) // 占位高度上限（任务 3.2 约束）
            .clickable { expanded = true },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "清单 $done/${todos.size}",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelSecondary,
            )
            doing?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = "展开清单",
                modifier = Modifier.padding(0.dp),
                tint = c.labelSecondary,
            )
        }
    }

    if (expanded) {
        ModalBottomSheet(onDismissRequest = { expanded = false }) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                // 首行计数（TodoCardView 同文案口径）
                item {
                    val d = todos.count { it.status == "completed" }
                    val g = todos.count { it.status == "in_progress" }
                    val p = todos.count { it.status == "pending" }
                    Text(
                        "清单 · 完成 $d · 进行 $g · 待办 $p",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.labelSecondary,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                items(todos) { t ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // 三态点（TodoCardView 同视觉：✓ accent / ▶ 主色 / ○ 弱色）
                        Text(
                            when (t.status) {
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
                        Text(
                            t.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (t.status == "completed") c.labelTertiary else c.labelPrimary,
                        )
                    }
                }
                item { Column(Modifier.padding(bottom = 24.dp)) {} } // sheet 底部留白
            }
        }
    }
}
