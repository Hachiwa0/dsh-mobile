package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cloud.chii.dshmobile.feature.glm.GlmQuotaView
import cloud.chii.dshmobile.feature.glm.fmtPct
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.Motion
import cloud.chii.dshmobile.domain.ContextBreakdownView
import cloud.chii.dshmobile.domain.SessionStatsView
import cloud.chii.dshmobile.model.Usage
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Composer 统计胶囊坞 —— 完整对标原生 dsh-client-ui-chat/src/client/chat/StatsPills.tsx
 * （Detailed 模式；Compact 模式移动端不做）+ 第三枚 GLM 额度胶囊（移动端特有）：
 *
 *  - 活动胶囊（IconGauge → Icons.Outlined.Speed）：「N 轮 M 步 · X.X tok/s」
 *    （locale stats.counts = '{turns} 轮 {steps} 步'；速度为近似口径：decodeTokens=每步
 *    usage.outputTokens 之和、decodeMs≈llmMs，事件流无 delta 时间戳）。弹窗「会话统计」
 *    （stats.dialog.title）：模型用时 / 工具调用用时 / 输出速度（TPS），行为 0 不渲染
 *    （TTFT 因 reducer 恒 0 自然隐藏；「N 轮 M 步」也作为弹窗标题右侧值，stats.counts）。
 *  - 用量胶囊（IconDatabase → Icons.Outlined.Storage）：「12.2K tok · 缓存命中 87%」
 *    （message.turnUsage.count='{count} tok'；stats.cacheHit='缓存命中 {percent}%'）。
 *    弹窗「Token 用量」（stats.dialog.usageTitle）：标题右侧精确总数（千分位分组，
 *    number.groupSeparator=','），行：缓存命中 / 未缓存输入 / 缓存读取 / 缓存写入（0 隐藏）/
 *    输出，均为精确计数。无计费（billedInput==0 且 output==0）整胶囊不渲染（StatsPills 同款门控）。
 *  - GLM 胶囊（Icons.Outlined.Bolt）：「GLM 剩 62%」（=100−5h 窗口已用%，取整）或无窗口时
 *    「积分 1,234」；弹窗「GLM 额度」：5 小时窗口已用/剩余/重置倒计时/积分剩余（含已用%）。
 *    加载中显示小 spinner；失败（glm==null）显示「GLM —」点按重试。
 *
 * 文案逐字对齐 locale.ts（zh 列）；formatDuration/formatTokensPerSecond/formatCacheHitPercent
 * 逐行移植自 StatsPills.tsx:91 / message-chrome.ts:71 / token-format.ts。两枚对标胶囊与 GLM
 * 胶囊各自独立开合；弹窗为锚定胶囊的小面板（Popup BottomStart），点外部/返回关闭。
 * 纯参数 composable：usage/stats/glm 流与 key 管理由主代理 VM 装配，本文件不接 VM。
 */
@Composable
fun StatsDock(
    usage: Usage?,                 // 会话累计 token usage
    contextUsed: Long?, contextWindow: Long?,
    stats: SessionStatsView?,      // null 隐藏活动胶囊
    breakdown: ContextBreakdownView?, // 上下文三段构成（由 ContextMeter 消费；本参数保留于集成契约）
    glm: GlmQuotaView?,            // null 隐藏 GLM 胶囊
    glmLoading: Boolean,
    onRefreshGlm: () -> Unit,
    // T5.1（D-GLM）：GLM 额度为实验功能，默认关闭 → 主界面不出现 GLM 入口
    glmEnabled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ActivityPill(stats)
        UsagePillView(usage)
        if (glmEnabled) GlmPillView(glm, glmLoading, onRefreshGlm)
    }
}

// ==================== 活动胶囊（ActivityPill，StatsPills.tsx:251） ====================

