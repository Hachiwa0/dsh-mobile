package cloud.chii.dshmobile.ui.icons

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import cloud.chii.dshmobile.R

/**
 * 图标统一映射（U2：全部原生 ic_dsh_*，禁止 androidx.compose.material.icons）。
 * 逐文件替换散落引用时只允许从这里取图标；不引入第三方图标库。
 * 行内控件图标 14dp、标题/按钮图标 16dp（附：通用设计 token）。
 * 字段类型统一为 @DrawableRes Int（VectorDrawable 资源 id），使用时 painterResource + Icon tint 着色。
 */
object DshIcons {
    // ---- composer（§3 发送四态）----
    @DrawableRes val Add = R.drawable.ic_dsh_plus_outline // IconPlusOutlineRegular，"+"（14dp）
    @DrawableRes val Send = R.drawable.ic_dsh_composer_send // IconSendOutlineRegular，发送纸飞机（16dp）
    @DrawableRes val Retry = R.drawable.ic_dsh_play // IconPlayOutlineRegular，重试（continue 1.5×→24dp）
    // 停止：无图标 —— 自绘 10dp 圆角方（保留 Composer.StopVisual 实现，§3）；SubagentView 输入行用原生 stop

    // ---- 侧边栏（§7）----
    @DrawableRes val Search = R.drawable.ic_dsh_search // IconSearchOutlineRegular
    @DrawableRes val NewChat = R.drawable.ic_dsh_new_chat_outline // IconNewChatOutline
    @DrawableRes val Pin = R.drawable.ic_dsh_pin_outline // IconPin/Unpin 16px
    @DrawableRes val Archive = R.drawable.ic_dsh_archive_outline // IconArchiveClose
    @DrawableRes val Unarchive = R.drawable.ic_dsh_unarchive_outline // IconArchiveOpen/恢复

    // ---- dock（§6）：已迁至原生 SVG 转制的 VectorDrawable ----
    // 原生 StatsPills.tsx 用 IconDatabaseOutlineRegular（数据库圆柱）/ IconGaugeOutlineRegular（仪表盘）。
    // Material 图标集没有 database 圆柱，最近的 Storage 是硬盘方块，形状不对 —— 故不再在此映射，
    // 由 StatsDock 直接用 painterResource(R.drawable.ic_dsh_database / ic_dsh_gauge)。
    // 不要再往这里加回 Storage/Speed。

    // ---- 设置 / 功能入口（§1）----
    @DrawableRes val More = R.drawable.ic_dsh_ellipsis_outline // IconEllipsisOutline（横向三点）
    @DrawableRes val Settings = R.drawable.ic_dsh_settings_outline // IconSettingsOutline
    @DrawableRes val Crash = R.drawable.ic_dsh_warning_triangle_outline // IconWarningTriangleOutlineRegular（原 BugReport）
    @DrawableRes val Experiment = R.drawable.ic_dsh_enhance_outline // IconEnhanceOutlineRegular，GLM 实验功能（保留，原 Science）
    @DrawableRes val Close = R.drawable.ic_dsh_close_outline // IconCloseOutlineRegular
    @DrawableRes val Check = R.drawable.ic_dsh_check_outline // IconCheckOutlineRegular

    // ---- 消息动作栏（任务 3.8）----
    @DrawableRes val Copy = R.drawable.ic_dsh_copy_outline // IconCopyOutlineRegular，复制全文
    @DrawableRes val Like = R.drawable.ic_dsh_like_outline // IconLikeOutlineRegular，赞（feedback rating=positive）
    @DrawableRes val Dislike = R.drawable.ic_dsh_dislike_outline // IconDislikeOutlineRegular，踩（feedback rating=negative）
    @DrawableRes val Fork = R.drawable.ic_dsh_branch // IconBranchOutlineRegular，分支（session/fork）
    // 任务 4.7/4.4：交付文件（DeliverablesCardView 标题行，原生 FileTypeIcon 的文件语义近似）
    @DrawableRes val Deliverable = R.drawable.ic_dsh_deliver_doc // IconDeliverDocOutlineRegular
    // 任务 4.4：后台任务入口（原生 JobListAction 用 IconLayersOutlineRegular，Layers 语义对齐）
    @DrawableRes val Jobs = R.drawable.ic_dsh_layers_outline // IconLayersOutlineRegular
    // 任务 4.5：定时任务入口（原生 ScheduleCatalogAction 时钟图标语义）
    @DrawableRes val ScheduleClock = R.drawable.ic_dsh_clock // IconClockOutlineRegular
    // A2.1 模型重试卡（原生 RetryNodeView 循环箭头语义；Retry 曾借 PlayArrow，本次正名）
    @DrawableRes val RetryLoop = R.drawable.ic_dsh_refresh_outline // IconRefreshOutlineRegular
    // A2.3 子智能体目录卡（树形/分支语义与 Fork 同源）
    @DrawableRes val Subagents = R.drawable.ic_dsh_branch // IconBranchOutlineRegular

    // ---- 调用点直接引用的原生图标（U2 迁移新增）----
    @DrawableRes val Warning = R.drawable.ic_dsh_warning_triangle_outline // IconWarningTriangleOutlineRegular（原 WarningAmber/BugReport）
    @DrawableRes val Visibility = R.drawable.ic_dsh_eye_outline // IconEyeOutlineRegular
    @DrawableRes val VisibilityOff = R.drawable.ic_dsh_eye_off_outline // IconEyeOffOutlineRegular
    @DrawableRes val Back = R.drawable.ic_dsh_chevron_left_outline // IconChevronLeftOutlineRegular（原 ArrowBack）
    @DrawableRes val Stop = R.drawable.ic_dsh_composer_stop // IconStopFillRegular（原 Filled.Stop）
    @DrawableRes val ChevronDown = R.drawable.ic_dsh_chevron_down // IconChevronDownOutlineRegular（原 KeyboardArrowDown）
    @DrawableRes val ChevronRight = R.drawable.ic_dsh_chevron_right_outline // IconChevronRightOutlineRegular（原 KeyboardArrowRight）
    @DrawableRes val Terminal = R.drawable.ic_dsh_code // IconCodeOutlineRegular（映射表 ic_dsh_code_outline 实际导出名 ic_dsh_code.xml）
    @DrawableRes val Edit = R.drawable.ic_dsh_edit // IconEditOutlineRegular
    @DrawableRes val Doc = R.drawable.ic_dsh_deliver_doc // IconDeliverDocOutlineRegular（原 Description，文件语义）
    @DrawableRes val Globe = R.drawable.ic_dsh_globe // IconGlobeOutlineRegular（原 Public）
    @DrawableRes val Checklist = R.drawable.ic_dsh_checklist_outline // IconChecklistOutlineRegular
    @DrawableRes val Help = R.drawable.ic_dsh_question // IconQuestionOutlineRegular（原 HelpOutline）
    @DrawableRes val Plugin = R.drawable.ic_dsh_cordis_plugin_outline // IconCordisPluginOutlineRegular（原 Extension）
    @DrawableRes val Folder = R.drawable.ic_dsh_folder_open_outline // IconFolderOpenOutlineRegular
    @DrawableRes val Delete = R.drawable.ic_dsh_trash_outline // IconTrashOutlineRegular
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
    icon: Int,
    contentDescription: String?,
    tint: Color,
    size: Dp = IconSize.inline,
    modifier: Modifier = Modifier,
) {
    Icon(
        painter = painterResource(icon),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size),
    )
}
