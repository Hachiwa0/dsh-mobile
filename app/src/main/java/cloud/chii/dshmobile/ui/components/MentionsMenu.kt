package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.FileRefCandidate

/**
 * @ 文件引用菜单（任务 4.2；复用关系：本文件是 SlashCommandMenu.kt 的精简复制品——
 * Popup 锚定（BottomStart + 上移 4dp + 水平 clamp）、Surface 弹层样式（圆角 lg + 阴影 + 0.5dp 描边）、
 * 行高 28dp + 高亮 c.hover + 行尾 Check 的形态全部照搬 SlashCommandMenu；未做泛化抽基类的原因：
 * 两者行模型（目录/文件 vs 命令分组）、动词语义（drill/settle vs 执行）差异大，抽象成本高于复制，
 * 复制处均注明「照搬 SlashCommandMenu」。原生参照 dsh-client-ui-reference/src/client/index.ts 的
 * fileCandidate 行形态（index.ts:225-247：行名 + 父目录描述 + folder/file 图标）。
 *
 * 动词语义（方案 §5 阶段 4.2「进入目录为默认动词、选中此项次级」，与原生桌面相反——
 * 原生 settle=选目录本身、drill=下钻）：
 *  - 文件行：点击 = 选中注入（onPick）；
 *  - 目录行：点击 = 进入目录（onDrill，@词展开为目录路径继续过滤，菜单不关）；
 *    次级动词「选中此项」= 长按行 或 点行尾 ✓ 图标（onPick 注入目录原子引用）。
 * 键盘 ↑↓/Enter/Esc 仍由 Composer 的 onPreviewKeyEvent 处理（本文件只渲染 + 点选）。
 */

/**
 * @ 菜单渲染（锚定调用点上方；照搬 SlashCommandMenu 的 Popup/Surface 形态）。
 *
 * @param items 候选列表（fileReferences/list 防抖拉取结果，已由 store 缓存）
 * @param highlighted 高亮行索引（越界取 0；Enter 执行默认动词）
 * @param onDrill 进入目录（默认动词，仅目录行）
 * @param onPick 选中注入（文件行点击 / 目录行长按或行尾图标）
 * @param onDismiss 点外部关闭
 * @param offsetX 水平 clamp 偏移（调用方按锚点/屏宽计算，防出屏；同 SlashCommandMenu C6）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MentionsMenu(
    items: List<FileRefCandidate>,
    highlighted: Int,
    onDrill: (FileRefCandidate) -> Unit,
    onPick: (FileRefCandidate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    offsetX: Int = 0, // C6：水平 clamp 偏移（同 SlashCommandMenu）
) {
    if (items.isEmpty()) return
    val c = DshTheme.colors
    val safe = highlighted.coerceIn(0, items.lastIndex)
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.roundToPx() }
    // Popup 锚定形态照搬 SlashCommandMenu（BottomStart + 上移 4dp + focusable=false 保 IME 焦点）
    Popup(
        alignment = Alignment.BottomStart,
        offset = IntOffset(offsetX, -gapPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        Surface(
            shape = RoundedCornerShape(DshRadius.lg),
            color = c.bgLayer,
            shadowElevation = 8.dp, // prominent 阴影（通用 token「弹层」，同 SlashCommandMenu）
            border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        ) {
            Column(
                Modifier
                    .widthIn(min = 220.dp, max = 320.dp)
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(4.dp),
            ) {
                items.forEachIndexed { i, item ->
                    MentionRow(
                        item = item,
                        highlighted = i == safe,
                        onDrill = { onDrill(item) },
                        onPick = { onPick(item) },
                    )
                }
            }
        }
    }
}

/**
 * 单行（形态照搬 SlashCommandMenu 的 SlashRow）：类型图标 + 文件名（13sp）+ 父目录（12sp tertiary）
 * + 目录行行尾「选中此项」图标。点击动词按目录/文件分流（见组件注释）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MentionRow(
    item: FileRefCandidate,
    highlighted: Boolean,
    onDrill: () -> Unit,
    onPick: () -> Unit,
) {
    val c = DshTheme.colors
    val slash = item.path.lastIndexOf('/')
    val name = item.path.substring(slash + 1).ifEmpty { item.path }
    val parent = if (slash < 0) "" else item.path.substring(0, slash)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 28.dp) // 行高 28dp（同 SlashCommandMenu C6）
            .clip(RoundedCornerShape(DshRadius.md))
            .then(if (highlighted) Modifier.background(c.hover) else Modifier)
            // 默认动词：目录=进入（drill），文件=选中注入（次级动词=长按）
            .combinedClickable(
                onClick = { if (item.isDirectory) onDrill() else onPick() },
                onLongClick = onPick,
            )
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 类型图标：目录 Folder / 文件 Description（原生 fileCandidate icon: 'folder'|'file'）
        Icon(
            imageVector = if (item.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
            contentDescription = if (item.isDirectory) "目录" else "文件",
            tint = if (item.isDirectory) c.brand else c.labelTertiary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (item.isDirectory) "$name/" else name, // 目录行名带尾斜杠（对齐原生 name = `${name}${directory ? '/' : ''}`）
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            parent, // 行描述 = 父目录（对齐原生：根目录条目无父级则空）
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = c.labelTertiary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (item.isDirectory) {
            // 次级动词「选中此项」：目录行行尾 ✓ 图标（点击注入目录原子引用，不进入）
            Icon(
                Icons.Filled.Check,
                contentDescription = "选中此项",
                tint = c.labelSecondary,
                modifier = Modifier
                    .size(18.dp) // 视觉 14dp + 触控余量
                    .clip(RoundedCornerShape(4.dp))
                    .combinedClickable(onClick = onPick)
                    .semantics { contentDescription = "选中此项" },
            )
        } else if (highlighted) {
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