@Composable
private fun ActivityPill(stats: SessionStatsView?) {
    if (stats == null || stats.steps <= 0) return
    val counts = "${stats.turns} 轮 ${stats.steps} 步"
    // 近似速度：decodeTokens / (llmMs/1000)（decodeMs≈llmMs；decodeMs<=0 时不显示速度，StatsPills 同款）
    val speed = if (stats.llmMs > 0 && stats.decodeTokens > 0) {
        "${formatTokensPerSecond(stats.decodeTokens * 1000.0 / stats.llmMs)} tok/s"
    } else null
    val rows = buildList {
        if (stats.llmMs > 0) add("模型用时" to formatDuration(stats.llmMs))
        if (stats.toolMs > 0) add("工具调用用时" to formatDuration(stats.toolMs))
        if (speed != null) add("输出速度（TPS）" to speed)
    }
    // 无一行可显示时维持纯读数（StatsPills.tsx:262：不打开放空弹窗）
    val panel: (@Composable () -> Unit)? = if (rows.isEmpty()) null else {
        {
            DockPanel {
                PanelTitle(Icons.Outlined.Speed, "会话统计", counts)
                rows.forEach { DataRow(it.first, it.second) }
            }
        }
    }
    DockPill(
        icon = Icons.Outlined.Speed,
        text = listOfNotNull(counts, speed).joinToString(" · "),
        panel = panel,
    )
}

// ==================== 用量胶囊（UsagePill，StatsPills.tsx:297） ====================

@Composable
private fun UsagePillView(usage: Usage?) {
    if (usage == null) return
    val billed = billedInput(usage)
    // 门控同 StatsPills.tsx:302：所有步骤都没产生计费（如请求全失败）→ 无用量胶囊
    if (billed == 0L && usage.output == 0L) return
    val total = billed + usage.output
    val hit = formatCacheHitPercent(usage.cacheRead, billed)
    val label = buildString {
        append(formatTokens(total)); append(" tok")
        if (hit != null) append(" · 缓存命中 ").append(hit).append('%')
    }
    val rows = buildList {
        if (hit != null) add("缓存命中" to "$hit%")
        add("未缓存输入" to formatExactTokens(usage.uncachedInput))
        add("缓存读取" to formatExactTokens(usage.cacheRead))
        if (usage.cacheWrite != 0L) add("缓存写入" to formatExactTokens(usage.cacheWrite))
        add("输出" to formatExactTokens(usage.output))
    }
    DockPill(
        icon = Icons.Outlined.Storage,
        text = label,
    ) {
        DockPanel {
            PanelTitle(Icons.Outlined.Storage, "Token 用量", formatExactTokens(total))
            rows.forEach { DataRow(it.first, it.second) }
        }
    }
}

// ==================== GLM 额度胶囊（移动端特有，非原生对标面） ====================

@Composable
private fun GlmPillView(glm: GlmQuotaView?, glmLoading: Boolean, onRefreshGlm: () -> Unit) {
    if (glmLoading) {
        StatPill(
            icon = Icons.Outlined.Bolt,
            text = "GLM",
            onClick = null,
            leading = {
                CircularProgressIndicator(
                    modifier = Modifier.size(11.dp),
                    strokeWidth = 1.5.dp,
                    color = DshTheme.colors.labelSecondary,
                )
            },
        )
        return
    }
    // 审查修复 D-m1：任一字段有值即显示（旧判定漏 winRemainingText/level → 误显「GLM —」）
    if (glm == null || (glm.winUsedPct == null && glm.winRemainingText == null && glm.creditRemainingText == null)) {
        StatPill(icon = Icons.Outlined.Bolt, text = "GLM —", onClick = onRefreshGlm) // 失败/无 key → 点按重试
        return
    }
    val text = when {
        glm.winUsedPct != null -> "GLM 剩 ${glmRemainingPct(glm.winUsedPct)}%"
        glm.creditRemainingText != null -> "积分 ${glm.creditRemainingText}"
        else -> "GLM ${glm.level ?: ""}".trim()
    }
    DockPill(
        icon = Icons.Outlined.Bolt,
        text = text,
    ) {
        DockPanel {
            PanelTitle(Icons.Outlined.Bolt, "GLM 额度", glm.level)
            buildList {
                if (glm.winUsedPct != null || glm.winResetAt != null) {
                    glm.winUsedPct?.let { add("5小时窗口 已用" to "${fmtPct(it)}%") }
                    glm.winRemainingText?.let { add("剩余" to it) }
                    // 审查修复 D-m2：面板打开瞬间以当前时刻重算（UI 壁钟允许；不随重组跳变）
                    glm.winResetAt?.let { add("重置" to resetCountdown(it, System.currentTimeMillis())) }
                }
                glm.creditRemainingText?.let { remaining ->
                    val used = glm.creditUsedPct?.let { "（已用 ${fmtPct(it)}%）" } ?: ""
                    add("积分剩余" to remaining + used)
                }
            }.forEach { DataRow(it.first, it.second) }
        }
    }
}

