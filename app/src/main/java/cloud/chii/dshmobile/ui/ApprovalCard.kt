package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme

/**
 * 审批卡（S3.5，修改计划-v2 §14.1）：composer 区上方一次一张。
 * 结构：状态点 + 「等待审批」· 工具名 · reason/displayReason · 拒绝/允许两按钮。
 * 提交中整卡禁用并显示 busy；失败由 VM 回滚（卡片保留可再点）；Host cancel 帧移除。
 */
@Composable
fun ApprovalCard(
    toolName: String,
    reasonText: String?,
    busy: Boolean,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgLayer,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 状态点：等待时 done 色常亮（动效仅限 Motion token，此处静态即可）
                androidx.compose.foundation.layout.Box(
                    Modifier.size(8.dp).clip(CircleShape).background(c.done),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "等待审批",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelTertiary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = toolName,
                    style = MaterialTheme.typography.labelLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (!reasonText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = reasonText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                // 提交中整卡禁用（§14.1）：按钮 enabled=false，卡片整体降透明表达 busy
                OutlinedButton(
                    onClick = onReject,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "拒绝", style = MaterialTheme.typography.labelLarge, color = if (busy) c.labelTertiary else c.labelSecondary)
                }
                Button(
                    onClick = onAllow,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "允许一次", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * 审批卡通用兜底（审查条目12）：parseApprovalView 返回 null（缺 toolName 等字段）时渲染——
 * 「等待审批」+ eventId + 允许/拒绝。不渲染兜底卡会让 agent 端永久挂起等待审批结果。
 */
@Composable
fun GenericApprovalCard(
    eventId: String,
    busy: Boolean,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgLayer,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Box(
                    Modifier.size(8.dp).clip(CircleShape).background(c.done),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "等待审批",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelTertiary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    // 载荷解析失败：用 eventId 标识这笔待审批
                    text = eventId,
                    style = MaterialTheme.typography.labelLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "工具信息无法解析，请谨慎确认后选择允许或拒绝",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButton(
                    onClick = onReject,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "拒绝", style = MaterialTheme.typography.labelLarge, color = if (busy) c.labelTertiary else c.labelSecondary)
                }
                Button(
                    onClick = onAllow,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "允许一次", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
