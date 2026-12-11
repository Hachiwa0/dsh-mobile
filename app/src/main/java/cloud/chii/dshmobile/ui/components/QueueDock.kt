package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.QueuedItem
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * QueueDock（任务 3.1，原生参照 dsh-client-ui-conversation/src/client/queue/QueueDock.tsx +
 * locales.ts:376-389）：composer 上方队列条 + 点开底部 sheet 逐条管理。
 *
 *  - 收起态：「N 条排队消息」计数条（queue.count）；
 *  - 展开态：ModalBottomSheet 逐条显示 content（最多 3 行省略）+ placement 徽标（排队/插话）+
 *    「编辑」（弹编辑框改文本重新提交）、「删除」、「插话发送」（placement→steering）；
 *  - 操作失败文案由 store 写入 opError（queue.editFailed 语义），dock 顶部红字展示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueDock(
    items: List<QueuedItem>,
    error: String?,
    onEdit: (id: String, newText: String) -> Unit,
    onRemove: (id: String) -> Unit,
    onSteer: (id: String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    if (items.isEmpty() && error == null) return // 空队列且无错误：不渲染（对齐原生 empty → nothing）
    var expanded by remember { mutableStateOf(false) }
    // 编辑中的项与其草稿文本（弹编辑框改文本重新提交）
    var editing by remember { mutableStateOf<QueuedItem?>(null) }
    var editDraft by remember { mutableStateOf("") }

    Column(modifier = modifier.fillMaxWidth()) {
        // 失败提示（queue.editFailed 语义；点击清除）
        if (error != null) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = error,
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .clickable { onDismissError() }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        // queue.count 计数条：点开底部 sheet
        if (items.isNotEmpty()) {
            Surface(
                color = c.accent.copy(alpha = 0.08f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${items.size} 条排队消息", // queue.count
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.labelSecondary,
                    )
                    Text(
                        text = if (expanded) "收起" else "管理",
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.accent,
                    )
                }
            }
        }
    }

    if (expanded) {
        ModalBottomSheet(onDismissRequest = { expanded = false }) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                items(items, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PlacementBadge(item) // placement 徽标：排队/插话/上下文
                            }
                            Text(
                                text = item.content.ifBlank { "包含非文本内容" }, // queue.edit.unsupported 口径
                                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.bodySmall),
                                color = c.labelPrimary,
                                maxLines = 3, // 最多 3 行省略
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                                // 编辑排队消息（仅纯文本可编辑）
                                TextButton(
                                    enabled = item.content.isNotBlank(),
                                    onClick = { editing = item; editDraft = item.content },
                                ) {
                                    Icon(painterResource(DshIcons.Edit), null, Modifier.size(14.dp))
                                    Text("编辑", style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall))
                                }
                                // 插话发送：placement 改 steering
                                TextButton(onClick = { onSteer(item.id) }) {
                                    Text("插话发送", style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall))
                                }
                                // 删除排队消息
                                IconButton(onClick = { onRemove(item.id) }, modifier = Modifier.size(28.dp)) {
                                    Icon(painterResource(DshIcons.Delete), "删除排队消息", Modifier.size(16.dp), tint = c.labelSecondary)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = c.border, thickness = 0.5.dp)
                }
                item { androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp)) }
            }
        }
    }

    // 编辑弹框：改文本重新提交（queue.edit / queue.save）
    editing?.let { target ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("编辑排队消息") },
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
                    onClick = {
                        onEdit(target.id, editDraft)
                        editing = null
                    },
                    colors = ButtonDefaults.buttonColors(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
}

/** placement 徽标：排队（queued）/ 插话（steering）/ 上下文（context）。 */
@Composable
private fun PlacementBadge(item: QueuedItem) {
    val c = DshTheme.colors
    val (label, color) = when (item.placement) {
        "steering" -> "插话" to c.accent
        "context" -> "上下文" to c.labelSecondary
        else -> "排队" to c.labelSecondary
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = color.copy(alpha = 0.12f),
    ) {
        Text(
            text = label,
            style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