/** 胶囊读数：100 − 窗口已用%，取整并夹在 0..100。 */
private fun glmRemainingPct(winUsedPct: Double): Int =
    (100.0 - winUsedPct).roundToInt().coerceIn(0, 100)

/** 重置倒计时（相对 fetchedAtMs；分钟向上取整，过期显示「已重置」）。 */
private fun resetCountdown(resetAt: Long, nowMs: Long): String {
    val deltaMs = resetAt - nowMs
    if (deltaMs <= 0) return "已重置"
    val minutes = Math.ceil(deltaMs / 60000.0).toLong()
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "${h}小时${m}分后" else "${m}分钟后"
}

// ==================== 格式器（逐行移植 token-format.ts / message-chrome.ts / StatsPills.tsx） ====================

/** 会话累计 prompt 侧三桶之和（对标 StatsPills.tsx billedInputTokens:118）。 */
private fun billedInput(u: Usage): Long = u.uncachedInput + u.cacheRead + u.cacheWrite

/**
 * 紧凑时长（对标 StatsPills.tsx formatDuration:91 + locale duration.compactSeconds/compactMinutes）：
 * <60s → 「45.2秒」（一位小数，整数不带 .0，同 JS 数字模板）；否则「2分42秒」（整秒四舍五入）。
 */
private fun formatDuration(ms: Long): String {
    val s = ms / 1_000.0
    if (s < 60) {
        val tenths = Math.round(s * 10)
        return if (tenths % 10 == 0L) "${tenths / 10}秒" else "${tenths / 10}.${tenths % 10}秒"
    }
    val whole = Math.round(s)
    return "${whole / 60}分${whole % 60}秒"
}

/**
 * 解码吞吐读数（对标 message-chrome.ts formatTokensPerSecond:71）：
 * ≥10 取整，<10 保留一位小数（进位后 ≥10 同样整数展示）。
 */
private fun formatTokensPerSecond(tps: Double): String {
    val clamped = tps.coerceAtLeast(0.0)
    val v = Math.round(clamped * 10) / 10.0
    return if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
}

/**
 * 精确整数计数 + 千分位分组（对标 token-format.ts formatExactTokens:23，
 * number.groupSeparator=','），不四舍五入。
 */
private fun formatExactTokens(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val sb = StringBuilder()
    val head = digits.length % 3
    if (head > 0) sb.append(digits, 0, head)
    var i = head
    while (i < digits.length) {
        if (sb.isNotEmpty()) sb.append(',')
        sb.append(digits, i, i + 3)
        i += 3
    }
    return sb.toString()
}

/**
 * 缓存命中展示百分比（对标 token-format.ts formatCacheHitPercent:67，整数精度起步）：
 * 部分命中永不四舍五入到 100 —— ≥99.95 时按需升位（99.9 / 99.95 / 99.96…），满命中返回 "100"，
 * 无 prompt 输入返回 null。
 */
private fun formatCacheHitPercent(cacheRead: Long, prompt: Long): String? {
    if (prompt <= 0) return null
    val missed = (prompt - cacheRead).coerceAtLeast(0) // 防御：异常计数不进入死循环
    if (missed == 0L) return "100"
    val units = roundedPercentUnits(cacheRead, prompt, decimalPlaces = 0)
    if (units < 100L) return units.toString()
    // ≥99.95：计算仍能区分未命中的最小小数位（token-format.ts:80-97 原样移植）
    var distinguishingPlaces = 1
    var scaledDoubleGap = missed * 200
    val denominatorTens = prompt / 10
    while (scaledDoubleGap <= denominatorTens) {
        scaledDoubleGap *= 10
        distinguishingPlaces += 1
    }
    val denominatorOnes = prompt % 10
    var roundedLoss = 5
    for (loss in 1..4) {
        val factor = loss * 2 + 1
        val threshold = factor * denominatorTens + factor * denominatorOnes / 10
        if (scaledDoubleGap <= threshold) {
            roundedLoss = loss
            break
        }
    }
    return "99." + "9".repeat(distinguishingPlaces - 1) + (10 - roundedLoss)
}

/**
 * 整数百分比单位的正向舍入（正 tie 向上），纯整数二分（token-format.ts roundedPercentUnits:33）。
 */
