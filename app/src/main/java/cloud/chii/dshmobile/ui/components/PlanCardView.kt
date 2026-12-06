package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.ui.icons.DshIcon
import cloud.chii.dshmobile.ui.icons.DshIcons

// ============================================================================
// A6「计划正文卡」（原生 turn-tail 挂载点 PlanCards + PlanPreview 对应面）：
// 收起态 = markdown 图标 + 计划标题（正文首个 # 标题）+「查看计划」；点开全屏
// bottom sheet 经 MarkdownText 渲染完整正文（可滚动；MarkdownText 代码块自带复制）。
// 去重：评审请求在途（host.hasPendingPlanReview）时整卡不渲染——只显评审卡；
// 评审结束（应答/取消）后本卡自然回到 transcript 留档，无评审计划同样有卡。
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanCardView(plan: ChatItem.PlanCard) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    // 评审在途 → 隐藏（评审卡已含全文；两张卡同屏即重复）
    if (host?.hasPendingPlanReview(plan.callId) == true) return
    var sheetOpen by remember(plan.callId) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgLayer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { sheetOpen = true },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DshIcon(DshIcons.Deliverable, contentDescription = "计划", tint = c.labelTertiary, size = cloud.chii.dshmobile.ui.icons.IconSize.title)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = plan.title ?: "执行计划",
                    style = MaterialTheme.typography.titleSmall,
                    color = c.labelPrimary,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = "计划文档",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
            Text(
                text = "查看计划",
                style = MaterialTheme.typography.labelMedium,
                color = c.accent,
            )
        }
    }
    if (sheetOpen) {
        // 全屏 sheet：正文可滚动阅读（MarkdownText 支持超长截断展开 + 代码块复制）
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            containerColor = c.bgLayer,
            shape = RoundedCornerShape(topStart = DshRadius.sheet, topEnd = DshRadius.sheet),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = plan.title ?: "执行计划",
                    style = MaterialTheme.typography.titleMedium,
                    color = c.labelPrimary,
                )
                Spacer(Modifier.height(10.dp))
                MarkdownText(text = plan.markdown, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
