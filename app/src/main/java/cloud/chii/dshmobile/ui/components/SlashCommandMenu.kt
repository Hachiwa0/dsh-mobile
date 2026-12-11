package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.CommandCatalogLogic
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * 斜杠命令菜单（规范 §9 / 原生 PopupSelectView；任务 4.3「动态命令目录」重写）：
 *  - **SlashCommand enum 已删除**（方案 §3.4 缺陷）：菜单数据 = 宿主目录命令（commands/list，
 *    分组 Add/Commands 按目录折叠，见 CommandCatalogLogic.groupOf）+ 技能（skills/list，
 *    分组 Skills）+ Permission 本地固定项（仍走本地权限 sheet，特判见 ChatScreen 分流）；
 *  - draft 以 "/" 开头触发（点 "+" 选「命令」亦可强制展开）；query = "/" 后到首个空白前的词，
 *    过滤匹配英文名或中文别名（目录下发 aliases 优先，内置六命令走 目标/计划/反馈/压缩/权限/导出
 *    硬编码兜底），空 query 列全部；目录加载失败/为空时由 CommandCatalogLogic.effectiveCommands
 *    回退内置六命令（离线兜底）；
 *  - 菜单锚 composer 上方（Popup BottomStart，offset 向上 4dp），min-width 220dp、max-height 320dp、
 *    内 padding 4dp、圆角 lg + 阴影（通用 token「弹层」）；分组标题小字行（原生 Add/Commands 节标题）；
 *  - 行高 28dp、label 13sp + badge + detail 12sp tertiary，高亮 = c.hover 底（非实心蓝），
 *    高亮行行尾 Check 14dp；
 *  - 键盘 ↑↓/Enter/Esc 由 Composer 的 BasicTextField onPreviewKeyEvent 处理（本文件只出
 *    filter/build 的纯函数与渲染，不持有选中态）。
 */

/** 从 draft 提取过滤词：以 "/" 开头且 "/" 后到首个空白前无更多 "/" 时取该词（大小写不敏感），其余情况返回 null。 */
fun slashQueryOf(draft: String): String? {
    if (!draft.startsWith("/")) return null
    val rest = draft.substring(1)
    if (rest.contains('/')) return null
    return rest.substringBefore(' ').ifEmpty { "" }
}

/**
 * 菜单行分组标题（原生 Add/Commands 节形态）：组名原样展示（Add / Commands / Skills）。
 * 行模型与过滤逻辑全部在 [CommandCatalogLogic]（纯函数，单测覆盖）。
 */
private fun groupTitle(group: String): String = when (group) {
    CommandCatalogLogic.GROUP_ADD -> "添加"
    CommandCatalogLogic.GROUP_COMMANDS -> "命令"
    CommandCatalogLogic.GROUP_SKILLS -> "技能"
    else -> group
}

/**
 * 斜杠菜单渲染（锚定调用点上方）。纯展示 + 点选；菜单数据由调用方传入（目录折叠结果），
 * 键盘事件也在调用方（输入框 onPreviewKeyEvent）处理。
 *
 * @param query 过滤词（"/" 后的词，可为空）
 * @param items 菜单数据（CommandCatalogLogic.buildMenuItems 的输出）
 * @param highlighted 高亮行索引（在 [CommandCatalogLogic.filterMenuItems] 结果内；越界取 0）
 * @param onPick 点选行（执行分流在 ChatScreen：命令/权限特判/技能）
 * @param onDismiss 点外部关闭
 */
@Composable
fun SlashCommandMenu(
    query: String,
    items: List<CommandCatalogLogic.SlashMenuItem>,
    highlighted: Int,
    onPick: (CommandCatalogLogic.SlashMenuItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offsetX: Int = 0, // C6：水平 clamp 偏移（由调用方按锚点/屏宽计算，防止菜单出屏）
) {
    val c = DshTheme.colors
    val visible = CommandCatalogLogic.filterMenuItems(query, items)
    if (visible.isEmpty()) return
    val safe = highlighted.coerceIn(0, visible.lastIndex)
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
                // 分组标题：按首现顺序插小字行（对齐原生 groupOptions 的「组按首现排」口径）
                var lastGroup: String? = null
                visible.forEachIndexed { i, item ->
                    if (item.group != lastGroup) {
                        lastGroup = item.group
                        GroupHeaderRow(groupTitle(item.group))
                    }
                    SlashRow(
                        item = item,
                        highlighted = i == safe,
                        onClick = { onPick(item) },
                    )
                }
            }
        }
    }
}

/** 分组标题小字行（10sp tertiary，行高紧凑）。 */
@Composable
private fun GroupHeaderRow(title: String) {
    Text(
        title,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        color = MaterialTheme.colorScheme.outline, // 走主题 outline（比 tertiary 更弱一级）
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 7.dp, end = 7.dp, top = 5.dp, bottom = 2.dp),
    )
}

/** 单行：badge + label（13sp）+ detail（12sp tertiary）+ 高亮底 c.hover + 行尾 Check。 */
@Composable
private fun SlashRow(
    item: CommandCatalogLogic.SlashMenuItem,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 28.dp) // C6：行高 26→28dp（对齐 native）
            .clip(RoundedCornerShape(DshRadius.md))
            .then(if (highlighted) Modifier.background(c.hover) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // C8：8px badge（分组标记：命令/技能/本地），固定小尺寸不参与挤压
        Text(
            when (item.kind) {
                CommandCatalogLogic.Kind.Skill -> "技能"
                CommandCatalogLogic.Kind.LocalPermission -> "本地"
                else -> "命令"
            },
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
            item.title,
            fontSize = 13.sp, // C6：12→13sp（对齐 native）
            lineHeight = 18.sp,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            item.detail,
            fontSize = 12.sp, // C6：11→12sp
            lineHeight = 16.sp,
            color = c.labelTertiary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (highlighted) {
            Spacer(Modifier.width(6.dp))
            Icon(
                painterResource(DshIcons.Check),
                contentDescription = null,
                tint = c.labelPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
