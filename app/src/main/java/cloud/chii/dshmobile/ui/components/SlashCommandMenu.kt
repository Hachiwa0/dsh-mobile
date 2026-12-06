package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme

/**
 * 斜杠命令菜单（规范 §9 / 原生 PopupSelectView）：
 *  - draft 以 "/" 开头触发（点 "+" 选「命令」亦可强制展开）；query = "/" 后到首个空白前的词，
 *    过滤匹配英文名或中文别名（目标/计划/反馈/压缩/权限/导出），空 query 列全部；
 *  - 菜单锚 composer 上方（Popup BottomStart，offset 向上 4dp），min-width 220dp、max-height 320dp、
 *    内 padding 4dp、圆角 lg + 阴影（通用 token「弹层」）；
 *  - 行高 26dp、label 12sp + badge + detail 11sp tertiary，高亮 = c.hover 底（非实心蓝），
 *    高亮行行尾 Check 14dp；
 *  - 键盘 ↑↓/Enter/Esc 由 Composer 的 BasicTextField onPreviewKeyEvent 处理（本文件只出
 *    filter/highlight 的纯函数与渲染，不持有选中态）；
 *  - 六个内置命令全部可执行（C8）：统一走 commands/execute 通道（ChatStore.send 的 "/" 分流）；
 *    permission→权限选择器（复用现有 sheet）。
 */

/** 内置斜杠命令（顺序对齐原生：goal、plan、feedback、compact、permission、export；C8 全部启用）。 */
enum class SlashCommand(
    val en: String,
    val zh: String,
    val detail: String,
    val enabled: Boolean,
) {
    Goal("goal", "目标", "设定当前会话的目标", true),
    Plan("plan", "计划", "让 DSH 先制定执行计划", true),
    Feedback("feedback", "反馈", "提交使用反馈", true),
    Compact("compact", "压缩", "压缩当前会话上下文", true),
    Permission("permission", "权限", "调整当前会话的权限模式", true),
    Export("export", "导出", "导出当前会话内容", true),
}

/** 命令显示名：中文别名优先（原生 zh locale 命令名形态）。 */
private val SlashCommand.label: String get() = "$zh /$en"

/**
 * 从 draft 提取过滤词：以 "/" 开头且 "/" 后到首个空白前无更多 "/" 时取该词（大小写不敏感），
 * 其余情况返回 null（菜单不显示）。
 */
fun slashQueryOf(draft: String): String? {
    if (!draft.startsWith("/")) return null
    val rest = draft.substring(1)
    if (rest.contains('/')) return null
    return rest.substringBefore(' ').ifEmpty { "" }
}

/** query 过滤：英文名或中文别名 contains 匹配（忽略大小写）；空 query 返回全部。 */
fun filterSlashCommands(query: String): List<SlashCommand> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return SlashCommand.entries.toList()
    return SlashCommand.entries.filter { it.en.lowercase().contains(q) || it.zh.contains(q) }
}

/**
 * 斜杠命令菜单渲染（锚定调用点上方）。纯展示 + 点选；选中态（高亮索引）由调用方传入，
 * 键盘事件也在调用方（输入框 onPreviewKeyEvent）处理。
 *
 * @param query 过滤词（"/" 后的词，可为空）
 * @param highlighted 高亮行索引（在 [filterSlashCommands] 结果内；越界取 0）
 * @param onPick 点选命令（含灰显命令——调用方自行忽略 disabled 项）
 * @param onDismiss 点外部关闭
 */
@Composable
fun SlashCommandMenu(
    query: String,
    highlighted: Int,
    onPick: (SlashCommand) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offsetX: Int = 0, // C6：水平 clamp 偏移（由调用方按锚点/屏宽计算，防止菜单出屏）
) {
    val c = DshTheme.colors
    val items = filterSlashCommands(query)
    if (items.isEmpty()) return
    val safe = highlighted.coerceIn(0, items.lastIndex)
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.roundToPx() }
    Popup(
        alignment = Alignment.BottomStart,
        offset = IntOffset(offsetX, -gapPx), // C6：相对输入框 BottomStart 上移 4dp，x 已 clamp
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false), // 焦点留给输入框（IME/键盘不被抢）
    ) {
        Surface(
            shape = RoundedCornerShape(DshRadius.lg),
            color = c.bgLayer,
            shadowElevation = 8.dp, // prominent 阴影（通用 token「弹层」）
            border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        ) {
            Column(
                Modifier
                    .widthIn(min = 220.dp, max = 320.dp)
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(4.dp),
            ) {
                items.forEachIndexed { i, cmd ->
                    SlashRow(
                        command = cmd,
                        highlighted = i == safe,
                        onClick = { onPick(cmd) },
                    )
                }
            }
        }
    }
}

/** 单行：badge「命令」+ label（12sp）+ detail（11sp tertiary）+ 高亮底 c.hover + 行尾 Check。 */
@Composable
private fun SlashRow(command: SlashCommand, highlighted: Boolean, onClick: () -> Unit) {
    val c = DshTheme.colors
    val labelColor = if (command.enabled) c.labelPrimary else c.labelTertiary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 28.dp) // C6：行高 26→28dp（对齐 native）
            .clip(RoundedCornerShape(DshRadius.md))
            .then(if (highlighted) Modifier.background(c.hover) else Modifier)
            .clickable(enabled = command.enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // C8：8px badge（原生命令分组标记），固定小尺寸不参与挤压
        Text(
            "命令",
            fontSize = 8.sp,
            lineHeight = 10.sp,
            color = c.labelTertiary,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(c.hover)
                .padding(horizontal = 3.dp, vertical = 1.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            command.label,
            fontSize = 13.sp, // C6：12→13sp（对齐 native）
            lineHeight = 18.sp,
            color = labelColor,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            command.detail,
            fontSize = 12.sp, // C6：11→12sp
            lineHeight = 16.sp,
            color = c.labelTertiary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (highlighted) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = c.labelPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
