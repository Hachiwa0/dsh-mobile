package cloud.chii.dshmobile.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * DSH 语义色板（UI原生度拉满方案-20261211 U1：以
 * PKGS/dsh-client-ui-theme/src/styles/design-platform.css 为唯一来源全量重抄，
 * 每行注释标注原生 token 名；亮色块 :177-322，暗色块（body[data-ds-dark-theme]）:325 起）。
 * 色值规则：主操作色 = --dsw-alias-brand-primary（近黑/近白），蓝色 = --dsw-static-deepseek-*
 * 只作 accent/link/info 语义。不做动态取色（方案 §0 显式决策）。
 * 旧字段名全部保留（向后兼容）。
 */
data class DshColors(
    val bgBase: Color,
    val bgLayer: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val caption: Color,
    val brandPrimary: Color,
    val onBrandPrimary: Color,
    val accent: Color,
    val link: Color,
    val border: Color,
    val borderStrong: Color,
    val userBubble: Color,
    val codeBlockBg: Color,
    val inlineCodeBg: Color,
    val inputMajor: Color,
    val sidebarFill: Color,
    val sidebarActive: Color,
    val menuSurface: Color,
    val error: Color,
    val success: Color,
    val warn: Color,
    val done: Color,
    val hover: Color,
    // ---- 描边四档（--dsw-alias-border-l1/l2/l3/l4，亮 rgba(0,0,0,.04/.1/.12/.16)，
    //      暗 rgba(255,255,255,.06/.12/.16/.2)）；层次靠描边表达（U1 目标 3）----
    val borderL1: Color = border,
    val borderL2: Color = border,
    val borderL3: Color = borderStrong,
    val borderL4: Color = borderStrong,
    // ---- §6.2 新增字段 ----
    val brand: Color = accent,
    val brandPressed: Color = accent,
    val surface: Color = bgLayer,
    val surfaceElevated: Color = bgLayer,
    val textPrimary: Color = labelPrimary,
    val textSecondary: Color = labelSecondary,
    val textTertiary: Color = labelTertiary,
    val codeBg: Color = inlineCodeBg,
    val danger: Color = error,
    // ---- 深潜蓝（对标原生 --dsw-alias-label-deep-diving / -shimmer，design-platform.css
    //      :251-252 亮色 / :403-404 暗色）：「深度求索中」运行状态行文本与 shimmer 高亮 ----
    val deepDiving: Color = Color(0xFF345EBA),
    val deepDivingShimmer: Color = Color(0xFF243D80),
    // ---- 中性 shimmer 高亮（对标 --dsw-alias-label-shimmer：亮 rgb(0,0,0) 30% /
    //      暗 rgb(255,255,255) 45%）：活动步骤标题扫光用 ----
    val labelShimmer: Color = Color(0x4D000000),
) {
    companion object {
        /** 浅色：原生亮色 alias 块（design-platform.css :177 起） */
        val Light = DshColors(
            // bg-base / bg-layer-1 = --dsw-static-neutral-bluish-00（四层全白，层次靠描边）
            bgBase = Color(0xFFFFFFFF), bgLayer = Color(0xFFFFFFFF),
            // label-primary/secondary/tertiary/caption = bluish-1000/700/600/400
            labelPrimary = Color(0xFF0F1115), labelSecondary = Color(0xFF61666B),
            labelTertiary = Color(0xFF81858C), caption = Color(0xFFADB2B8),
            // brand-primary = bluish-1000；on-brand = label-on-color = bluish-00
            brandPrimary = Color(0xFF0F1115), onBrandPrimary = Color(0xFFFFFFFF),
            // 蓝 = --dsw-static-deepseek-500（accent/link/info 语义，不再作主操作色）
            accent = Color(0xFF4176E6), link = Color(0xFF4176E6),
            // border-l2 / border-l4
            border = Color(0x1A000000), borderStrong = Color(0x29000000),
            // specific-bubble = deepseek-50；markdown-code-block = bluish-50；inline-code = neutral-50
            userBubble = Color(0xFFEDF3FE), codeBlockBg = Color(0xFFF9FAFB),
            inlineCodeBg = Color(0xFFFAFAFA), inputMajor = Color(0xFFFFFFFF),
            // specific-sidebar-fill = bluish-50；sidebar-nav-item-active = bluish-100
            sidebarFill = Color(0xFFF9FAFB), sidebarActive = Color(0xFFEBEEF2),
            // menu-group-header-fill = rgba(248,249,250,.94)
            menuSurface = Color(0xF0F8F9FA),
            // state-error-primary = red-600；state-success-primary = green-500
            error = Color(0xFFEC1313), success = Color(0xFF22C55E),
            // 原生无 warning/plan-done 通用 token；done 对标 hovercard-state-done = violet-400
            warn = Color(0xFFF59E0B), done = Color(0xFFA78BFA),
            // interactive-bg-hover = rgba(38,49,72,.06)
            hover = Color(0x0F263148),
            brand = Color(0xFF4176E6), brandPressed = Color(0xFF4868B2), // deepseek-500 / deepseek-600
            borderL1 = Color(0x0A000000), borderL3 = Color(0x1F000000),
            surface = Color(0xFFFFFFFF), surfaceElevated = Color(0xFFFFFFFF), // bg-layer-2/3
            codeBg = Color(0xFFFAFAFA),
            deepDiving = Color(0xFF345EBA), deepDivingShimmer = Color(0xFF243D80), // 原生亮色 rgb(52,94,186) / rgb(36,61,128)
            labelShimmer = Color(0x4D000000),
        )
        /** 深色：原生暗色 alias 块（body[data-ds-dark-theme]，design-platform.css :325 起） */
        val Dark = DshColors(
            // bg-base = bluish-950；bg-layer-1/2/3 = bluish-875/850/800
            bgBase = Color(0xFF151517), bgLayer = Color(0xFF232324),
            // label-primary/secondary/tertiary/caption = bluish-50/300/400/600
            labelPrimary = Color(0xFFF9FAFB), labelSecondary = Color(0xFFCFD3D6),
            labelTertiary = Color(0xFFADB2B8), caption = Color(0xFF81858C),
            // brand-primary = bluish-50；on-brand = bluish-1000
            brandPrimary = Color(0xFFF9FAFB), onBrandPrimary = Color(0xFF0F1115),
            // 蓝 = deepseek-400（暗色 accent/link 语义）
            accent = Color(0xFF7AAAFF), link = Color(0xFF7AAAFF),
            // border-l2 / border-l4（暗色白描边）
            border = Color(0x1FFFFFFF), borderStrong = Color(0x33FFFFFF),
            // specific-bubble = bluish-850；markdown-code-block = bluish-900；inline-code = neutral-800
            userBubble = Color(0xFF2C2C2E), codeBlockBg = Color(0xFF1B1B1C),
            inlineCodeBg = Color(0xFF292929), inputMajor = Color(0xFF2C2C2E),
            // specific-sidebar-fill = bluish-900；sidebar-nav-item-active = bluish-750
            sidebarFill = Color(0xFF1B1B1C), sidebarActive = Color(0xFF43454A),
            // menu-group-header-fill = rgba(48,49,54,.94)
            menuSurface = Color(0xF0303136),
            // state-error-primary = red-400；state-success-primary = green-500
            error = Color(0xFFF25A5A), success = Color(0xFF22C55E),
            warn = Color(0xFFFBBF24), done = Color(0xFFA78BFA), // hovercard-state-done = violet-400
            // interactive-bg-hover = rgba(255,255,255,.08)
            hover = Color(0x14FFFFFF),
            brand = Color(0xFF7AAAFF), brandPressed = Color(0xFF4176E6), // deepseek-400 / deepseek-500
            borderL1 = Color(0x0FFFFFFF), borderL3 = Color(0x29FFFFFF),
            surface = Color(0xFF2C2C2E), surfaceElevated = Color(0xFF353638), // bg-layer-2/3
            codeBg = Color(0xFF292929),
            deepDiving = Color(0xFF7A9ADE), deepDivingShimmer = Color(0xFF8ABCFF), // 原生暗色 rgb(125,154,222) / rgb(138,188,254)
            labelShimmer = Color(0x73FFFFFF),
        )
    }
}