private fun roundedPercentUnits(cacheRead: Long, denominator: Long, decimalPlaces: Int): Long {
    val unitsPerPercent = if (decimalPlaces == 0) 1L else 10L
    val scale = unitsPerPercent * 100
    val doubledScale = scale * 2
    val quotient = denominator / doubledScale
    val remainder = denominator % doubledScale
    var lower = 0L
    var upper = scale
    while (lower < upper) {
        val candidate = (lower + upper + 1) / 2
        val factor = candidate * 2 - 1
        val threshold = factor * quotient + (factor * remainder + doubledScale - 1) / doubledScale
        if (cacheRead >= threshold) lower = candidate else upper = candidate - 1
    }
    return lower
}

// ==================== 胶囊与面板骨架 ====================

/** 单枚胶囊：透明底 + 0.5 border + labelSmall + 12dp 图标；文字变化滚动切换（§7.2 #11）。 */
@Composable
private fun StatPill(
    icon: ImageVector,
    text: String,
    onClick: (() -> Unit)?,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = DshTheme.colors
    val shape = RoundedCornerShape(DshRadius.pill)
    Box(
        modifier = Modifier.then(
            if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
        ),
    ) {
        Surface(
            shape = shape,
            color = Color.Transparent,
            border = BorderStroke(0.5.dp, c.border),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (leading != null) leading() else Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = c.labelSecondary,
                )
                AnimatedContent(
                    targetState = text,
                    transitionSpec = {
                        (
                            fadeIn(tween(Motion.counter, easing = Motion.standard)) +
                                slideInVertically(tween(Motion.counter, easing = Motion.standard)) { it / 2 }
                            ) togetherWith (
                            fadeOut(tween(Motion.counter, easing = Motion.standard)) +
                                slideOutVertically(tween(Motion.counter, easing = Motion.standard)) { -it / 2 }
                            )
                    },
                    label = "statPillCounter",
                ) { t ->
                    Text(t, style = MaterialTheme.typography.labelSmall, color = c.labelSecondary, maxLines = 1)
                }
            }
        }
    }
}

/**
 * 带独立开合弹窗的胶囊（对标 StatsPills.tsx DialogPill:201：每枚胶囊自持 open 态，
 * 点外部/返回关闭）。[panel] 为 null 时退化为纯读数（可带 [onClick] 供 GLM 重试）。
 */
@Composable
private fun DockPill(
    icon: ImageVector,
    text: String,
    onClick: (() -> Unit)? = null,
    panel: (@Composable () -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val click: (() -> Unit)? = panel?.let { { open = !open } } ?: onClick
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Box {
        StatPill(icon = icon, text = text, onClick = click)
        if (open && panel != null) {
            Popup(
                alignment = Alignment.BottomStart,
                offset = IntOffset(0, gap),
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                panel()
            }
        }
    }
}

/** 弹窗面板容器：bgLayer + 12dp 圆角 + 0.5 border（深浅色随 DshTheme 自动切换）。 */
@Composable
private fun DockPanel(content: @Composable ColumnScope.() -> Unit) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.bgLayer,
        border = BorderStroke(0.5.dp, c.border),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 236.dp, max = 330.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            content = content,
        )
    }
}

/** 弹窗标题行（对标 stat-dialog.module.css .title/.titleRule）：图标 + 标题 + 右侧 headline 值 + 0.5dp 分隔线。 */
@Composable
private fun PanelTitle(icon: ImageVector, title: String, value: String?) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = c.labelPrimary)
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = c.labelPrimary,
            maxLines = 1,
            modifier = Modifier.weight(1f, fill = false),
        )
        value?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium.num(),
                color = c.labelPrimary,
                maxLines = 1,
            )
        }
    }
    HorizontalDivider(
        thickness = 0.5.dp,
        color = c.border,
        modifier = Modifier.padding(top = 8.dp),
    )
    Spacer(Modifier.height(10.dp))
}

/** 弹窗数据行：label 左（labelSecondary）、值右（labelPrimary 等宽数字）。 */
@Composable
private fun DataRow(label: String, value: String) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.num(),
            color = c.labelPrimary,
            maxLines = 1,
        )
    }
}

/** 数值等宽样式：Monospace + tnum（等宽数字约束）。 */
private fun TextStyle.num(): TextStyle = copy(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
)
