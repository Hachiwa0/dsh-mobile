package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.R
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/** The session's `todos` dock (not Jobs). Source behavior: TodoPanel.tsx:51–108. */
@Composable
fun TodoDock(todos: List<ChatItem.TodoEntry>?, modifier: Modifier = Modifier) {
    if (todos.isNullOrEmpty()) return
    val c = DshTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val done = todos.count { it.status == "completed" }
    val active = todos.count { it.status == "in_progress" }
    val remaining = todos.size - done - active
    val summary = listOf(done to "已完成", active to "进行中", remaining to "待处理")
        .filter { it.first > 0 }.joinToString("\u2002·\u2002") { (count, label) -> "$count $label" }
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        color = c.bgLayer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, c.border),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_dsh_card_checklist), null, Modifier.size(18.dp), tint = c.labelPrimary)
                Column(Modifier.weight(1f)) {
                    Text("任务", style = MaterialTheme.typography.labelMedium, color = c.labelPrimary)
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = c.labelSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(painterResource(if (expanded) R.drawable.ic_dsh_card_chevron_down else R.drawable.ic_dsh_card_chevron_up),
                    null, Modifier.size(18.dp), tint = c.labelSecondary)
            }
            if (expanded) {
                HorizontalDivider(color = c.border)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp), contentPadding = PaddingValues(12.dp, 4.dp)) {
                    items(todos) { item ->
                        val completed = item.status == "completed"
                        val ongoing = item.status == "in_progress"
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val status = when { completed -> "已完成"; ongoing -> "进行中"; else -> "待处理" }
                            Box(Modifier.size(16.dp).semantics { stateDescription = status }, contentAlignment = Alignment.Center) {
                                if (completed) {
                                    Icon(painterResource(R.drawable.ic_dsh_card_check), null, Modifier.size(12.dp), tint = c.done)
                                } else {
                                    Surface(shape = androidx.compose.foundation.shape.CircleShape,
                                        color = if (ongoing) c.accent else c.border,
                                        modifier = Modifier.size(7.dp)) {}
                                }
                            }
                            Text(item.content, style = MaterialTheme.typography.bodySmall,
                                color = if (completed) c.labelSecondary else c.labelPrimary)
                        }
                    }
                }
            }
        }
    }
}
