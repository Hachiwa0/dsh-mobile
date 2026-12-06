package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.feature.glm.GlmQuotaView
import cloud.chii.dshmobile.feature.glm.fmtPct
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.ui.icons.DshIcons
import cloud.chii.dshmobile.domain.ContextBreakdownView
import cloud.chii.dshmobile.domain.SessionStatsView
import cloud.chii.dshmobile.model.Usage
import java.util.Locale

/**
 * Composer 下方 dock（规范 §6 / 原生 .uV2eYG_dock）：composer 卡片**下方**居中 Row
 * （gap 12dp、minHeight 22dp）= 活动 pill + 用量 pill（+ ContextMeter，由调用方并排传入）。
 *
 *  - 活动胶囊（IconGauge → Speed）：「{turns} 轮 {steps} 步 · X.X tok/s」；点开「会话统计」dialog。
 *  - 用量胶囊（IconDatabase → Storage）：「12.2K tok · 缓存命中 87%」；点开「Token 用量」dialog。
 *  - pill 视觉：无边框透明底、12sp labelTertiary、icon 14dp、水平 padding 8dp、gap 6dp、tabular-nums。
 *  - 规范 §6：去 DockPanel/PanelTitle 标题行 → 详情改为 AlertDialog；GLM 额度胶囊移出 dock
 *    （收进用量 dialog，见 [GlmDialogRows]，由 ChatScreen 的 UsageDetailDialog 装配）。
 *  - 纯参数 composable：usage/stats 流与 key 管理由 VM 装配，本文件不接 VM。
 */
@Composable
fun ComposerDock(
    usage: Usage?,                 // 会话累计 token usage
    contextUsed: Long?, contextWindow: Long?,
    stats: SessionStatsView?,      // null 隐藏活动胶囊
    breakdown: ContextBreakdownView?, // 上下文三段构成（由 ContextMeter 消费；本参数保留于集成契约）
    modifier: Modifier = Modifier,
    capsule: cloud.chii.dshmobile.store.UiPrefs.StatsCapsule = cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Full, // §1 设置：统计胶囊显示
) {
    if (capsule == cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Hidden) return // 设置页「隐藏」→ dock 整体不渲染
    val compact = capsule == cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Compact // 紧凑：只留 icon + 数字
    Row(
        modifier = modifier.heightIn(min = 22.dp), // §6 minHeight 22
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp), // §6 gap 12
    ) {
        ActivityPill(stats, compact)
        UsagePillView(usage, compact)
    }
}

// ==================== 活动胶囊（ActivityPill，StatsPills.tsx:251） ====================

@Composable
private fun ActivityPill(stats: SessionStatsView?, compact: Boolean = false) {
    if (stats == null || stats.steps <= 0) return
    val counts = "${stats.turns} 轮 ${stats.steps} 步"
    // 紧凑模式（§1）：只留 icon + 数字（轮/步合并计数）
    if (compact) {
        DockPill(icon = DshIcons.ActivityStats, text = "${stats.turns}/${stats.steps}")
        return
    }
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
    if (rows.isEmpty()) {
        DockPill(icon = DshIcons.ActivityStats, text = listOfNotNull(counts, speed).joinToString(" · "))
        return
    }
    DockPill(icon = DshIcons.ActivityStats, text = listOfNotNull(counts, speed).joinToString(" · "), title = "会话统计", titleValue = counts) {
        rows.forEach { DataRow(it.first, it.second) }
    }
}

// ==================== 用量胶囊（UsagePill，StatsPills.tsx:297） ====================

@Composable
private fun UsagePillView(usage: Usage?, compact: Boolean = false) {
    if (usage == null) return
    val billed = billedInput(usage)
    // 门控同 StatsPills.tsx:302：所有步骤都没产生计费（如请求全失败）→ 无用量胶囊
    if (billed == 0L && usage.output == 0L) return
    val total = billed + usage.output
    if (compact) { // 紧凑模式（§1）：只留 icon + 总量数字
        DockPill(icon = DshIcons.TokenUsage, text = formatTokens(total))
        return
    }
    val hit = formatCacheHitPercent(usage.cacheRead, billed)
    // C3：文案压缩（"缓存命中 87%" → "命中87%"），短屏防截断
    val label = buildString {
        append(formatTokens(total)); append(" tok")
        if (hit != null) append(" · 命中").append(hit).append('%')
    }
    val rows = buildList {
        if (hit != null) add("缓存命中" to "$hit%")
        add("未缓存输入" to formatExactTokens(usage.uncachedInput))
        add("缓存读取" to formatExactTokens(usage.cacheRead))
        if (usage.cacheWrite != 0L) add("缓存写入" to formatExactTokens(usage.cacheWrite))
        add("输出" to formatExactTokens(usage.output))
    }
    DockPill(icon = DshIcons.TokenUsage, text = label, title = "Token 用量", titleValue = formatExactTokens(total)) {
        rows.forEach { DataRow(it.first, it.second) }
    }
}

