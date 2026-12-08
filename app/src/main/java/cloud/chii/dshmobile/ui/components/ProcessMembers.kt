package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.R
import cloud.chii.dshmobile.design.DshTheme

/** 与 ProcessRail 同值（原生 --dsw-radius-sm 的移动端取值）。 */
private val DshRadiusSm = 4.dp

// 过程组的成员行（折叠态一行 + 展开态正文）。自 ProcessRail.kt 拆出：
// 组头/活动行与成员行是两类构件，前者跟"当前活动"有关，后者跟"历史成员"有关。
// 拆出同时把文件压回 600 行红线内（check.sh [d]）。

/**
 * 组内成员行（反馈修复卡 B，对标原生 turn-process 展开态成员行）：
 * 图标 14dp + 标题 + 「 · 」（locale message.turnProcess.separator，空格·空格）+
 * 次要色 detail（labelTertiary）。简洁档（liveProcessDetail=false 口径）不显示 detail。
 */
@Composable
internal fun ProcessMemberRow(
    @androidx.annotation.DrawableRes iconRes: Int,
    title: String,
    detail: String,
    /** 是否显示 detail——由调用方按展示策略决定（工具行=liveProcessDetail，推理行=settledReasoningPreview）。 */
    detailVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val detailOn = detailVisible
    Row(modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(iconRes), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = c.labelPrimary,
            maxLines = 1,
        )
        if (detailOn && detail.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = " · ",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelTertiary,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 可展开的组成员行（对标原生：组体里的成员行本身就是折叠行——推理行点开是完整推理，
 * 工具行点开是完整入参/输出）。
 *
 * 折叠态：`[图标] 标题 · 摘要`；摘要为空时只出标题。展开态：在行下方补一段 Markdown 正文。
 */
@Composable
internal fun ProcessMemberDisclosure(
    @androidx.annotation.DrawableRes iconRes: Int,
    title: String,
    preview: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    var open by remember(title, body.length) { mutableStateOf(false) }
    val c = DshTheme.colors
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .clickable(enabled = body.isNotBlank()) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 前导位同样只有一个字形（原生 DisclosureRow / ReasoningRow 同一规则）：
            // 收起 = 该行自己的图标；展开 = 向上箭头顶替图标（图标让位，两个不同时出现）。
            Icon(
                painter = painterResource(if (open) R.drawable.ic_dsh_chevron_up else iconRes),
                contentDescription = if (open) "收起" else null,
                tint = if (open) c.labelTertiary else c.labelSecondary,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = c.labelPrimary,
                maxLines = 1,
            )
            if (preview.isNotEmpty() && !open) {
                Spacer(Modifier.width(8.dp))
                Text(" · ", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (open && body.isNotBlank()) {
            MarkdownText(
                text = body,
                modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 4.dp),
                dense = true, // 次要字号：展开体不该按正文 bodyLarge 渲染
            )
        }
    }
}
