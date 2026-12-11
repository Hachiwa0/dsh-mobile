package cloud.chii.dshmobile.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 字号 delta 机制（U6 / 原生 `--dsh-content-font-size` + `--dsh-content-font-delta` 的安卓对应物）。
 *
 * 模型：设置值（`UiPrefs.fontSize`，12–20，默认 14）− 14 = delta（−2..+6）。
 * 会话内容（消息正文、过程行、composer 输入、dock 胶囊、抽屉行）按【同一 delta】联动缩放：
 *  - 字号 sp + delta；
 *  - 行高按原生正文比例 14px/24px = 1.714 跟进（lineHeight + delta × 1.714）；
 *  - 控件最小高度随 delta 增长（`withDshFontDelta` 的 Dp 形式），
 *    避免「字大了行还挤/框还小」——那是只缩字号不缩行高的历史根源。
 *
 * 数据流复用既有 plumbing：`UiPrefs.fontSize` StateFlow 已由
 * `ui/components/Markdown.kt`（消息正文走 `LocalChatFontScale`）消费；本文件在其之外
 * 提供 `LocalDshFontDelta`，由 `ui/ChatScreen.kt` 在整个会话宿主层（含抽屉/composer/dock）
 * 统一 provide，消费方只读 local，不再各自 collect。
 */
object DshFontDelta {
    /** 基准字号（= `UiPrefs.FONT_DEFAULT`，保持数值常量以便 design 包零 store 依赖）。 */
    const val BASELINE = 14

    /** 原生正文行高比（14px / 24px，视觉审查报告 §2.3）。 */
    const val LINE_RATIO = 1.714f

    /** 由设置值算 delta（纯函数，供单测与 ChatScreen provide）。 */
    fun of(fontSizeSetting: Int): Int = fontSizeSetting - BASELINE

    /** 字号联动：基准 sp + delta（纯函数，供单测）。 */
    fun fontSp(baseSp: Int, delta: Int): Int = baseSp + delta

    /** 行高联动：基准行高 sp + delta × 1.714（纯函数，供单测）。 */
    fun lineSp(baseLineSp: Int, delta: Int): Int = baseLineSp + Math.round(delta * LINE_RATIO)
}

/** 当前字号 delta（设置值 − 14）；未 provide 时 0（默认字号，行为不变）。 */
val LocalDshFontDelta = compositionLocalOf { 0 }

/** TextStyle 联动：fontSize + delta，lineHeight + delta × 1.714（非 sp 单位保持不动）。 */
fun TextStyle.withDshFontDelta(delta: Int): TextStyle {
    if (delta == 0) return this
    if (fontSize.type != TextUnitType.Sp) return this
    return copy(
        fontSize = (fontSize.value + delta).sp,
        lineHeight = if (lineHeight.type == TextUnitType.Sp) {
            (lineHeight.value + delta * DshFontDelta.LINE_RATIO).sp
        } else {
            lineHeight
        },
    )
}

/** 控件最小高度联动：随 delta 增长（delta < 0 时缩，遵守设置值下调的紧凑诉求）。 */
fun Dp.withDshFontDelta(delta: Int): Dp = this + (delta * DshFontDelta.LINE_RATIO).dp

/** 便捷读取（@Composable）：typography 基础样式 → 按 delta 联动后的最终样式。 */
@Composable
fun dshContentStyle(base: TextStyle): TextStyle = base.withDshFontDelta(LocalDshFontDelta.current)
