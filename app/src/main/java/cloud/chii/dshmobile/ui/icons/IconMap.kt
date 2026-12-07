package cloud.chii.dshmobile.ui.icons

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size

/**
 * 图标统一映射（规范 §3：原生 → Material 3）。逐文件替换散落引用时只允许从这里取图标；
 * 不引入第三方图标库。行内控件图标 14dp、标题/按钮图标 16dp（附：通用设计 token）。
 */
object DshIcons {
    // ---- composer（§3 发送四态）----
    val Add = Icons.Outlined.Add // "+"（14dp）
    val Send = Icons.Outlined.Send // 发送纸飞机（16dp）
    val Retry = Icons.Outlined.PlayArrow // 重试（continue 1.5×→24dp）
    // 停止：无图标 —— 自绘 10dp 圆角方（保留 Composer.StopVisual 实现，§3）

    // ---- 侧边栏（§7）----
    val Search = Icons.Outlined.Search
    val NewChat = Icons.Outlined.AddComment // IconNewChatOutline
    val Pin = Icons.Outlined.PushPin // IconPin/Unpin 16px
    val Archive = Icons.Outlined.Inventory2 // IconArchiveClose
    val Unarchive = Icons.Outlined.Unarchive // IconArchiveOpen/恢复

    // ---- dock（§6）：已迁至原生 SVG 转制的 VectorDrawable ----
    // 原生 StatsPills.tsx 用 IconDatabaseOutlineRegular（数据库圆柱）/ IconGaugeOutlineRegular（仪表盘）。
    // Material 图标集没有 database 圆柱，最近的 Storage 是硬盘方块，形状不对 —— 故不再在此映射，
    // 由 StatsDock 直接用 painterResource(R.drawable.ic_dsh_database / ic_dsh_gauge)。
    // 不要再往这里加回 Storage/Speed。

    // ---- 设置 / 功能入口（§1）----
    val More = Icons.Outlined.MoreHoriz // IconEllipsisOutline（横向三点）
    val Settings = Icons.Outlined.Settings // IconSettingsOutline
    val Crash = Icons.Outlined.BugReport
    val Experiment = Icons.Outlined.Science // GLM 实验功能（保留）
    val Close = Icons.Outlined.Close
    val Check = Icons.Filled.Check

    // ---- 消息动作栏（任务 3.8）----
    val Copy = Icons.Outlined.ContentCopy // 复制全文
    val Like = Icons.Outlined.ThumbUp // 赞（feedback rating=positive）
    val Dislike = Icons.Outlined.ThumbDown // 踩（feedback rating=negative）
    val Fork = Icons.Outlined.AccountTree // 分支（session/fork）
    // 任务 4.7/4.4：交付文件（DeliverablesCardView 标题行，原生 FileTypeIcon 的文件语义近似）
    val Deliverable = Icons.Outlined.Description
    // 任务 4.4：后台任务入口（原生 JobListAction 用 IconLayersOutlineRegular，Layers 语义对齐）
    val Jobs = Icons.Outlined.Layers
    // 任务 4.5：定时任务入口（原生 ScheduleCatalogAction 时钟图标语义）
    val ScheduleClock = Icons.Outlined.AccessTime
    // A2.1 模型重试卡（原生 RetryNodeView 循环箭头语义；Retry 曾借 PlayArrow，本次正名）
    val RetryLoop = Icons.Outlined.Refresh
    // A2.3 子智能体目录卡（树形/分支语义与 Fork 同源，AccountTree）
    val Subagents = Icons.Outlined.AccountTree
}

/** 规范 §3 常用尺寸：行内控件 14dp / 标题钮 16dp / 发送 16dp。 */
object IconSize {
    val inline = 14.dp
    val title = 16.dp
    val send = 16.dp
}

/**
 * 统一图标入口：`DshIcon(DshIcons.Search, …)`。tint 必传（DshColors 语义色），
 * size 默认 14dp（行内控件），带 Modifier 透传。
 */
@Composable
fun DshIcon(
    icon: ImageVector,
    contentDescription: String?,
    tint: Color,
    size: Dp = IconSize.inline,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size),
    )
}
