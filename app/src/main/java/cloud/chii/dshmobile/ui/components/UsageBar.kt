package cloud.chii.dshmobile.ui.components

import java.util.Locale

/**
 * 仅存共享格式器（v0.7.0 审查修复 B4）：UsageBar/ContextPill 组件已由 StatsDock 取代并删除，
 * [formatTokens] 被 StatsDock/ContextMeter/ProcessRail/GlmClient 引用，保持原包路径可见。
 */

/**
 * 517 / 12.2K / 517K / 1.2M（对齐 Web 端 token-format.ts）。
 * 审查条目13：进位边界——≥999.95K 显示 1.0M（不再出现 1000K）、≥999.95M 显示 1.0B。
 */
fun formatTokens(value: Long): String {
    val v = value.toDouble()
    return when {
        value < 1_000 -> value.toString()
        v < 999_950 -> trim1(v / 1_000) + "K"
        v < 999_950_000 -> trim1(v / 1_000_000) + "M"
        else -> trim1(v / 1_000_000_000) + "B"
    }
}

/**
 * 保留 1 位小数并去掉尾随 .0（517.0 → "517"；999.9 保持 "999.9"）。
 * 审查条目13：不再对 ≥100 取整——Math.round(999.9) = 1000 会渲染出 "1000K"；
 * 999.5K–999.95K 区间改走小数展示，≥999.95K 才进位 1.0M。
 */
private fun trim1(x: Double): String =
    String.format(Locale.US, "%.1f", x).removeSuffix(".0")
