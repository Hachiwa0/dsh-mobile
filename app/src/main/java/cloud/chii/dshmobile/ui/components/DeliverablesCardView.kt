package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.ui.icons.DshIcons

/**
 * 任务 4.7「turn 尾变更文件卡」渲染（ChatItem.DeliverablesCard，node key = turn-tail）：
 * 折叠卡列出本回合 write / edit / apply_patch 产出的文件路径；默认只展示前
 * [cloud.chii.dshmobile.domain.DeliverablesFold.LIMIT] 行（方案口径：四行后折叠计数），
 * 超出折叠为「还有 N 个文件」计数行，点按展开/收起全部路径。
 * 与原生 turn-tail 的差异：原生挂在回合尾挂载点 + 文件可点开预览；手机端只保留
 * 路径清单 + 点按复制路径（文件预览能力本端没有宿主面）。
 */
@Composable
internal fun DeliverablesCardView(item: ChatItem.DeliverablesCard) {
    val c = DshTheme.colors
    var expanded by remember(item.key) { mutableStateOf(false) }
    val (visible, hidden) = cloud.chii.dshmobile.domain.DeliverablesFold.fold(item.paths)
    Surface(
        color = c.bgLayer,
        shape = RoundedCornerShape(DshRadius.md),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            // 标题行：「本轮变更文件」+ 数量
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    DshIcons.Deliverable,
                    contentDescription = null,
                    tint = c.labelSecondary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "本轮变更文件",
                    fontSize = 13.sp,
                    color = c.labelPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${item.paths.size} 个",
                    fontSize = 12.sp,
                    color = c.labelTertiary,
                )
            }
            Spacer(Modifier.height(4.dp))
            // 路径行：点按复制路径（与消息复制共用宿主剪贴板通道由调用方注入时才可用，
            // 这里直接用 LocalClipboardManager——卡为叶子渲染器，不回宿主）
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            var copied by remember(item.key) { mutableStateOf(false) }
            val shown = if (expanded) item.paths else visible
            for (p in shown) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DshRadius.sm))
                        .clickable {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(p))
                            copied = true
                        }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = p,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = c.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            // 折叠计数行 / 已复制回显
            when {
                !expanded && hidden > 0 -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DshRadius.sm))
                        .clickable { expanded = true }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = "还有 $hidden 个文件",
                        fontSize = 12.sp,
                        color = c.brand,
                    )
                }
                expanded && hidden > 0 -> Text(
                    text = "收起",
                    fontSize = 12.sp,
                    color = c.brand,
                    modifier = Modifier
                        .clip(RoundedCornerShape(DshRadius.sm))
                        .clickable { expanded = false }
                        .padding(vertical = 2.dp),
                )
            }
            if (copied) {
                Text(
                    text = "路径已复制",
                    fontSize = 11.sp,
                    color = c.labelTertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}
