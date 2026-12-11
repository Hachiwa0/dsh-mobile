package cloud.chii.dshmobile.design

import android.content.res.Configuration
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration

/**
 * U10 自适应布局：两栏分界的**唯一判定点**（方案 §U10 目标 1：不许手写宽度阈值散落各屏）。
 * 全仓库的两栏宽度分档只允许出现在本文件。
 *
 * 【两栏判定】分界只用官方 `WindowWidthSizeClass` 三档（material3-window-size-class），
 * 只在 **Expanded** 进入两栏，理由：
 *  - M3 canonical list-detail 布局规范（developer.android.com/develop/ui/compose/layouts/adaptive）
 *    要求 list-detail 双栏在 window width = Expanded（≥840dp）才启用；Medium 档官方建议是
 *    单栏 + 可选常驻导航条——本屏是会话主体，Medium（手机横屏 / 平板分屏半宽）下再放
 *    360dp 常驻栏会把消息流压进可读宽以下；
 *  - 折叠屏"展开态"（unfold，含 8" 平板）窗口宽度几乎都 ≥840dp 落在 Expanded；合起态
 *    （folded，约 5.8–6.7" 内外屏）落在 Compact，自然回到现状单栏 + Modal 抽屉。
 *
 * 【分档值】本文件的 MEDIUM/EXPANDED 两个常量是 M3 官方分档的规范值（Compact <600dp、
 * Medium ≥600dp、Expanded ≥840dp）。material3-window-size-class 1.4.0 把逐宽分档 API
 * （`calculateWindowSizeClass(activity)`）设计成必须拿 Activity；MainActivity.kt 是本任务
 * 禁改文件，因此从 `LocalConfiguration.screenWidthDp` 派生宽度档——edge-to-edge 已启用
 * （MainActivity），screenWidthDp 即完整窗口 dp，与官方计算同口径；折叠/旋转时
 * configuration 更新，remember(configuration) 自动重算，两栏判定随之切换。
 * 阈值集中本文件 = "只用 WindowSizeClass 分档" 的落地方式，UI 层零 dp 阈值。
 */
private const val MEDIUM_BREAKPOINT_DP = 600f // M3 官方：Medium 下限
private const val EXPANDED_BREAKPOINT_DP = 840f // M3 官方：Expanded 下限（list-detail 起点）

/** 宽度 dp → 官方三档（与 material3-window-size-class 同分档口径；集中此处，别处禁写）。 */
fun windowWidthSizeClassOf(widthDp: Float): WindowWidthSizeClass = when {
    widthDp < MEDIUM_BREAKPOINT_DP -> WindowWidthSizeClass.Compact
    widthDp < EXPANDED_BREAKPOINT_DP -> WindowWidthSizeClass.Medium
    else -> WindowWidthSizeClass.Expanded
}

@Composable
fun rememberWindowWidthSizeClass(): WindowWidthSizeClass {
    val configuration: Configuration = LocalConfiguration.current
    return remember(configuration) {
        windowWidthSizeClassOf(configuration.screenWidthDp.toFloat())
    }
}

/**
 * 纯函数判定（可单测，无 Compose 依赖）：宽度档 → 是否进两栏。
 * ChatScreen 与 TwoPaneChatLayout 都以它为准。
 */
fun isTwoPaneWidth(widthClass: WindowWidthSizeClass): Boolean =
    widthClass == WindowWidthSizeClass.Expanded
