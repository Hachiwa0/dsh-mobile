package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.relativeTime
import cloud.chii.dshmobile.SubagentSheetUi
import cloud.chii.dshmobile.SubagentEntryUi

/**
 * 子智能体弹层（C1，fix-session 数据侧消费端；对标差异 §3）。
 * 对标 @deepseek-ai/dsh-client-ui-subagent：catalog 行 = label/name + mode + createdAt + 运行点；
 * external 已在 VM 解析时跳过（catalog.ts），标题 = label ?: name ?: id 短前缀。
 * 本 composable 只吃纯数据（AppViewModel.subagentSheet），接线由主代理完成：
 *   ChatScreen 内 `SubagentSheet(sheet, onOpen = vm::openSubagentView, onDismiss = vm::closeSubagentSheet)`。
 */

/** 完整弹层：sheet 为 null 时不渲染（vm.subagentSheet 直接接进来即用）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentSheet(
    sheet: SubagentSheetUi?,
    onOpen: (childId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (sheet == null) return
    val c = DshTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.bgLayer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        SubagentSheetContent(
            entries = sheet.entries,
            loading = sheet.loading,
            failed = sheet.failed,
            migrationRequired = sheet.migrationRequired,
            onOpen = onOpen,
            onClose = onDismiss,
        )
    }
}

/**
 * 弹层内容（纯数据参数；可单独嵌在宿主自备的弹层里）。
 * @param entries catalog 行（external 已跳过、running 已与 session/list 对齐）
 * @param loading session/projections 请求中
 * @param failed rpc 失败（空态 + 失败条）
 * @param migrationRequired 服务端返回 migration-required（投影需迁移）
 */
@Composable
fun SubagentSheetContent(
    entries: List<SubagentEntryUi>,
    loading: Boolean,
    failed: Boolean,
    migrationRequired: Boolean,
    onOpen: (childId: String) -> Unit,
    onClose: () -> Unit,
) {
    val c = DshTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "子智能体",
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            if (entries.isNotEmpty()) {
                Text(
                    text = "${entries.count { it.running }}/${entries.size} 运行中",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            loading -> SheetHint("正在加载子智能体目录…")
            failed -> SheetHint("加载失败，请稍后重试")
            migrationRequired -> SheetHint("该会话格式需迁移，暂无法读取子智能体目录")
            entries.isEmpty() -> SheetHint("此会话暂无子智能体")
            else -> {
                for (e in entries) {
                    SubagentRow(e, onOpen = { onOpen(e.sessionId) })
                    Box(
                        Modifier.padding(start = 40.dp).fillMaxWidth().height(0.5.dp)
                            .background(c.border),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SheetHint(text: String) {
    val c = DshTheme.colors
    Box(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
}

/** catalog 行：状态点 + 标题 + mode/createdAt；运行中给蓝点 + 「运行中」徽标。 */
@Composable
private fun SubagentRow(e: SubagentEntryUi, onOpen: () -> Unit) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 运行态绿点（任务 4.6：running → c.success 绿点；空闲 → 灰点，口径同会话行）
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(if (e.running) c.success else c.labelTertiary),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = e.label ?: e.name ?: e.sessionId.take(8), // 标题 = label ?: name ?: id 短前缀
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text = modeLabel(e.mode), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                e.createdAt?.takeIf { it > 0 }?.let {
                    Text(
                        text = relativeTime(it, System.currentTimeMillis()),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                }
            }
        }
        if (e.running) {
            Text(
                text = "运行中",
                style = MaterialTheme.typography.labelSmall,
                color = c.success, // 任务 4.6：运行态统一绿色（与左侧绿点同色）
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clip(CircleShape) // 胶囊徽标（§6.2 pill 阶梯以 CircleShape 达成）
                    .background(c.userBubble)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        // 任务 4.6：external 子智能体带「外部子智能体」标记（不可续聊，进视图保持只读）
        if (e.external) {
            Text(
                text = "外部子智能体",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .clip(CircleShape)
                    .background(c.bgLayer)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** mode 中文标签（catalog.ts：one-shot | continuable | unknown；任务 4.6：external 行进列后补「外部」）。 */
private fun modeLabel(mode: String?): String = when (mode) {
    "one-shot" -> "一次性"
    "continuable" -> "可延续"
    "external" -> "外部"
    "unknown" -> "未知"
    else -> "未知"
}
