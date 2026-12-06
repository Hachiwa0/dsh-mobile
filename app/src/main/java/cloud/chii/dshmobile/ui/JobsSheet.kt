package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.store.JobsPanel
import cloud.chii.dshmobile.store.JobRow

/**
 * 任务 4.4「后台任务」底部抽屉（对标 dsh-client-ui-jobs JobListAction 的手机端形态）。
 * UI 只吃 [JobsPanel]（数据面见 store/JobsPanel.kt）：
 *  - 行 = 状态点（运行中绿 / 停止中与被杀警示 / 已完成勾 / 失败红）+ label + kind + detail；
 *  - 点行展开输出流面板（follow 流随展开开、收起断）；
 *  - 停止按钮两次点击确认：复用 domain/StopConfirmGate（armed 3s，原生 KILL_ARM_MS 同窗）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobsSheet(panel: JobsPanel?, onDismiss: () -> Unit) {
    if (panel == null) return
    val ui by panel.state.collectAsState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DshTheme.colors.bgLayer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        JobsSheetContent(
            ui = ui,
            onExpand = panel::expandRow,
            onCollapse = panel::collapseRow,
            onKill = panel::kill,
            onClose = onDismiss,
        )
    }
}

/** 抽屉内容（纯数据参数）。 */
@Composable
fun JobsSheetContent(
    ui: JobsPanel.Ui,
    onExpand: (String) -> Unit,
    onCollapse: () -> Unit,
    onKill: (String) -> Unit,
    onClose: () -> Unit,
) {
    val c = DshTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "后台任务",
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                modifier = Modifier.weight(1f),
            )
            if (ui.rows.isNotEmpty()) {
                Text(
                    text = "${ui.rows.count { it.live }}/${ui.rows.size} 运行中",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            ui.loading -> SheetLine("正在拉取任务列表…")
            ui.error != null -> SheetLine(ui.error!!)
            ui.rows.isEmpty() -> SheetLine("此会话暂无后台任务")
            else -> {
                for (row in ui.rows) {
                    JobRowView(
                        row = row,
                        expanded = ui.expandedJobId == row.jobId,
                        onToggle = {
                            if (ui.expandedJobId == row.jobId) onCollapse() else onExpand(row.jobId)
                        },
                        onKill = onKill,
                    )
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
private fun SheetLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = DshTheme.colors.labelTertiary,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

/** 状态点颜色（原生 JobListAction.dotState 同语义：running 绿 / stopping·killed 警示 / failed 红）。 */
@Composable
private fun statusDotColor(row: JobRow) = when (row.status) {
    cloud.chii.dshmobile.store.JobLifecycle.Running,
    cloud.chii.dshmobile.store.JobLifecycle.Completed -> DshTheme.colors.done
    cloud.chii.dshmobile.store.JobLifecycle.Stopping,
    cloud.chii.dshmobile.store.JobLifecycle.Killed -> DshTheme.colors.warn
    cloud.chii.dshmobile.store.JobLifecycle.Failed -> DshTheme.colors.error
}

/** 状态文案。 */
private fun statusLabel(row: JobRow): String = when (row.status) {
    cloud.chii.dshmobile.store.JobLifecycle.Running -> "运行中"
    cloud.chii.dshmobile.store.JobLifecycle.Stopping -> "停止中"
    cloud.chii.dshmobile.store.JobLifecycle.Completed -> "已完成"
    cloud.chii.dshmobile.store.JobLifecycle.Killed -> "已停止"
    cloud.chii.dshmobile.store.JobLifecycle.Failed -> "失败"
}

/** 一行任务 + 可选展开输出面板 + 两次点击停止。 */
@Composable
private fun JobRowView(
    row: JobRow,
    expanded: Boolean,
    onToggle: () -> Unit,
    onKill: (String) -> Unit,
) {
    val c = DshTheme.colors
    // 两次点击停止门（复用 domain/SubagentLive.StopConfirmGate，public；armed 3s 窗口）
    val gate = remember(row.jobId) { StopConfirmGate() }
    var armed by androidx.compose.runtime.remember(row.jobId) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 8.dp),
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(statusDotColor(row)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = row.label,
                    fontSize = 14.sp,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(statusLabel(row), row.kind, row.detail)
                        .joinToString(" · "),
                    fontSize = 12.sp,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.live) {
                Text(
                    // 两次点击停止：第一次进武装态（文案换「再点一次确认停止」），3s 内再按才发 kill
                    text = if (armed) "再点一次确认停止" else "停止",
                    fontSize = 12.sp,
                    color = if (armed) c.error else c.labelSecondary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            if (gate.tap()) {
                                armed = false
                                onKill(row.jobId)
                            } else {
                                armed = true
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        // 展开输出面板：follow 流增量文本（等宽小字；无输出提示占位）
        if (expanded) {
            Surface(
                color = c.codeBlockBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.padding(start = 18.dp, bottom = 6.dp).fillMaxWidth(),
            ) {
                Text(
                    text = row.outputText.ifEmpty {
                        if (row.followDone) "（无留存输出）" else "正在拉取输出…"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    ),
                    color = c.labelPrimary,
                    modifier = Modifier
                        .padding(8.dp)
                        .heightIn(max = 180.dp),
                )
            }
        }
    }
}