/**
 * 圆角阶梯（§6.2）：气泡 18 / 卡片 16 / composer 24 / 弹层 28 / 胶囊 999。
 * 旧阶梯 xs/sm/md/lg/xl/panel 保留兼容。
 */
object DshRadius {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val panel = 28.dp
    // §6.2 新阶梯
    val bubble = 18.dp
    val card = 16.dp
    val composer = 24.dp
    val sheet = 28.dp
    val pill = 999.dp
}

/** 旧动效时长（遗留，勿新增使用；统一走 design/Motion.kt 的 Motion，§7.1） */
object DshMotion {
    const val fast = 100
    const val normal = 200
    const val slow = 300
}

val LocalDshColors = staticCompositionLocalOf { DshColors.Light }

/** 字阶（§6.2）：正文 16/26 · 标题 17/24 Semibold · 辅助 13/20 · 说明 12/18；代码见 [DshCodeStyle] 13/20 Mono */
val DshTypography = Typography(
    bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 16.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 13.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontSize = 12.sp, lineHeight = 18.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.Default, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
)

/** 代码样式（§6.2）：13/20 Mono；代码块渲染处按需 .copy() 叠加 */
val DshCodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp)

val DshShapes = Shapes(
    extraSmall = RoundedCornerShape(DshRadius.xs),
    small = RoundedCornerShape(DshRadius.sm),
    medium = RoundedCornerShape(DshRadius.md),
    large = RoundedCornerShape(DshRadius.lg),
    extraLarge = RoundedCornerShape(DshRadius.xl),
)

private fun DshColors.toScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = brandPrimary, onPrimary = onBrandPrimary,
        tertiary = accent,
        background = bgBase, onBackground = labelPrimary,
        surface = bgBase, onSurface = labelPrimary,
        surfaceVariant = sidebarActive, onSurfaceVariant = labelSecondary,
        surfaceContainer = sidebarFill,
        primaryContainer = userBubble, onPrimaryContainer = labelPrimary,
        secondaryContainer = codeBlockBg, onSecondaryContainer = labelPrimary,
        error = error,
        outline = borderStrong, outlineVariant = border,
    )
}

@Composable
fun DshTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) DshColors.Dark else DshColors.Light
    CompositionLocalProvider(LocalDshColors provides colors) {
        MaterialTheme(
            colorScheme = colors.toScheme(darkTheme),
            typography = DshTypography,
            shapes = DshShapes,
            content = content,
        )
    }
}

/** 用法：`DshTheme.colors.labelPrimary` */
object DshTheme {
    val colors: DshColors
        @Composable get() = LocalDshColors.current
}