// ==================== GLM 额度（收进用量 dialog；dock 不再常驻 GLM 胶囊，规范 §6 ④） ====================

/**
 * GLM 额度明细行（由 ChatScreen 的 UsageDetailDialog 在 GLM 实验开关开启时拼到表尾）。
 * 行：5 小时窗口已用/剩余/重置倒计时/积分剩余（含已用%）。
 */
@Composable
fun GlmDialogRows(glm: GlmQuotaView?, glmLoading: Boolean, onRetry: () -> Unit) {
    if (glmLoading) {
        DataRow("GLM 额度", "加载中…")
        return
    }
    if (glm == null || (glm.winUsedPct == null && glm.winRemainingText == null && glm.creditRemainingText == null)) {
        DataRow("GLM 额度", "读取失败") // 重试入口由外层 dialog 的「重新读取」按钮承担（glmDialogFailed）
        return
    }
    // 分隔线由调用方（UsageDetailDialog）在 GLM 区块前插入
    DataRow("GLM 等级", glm.level ?: "—")
    if (glm.winUsedPct != null || glm.winResetAt != null) {
        glm.winUsedPct?.let { DataRow("5小时窗口 已用", "${fmtPct(it)}%") }
        glm.winRemainingText?.let { DataRow("剩余", it) }
        // 面板打开瞬间以当前时刻重算（UI 壁钟允许；不随重组跳变）
        glm.winResetAt?.let { DataRow("重置", resetCountdown(it, System.currentTimeMillis())) }
    }
    glm.creditRemainingText?.let { remaining ->
        val used = glm.creditUsedPct?.let { "（已用 ${fmtPct(it)}%）" } ?: ""
        DataRow("积分剩余", remaining + used)
    }
}

/** GLM 额度读取失败判定（调用方据此提供「重新读取」入口）。 */
fun glmDialogFailed(glm: GlmQuotaView?, glmLoading: Boolean): Boolean {
    if (glmLoading) return false
    return glm == null || (glm.winUsedPct == null && glm.winRemainingText == null && glm.creditRemainingText == null)
}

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

// ==================== 胶囊与 dialog 骨架 ====================

/**
 * 带详情 dialog 的胶囊（规范 §6：pill 点开 dialog）。[content] 为 null 时退化为纯读数。
 * dialog 形态：AlertDialog + bgLayer（标题行由 dialog 自带，替代原 DockPanel/PanelTitle）。
 */
@Composable
private fun DockPill(
    icon: ImageVector,
    text: String,
    title: String? = null,
    titleValue: String? = null,
    content: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? = null,
) {
    val c = DshTheme.colors
    var open by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .clickable(enabled = content != null) { open = true }
            .padding(horizontal = 8.dp), // §6 padding 水平 8
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = c.labelTertiary) // §6 icon 14
        Text(
            text,
            style = TextStyle(fontSize = 12.sp, color = c.labelTertiary).num(), // §6 12sp tabular-nums
            maxLines = 1,
            // C3：weight(1f, fill=false) 保护 + 省略号——短屏不再把行撑溢出
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
    if (open && content != null) {
        DockDialog(title = title, value = titleValue, onDismiss = { open = false }, content = content)
    }
}

/** 详情 AlertDialog（替代原 DockPanel/PanelTitle：dialog 自带标题行；title=null 时不渲染标题）。 */
@Composable
private fun DockDialog(
    title: String?,
    value: String?,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.bgLayer,
        title = if (title != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary, modifier = Modifier.weight(1f, fill = false))
                    value?.let {
                        Spacer(Modifier.size(8.dp))
                        Text(it, style = MaterialTheme.typography.labelMedium.num(), color = c.labelPrimary, maxLines = 1)
                    }
                }
            }
        } else null,
        text = { Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content) },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** dialog 数据行：label 左（labelSecondary）、值右（labelPrimary 等宽数字）。 */
@Composable
internal fun DataRow(label: String, value: String) {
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
