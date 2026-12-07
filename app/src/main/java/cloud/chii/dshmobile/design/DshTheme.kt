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
 * DSH 语义色板（修改计划-v2 §6.2 Token 表，A 方案：保留 DSH 信息结构，换 DeepSeek 视觉语言）。
 * 旧字段名全部保留（向后兼容），新增字段（brand/brandPressed/surface/surfaceElevated/
 * textPrimary/Secondary/Tertiary/codeBg/danger）补默认映射。
 * 色值来源：Brandfetch #4D6BFE 与 DeepSeek 公开品牌规范（聊天界面 #3964FE）；暗色待实机校对。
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
    // ---- §6.2 新增字段（带默认映射，旧构造调用不受影响）----
    val brand: Color = Color(0xFF4D6BFE),
    val brandPressed: Color = Color(0xFF3964FE),
    val surface: Color = Color(0xFFF7F8FA),
    val surfaceElevated: Color = Color(0xFFFFFFFF),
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
        /** 浅色：§6.2 Light 列 */
        val Light = DshColors(
            bgBase = Color(0xFFFFFFFF), bgLayer = Color(0xFFF7F8FA),
            labelPrimary = Color(0xFF212327), labelSecondary = Color(0xFF6B7280),
            labelTertiary = Color(0xFF9CA3AF), caption = Color(0xFF9CA3AF),
            brandPrimary = Color(0xFF4D6BFE), onBrandPrimary = Color(0xFFFFFFFF),
            accent = Color(0xFF4D6BFE), link = Color(0xFF4D6BFE),
            border = Color(0xFFE5E7EB), borderStrong = Color(0xFFD1D5DB),
            userBubble = Color(0xFFEEF3FF), codeBlockBg = Color(0xFFF6F7F9),
            inlineCodeBg = Color(0xFFF6F7F9), inputMajor = Color(0xFFFFFFFF),
            sidebarFill = Color(0xFFF7F8FA), sidebarActive = Color(0xFFE8EDFD),
            menuSurface = Color(0xF2FFFFFF),
            error = Color(0xFFEF4444), success = Color(0xFF10B981),
            warn = Color(0xFFF59E0B), done = Color(0xFF7C3AED), hover = Color(0x0A212327),
            brand = Color(0xFF4D6BFE), brandPressed = Color(0xFF3964FE),
            surface = Color(0xFFF7F8FA), surfaceElevated = Color(0xFFFFFFFF),
            codeBg = Color(0xFFF6F7F9),
            deepDiving = Color(0xFF345EBA), deepDivingShimmer = Color(0xFF243D80), // 原生亮色 rgb(52,94,186) / rgb(36,61,128)
            labelShimmer = Color(0x4D000000),
        )
        /** 深色：§6.2 Dark 列（danger/success/warn 同色提亮） */
        val Dark = DshColors(
            bgBase = Color(0xFF0F1115), bgLayer = Color(0xFF17191E),
            labelPrimary = Color(0xFFECEDEE), labelSecondary = Color(0xFF9CA3AF),
            labelTertiary = Color(0xFF6B7280), caption = Color(0xFF6B7280),
            brandPrimary = Color(0xFF6799FE), onBrandPrimary = Color(0xFF10131B),
            accent = Color(0xFF6799FE), link = Color(0xFF6799FE),
            border = Color(0xFF2A2D34), borderStrong = Color(0xFF3D414A),
            userBubble = Color(0xFF1C2438), codeBlockBg = Color(0xFF14161A),
            inlineCodeBg = Color(0xFF14161A), inputMajor = Color(0xFF1E2128),
            sidebarFill = Color(0xFF17191E), sidebarActive = Color(0xFF24304E),
            menuSurface = Color(0xF21E2128),
            error = Color(0xFFF87171), success = Color(0xFF34D399),
            warn = Color(0xFFFBBF24), done = Color(0xFFA78BFA), hover = Color(0x14FFFFFF),
            brand = Color(0xFF6799FE), brandPressed = Color(0xFF7FA8FF),
            surface = Color(0xFF17191E), surfaceElevated = Color(0xFF1E2128),
            codeBg = Color(0xFF14161A),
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
