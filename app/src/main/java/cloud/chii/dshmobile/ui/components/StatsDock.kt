package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.feature.glm.GlmQuotaView
import cloud.chii.dshmobile.feature.glm.fmtPct
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.R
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
/**
 * Dock 统一布局常量——**全部取自原生 `dsh-client-ui-chat/src/client/chat/StatsPills.module.css`**。
 *
 * 原生口径（2026-12-07 复核源码）：
 *  - `.anchor` font-size = `calc(13px - 1px)` = **12px**
 *  - `.pill` line-height = `calc(20px + delta)` = 20px；padding `1px 8px` → 高度 = 20 + 1×2 = **22px**
 *  - `.pill` gap = **6px**，border-radius = `--dsw-radius-sm` = 8px
 *  - `.pill svg` = **14×14**，`flex: none`
 *  - `.label` `min-width:0; overflow:hidden; text-overflow:ellipsis` → **溢出用省略号**
 *  - dock 行 gap **12px**、padding-top 4px、min-height 22px、居中
 *
 * **原生没有等比缩放机制**：字号与图标恒定，窄了就出省略号。
 * 本文件曾实现 dockScaleFactor 一套缩小逻辑（字号 12→10、图标 16→12），
 * 既不符合原生、又因有下限而仍然裁字——已删除，勿再引入。
 */
internal object DockLayout {
    /** 基准字号（12sp）。实际渲染 = 本值 × scale。 */
    const val FONT_SP: Float = 12f
    /** 基准图标（14dp）。实际渲染 = 本值 × scale。 */
    const val ICON_DP: Float = 14f
    /** 基准胶囊高度（22dp = 原生 20px 行高 + 上下各 1px padding）。 */
    const val PILL_HEIGHT_DP: Float = 22f
    /** 胶囊之间的间距（原生 dock gap 12px）。 */
    const val CAPSULE_GAP_DP: Float = 12f
    /** 胶囊内 icon 与文字的间距（原生 `.pill` gap 6px）。 */
    const val ICON_TEXT_GAP_DP: Float = 6f
    /** 文字段之间「·」两侧的间距（原生 `.sep { margin: 0 6px }`）。 */
    const val SEGMENT_GAP_DP: Float = 6f
    /** 胶囊水平内边距（原生 `.pill` padding 1px 8px）。 */
    const val PILL_HPADDING_DP: Float = 8f
    /** dock 行上内边距（原生 dock padding-top 4px）。 */
    const val DOCK_TOP_PADDING_DP: Float = 4f
    /** 缩放安全余量：实测宽度上浮 2%，吃掉字距/取整误差，保证缩完一定放得下。 */
    const val SAFETY: Float = 1.02f

    /**
     * 行尾槽（上下文圆环：12dp 环 + 6dp 间距 + 「29%」文字）预留宽度（**基准尺寸下**的 dp）。
     * 参与等比缩放的需求宽计算，否则窄屏上胶囊吃满宽度会把圆环挤到裁切区外。
     */
    const val TRAILING_SLOT_DP: Float = 52f
}

/** 一次 dock 渲染的等比尺寸（全部由 scale 派生，保证文字恒完整显示）。 */
internal data class DockMetrics(
    val fontSp: Float,
    val iconDp: Float,
    val heightDp: Float,
    val iconTextGapDp: Float,
    val segmentGapDp: Float,
    val hPaddingDp: Float,
    val capsuleGapDp: Float,
) {
    /** 按 scale 等比派生（scale=1 即原生基准值）。 */
    companion object {
        fun of(scale: Float): DockMetrics {
            val s = scale.coerceIn(0.1f, 1f)
            return DockMetrics(
                fontSp = DockLayout.FONT_SP * s,
                iconDp = DockLayout.ICON_DP * s,
                heightDp = DockLayout.PILL_HEIGHT_DP * s,
                iconTextGapDp = DockLayout.ICON_TEXT_GAP_DP * s,
                segmentGapDp = DockLayout.SEGMENT_GAP_DP * s,
                hPaddingDp = DockLayout.PILL_HPADDING_DP * s,
                capsuleGapDp = DockLayout.CAPSULE_GAP_DP * s,
            )
        }
    }
}

/** 活动胶囊速度段（decodeTokens/(llmMs/1000)；decodeMs<=0 或无解码 token 时不显示）。 */
internal fun activitySpeedText(llmMs: Long, decodeTokens: Long): String? =
    if (llmMs > 0 && decodeTokens > 0) {
        "${formatTokensPerSecond(decodeTokens * 1000.0 / llmMs)} tok/s"
    } else null

/**
 * 活动胶囊文字段（纯函数，供单测）：
 * 常规 =「N轮N步」+「·」+「X tok/s」（紧排、段间距统一 2dp，杜绝轮/步间大间隔）；
 * 紧凑（§1）=「turns/steps」；steps<=0 不显示。
 */
internal fun activityPillSegments(turns: Int, steps: Int, speed: String?, compact: Boolean): List<String> {
    if (steps <= 0) return emptyList()
    return if (compact) {
        listOf("$turns/$steps")
    } else {
        listOf("${turns}轮${steps}步") + (speed?.let { listOf(it) } ?: emptyList())
    }
}

/**
 * 用量胶囊文字段（纯函数，供单测）：
 * 常规 =「X tok」+「·」+「命中87%」；紧凑 = 只留总量数字。
 */
internal fun usagePillSegments(total: Long, cacheHit: String?, compact: Boolean): List<String> {
    if (compact) return listOf(formatTokens(total))
    return listOf("${formatTokens(total)} tok") + (cacheHit?.let { listOf("命中$it%") } ?: emptyList())
}

@Composable
fun ComposerDock(
    usage: Usage?,                 // 会话累计 token usage
    contextUsed: Long?, contextWindow: Long?,
    stats: SessionStatsView?,      // null 隐藏活动胶囊
    breakdown: ContextBreakdownView?, // 上下文三段构成（由 ContextMeter 消费；本参数保留于集成契约）
    modifier: Modifier = Modifier,
    capsule: cloud.chii.dshmobile.store.UiPrefs.StatsCapsule = cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Full, // §1 设置：统计胶囊显示
    /**
     * 行尾槽位（上下文圆环）。必须放在本组件内部的 Row 里——本组件根节点是
     * `fillMaxWidth()` 的 BoxWithConstraints，放在外侧 Row 里会把相邻子项挤成 0 宽
     * （真机现象：圆环直接不见了）。
     */
    trailing: @Composable () -> Unit = {},
) {
    if (capsule == cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Hidden) return // 设置页「隐藏」→ dock 整体不渲染
    val compact = capsule == cloud.chii.dshmobile.store.UiPrefs.StatsCapsule.Compact // 紧凑：只留 icon + 数字
    // 预先算出两胶囊的文字段与需求宽（纯函数），供等比缩放与 weight 分配共用
    val actSegments = stats?.let {
        activityPillSegments(it.turns, it.steps, activitySpeedText(it.llmMs, it.decodeTokens), compact)
    } ?: emptyList()
    val usageVisible = usage != null && !(billedInput(usage) == 0L && usage.output == 0L)
    val useSegments = if (usageVisible && usage != null) {
        usagePillSegments(billedInput(usage) + usage.output, formatCacheHitPercent(usage.cacheRead, billedInput(usage)), compact)
    } else emptyList()
    // 原生 dock：居中、min-height 22、padding-top 4、胶囊 gap 12。
    // **缩放策略**：按真实文字度量求"原生基准尺寸下的需求宽"，再算 scale = 可用宽/需求宽
    // （上限 1，不设下限——小一点没关系，但必须完整显示，绝不出省略号）。
    // 与旧实现的关键区别：旧版用手写字符宽度系数估算（CJK 1.0em / ASCII 0.62em）且设了
    // 10sp/12dp 下限，估算不准 + 有下限 = 缩到底仍然裁字。现在用 TextMeasurer 实测。
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        // 基准样式：与 DockPill 渲染一致（等宽 + tnum），否则量出来的宽度不等于实际宽度
        val baseStyle = TextStyle(
            fontSize = DockLayout.FONT_SP.sp,
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum",
        )
        val availPx = with(density) { maxWidth.toPx() }
        val base = DockMetrics.of(1f)
        val reqAct = pillRequiredWidthPx(measurer, density, actSegments, baseStyle, base)
        val reqUse = pillRequiredWidthPx(measurer, density, useSegments, baseStyle, base)
        val gapPx = if (actSegments.isNotEmpty() && useSegments.isNotEmpty()) {
            with(density) { base.capsuleGapDp.dp.toPx() }
        } else 0f
        // 行尾槽（上下文圆环）也要占位：只按两胶囊算需求宽会把圆环挤到裁切区外，
        // 表现就是"圆环看不见"（真机反馈）。
        val trailingPx = with(density) { DockLayout.TRAILING_SLOT_DP.dp.toPx() }
        val trailingGapPx = if (actSegments.isNotEmpty() || useSegments.isNotEmpty()) gapPx else 0f
        val required = (reqAct + reqUse + gapPx + trailingPx + trailingGapPx) * DockLayout.SAFETY
        val scale = if (required <= 0f || availPx <= 0f) 1f else minOf(1f, availPx / required)
        val m = DockMetrics.of(scale)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = DockLayout.DOCK_TOP_PADDING_DP.dp)
                .heightIn(min = m.heightDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(m.capsuleGapDp.dp, Alignment.CenterHorizontally),
        ) {
            if (actSegments.isNotEmpty()) ActivityPill(stats, compact, m)
            if (useSegments.isNotEmpty()) UsagePillView(usage, compact, m)
            trailing()
        }
    }
}

/**
 * 单个胶囊在**基准尺寸**下的需求宽（px）——纯几何 + TextMeasurer 实测，不做字符宽度估算。
 * icon + icon-文字间距 + Σ(文字段实测宽 + 「·」实测宽 + 两侧段间距) + 水平内边距×2。
 */
private fun pillRequiredWidthPx(
    measurer: TextMeasurer,
    density: androidx.compose.ui.unit.Density,
    segments: List<String>,
    style: TextStyle,
    m: DockMetrics,
): Float {
    if (segments.isEmpty()) return 0f
    fun dp(v: Float) = with(density) { v.dp.toPx() }
    var w = dp(m.iconDp) + dp(m.iconTextGapDp) + dp(m.hPaddingDp) * 2f
    val sepPx = measurer.measure(AnnotatedString("·"), style).size.width.toFloat()
    segments.forEachIndexed { i, seg ->
        if (i > 0) w += sepPx + dp(m.segmentGapDp) * 2f
        w += measurer.measure(AnnotatedString(seg), style).size.width.toFloat()
    }
    return w
}

// ==================== 活动胶囊（ActivityPill，StatsPills.tsx:251） ====================

@Composable
private fun ActivityPill(
    stats: SessionStatsView?,
    compact: Boolean = false,
    m: DockMetrics = DockMetrics.of(1f),
) {
    if (stats == null || stats.steps <= 0) return
    val counts = "${stats.turns}轮${stats.steps}步" // 紧排：不留空格（原「N 轮 N 步」空格在等宽字体下产生大间隔）
    val icon = painterResource(R.drawable.ic_dsh_gauge) // 原生 IconGaugeOutlineRegular（gauge-outline）
    // 紧凑模式（§1）：只留 icon + 数字（轮/步合并计数）
    if (compact) {
        DockPill(icon = icon, segments = listOf("${stats.turns}/${stats.steps}"), m = m)
        return
    }
    // 近似速度：decodeTokens / (llmMs/1000)（decodeMs≈llmMs；decodeMs<=0 时不显示速度，StatsPills 同款）
    val speed = activitySpeedText(stats.llmMs, stats.decodeTokens)
    val rows = buildList {
        if (stats.llmMs > 0) add("模型用时" to formatDuration(stats.llmMs))
        if (stats.toolMs > 0) add("工具调用用时" to formatDuration(stats.toolMs))
        if (speed != null) add("输出速度（TPS）" to speed)
    }
    // 无一行可显示时维持纯读数（StatsPills.tsx:262：不打开放空弹窗）
    if (rows.isEmpty()) {
        DockPill(icon = icon, segments = listOf(counts) + (speed?.let { listOf(it) } ?: emptyList()), m = m)
        return
    }
    DockPill(
        icon = icon,
        segments = listOf(counts) + (speed?.let { listOf(it) } ?: emptyList()),
        m = m,
        title = "会话统计", titleValue = counts,
    ) {
        rows.forEach { DataRow(it.first, it.second) }
    }
}

// ==================== 用量胶囊（UsagePill，StatsPills.tsx:297） ====================

@Composable
private fun UsagePillView(
    usage: Usage?,
    compact: Boolean = false,
    m: DockMetrics = DockMetrics.of(1f),
) {
    if (usage == null) return
    val billed = billedInput(usage)
    // 门控同 StatsPills.tsx:302：所有步骤都没产生计费（如请求全失败）→ 无用量胶囊
    if (billed == 0L && usage.output == 0L) return
    val total = billed + usage.output
    val icon = painterResource(R.drawable.ic_dsh_database) // 原生 IconDatabaseOutlineRegular（database-outline）
    if (compact) { // 紧凑模式（§1）：只留 icon + 总量数字
        DockPill(icon = icon, segments = usagePillSegments(total, null, compact = true), m = m)
        return
    }
    val hit = formatCacheHitPercent(usage.cacheRead, billed)
    // 文案段（C3 压缩）：「X tok」+「命中87%」，段间距统一 2dp，短屏整体缩放
    val segments = usagePillSegments(total, hit, compact = false)
    val rows = buildList {
        if (hit != null) add("缓存命中" to "$hit%")
        add("未缓存输入" to formatExactTokens(usage.uncachedInput))
        add("缓存读取" to formatExactTokens(usage.cacheRead))
        if (usage.cacheWrite != 0L) add("缓存写入" to formatExactTokens(usage.cacheWrite))
        add("输出" to formatExactTokens(usage.output))
    }
    DockPill(icon = icon, segments = segments, m = m, title = "Token 用量", titleValue = formatExactTokens(total)) {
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
    icon: Painter,
    segments: List<String>,                 // 文字段列表：段间自动夹「·」，间距统一 segmentGapDp
    m: DockMetrics = DockMetrics.of(1f),
    title: String? = null,
    titleValue: String? = null,
    content: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit)? = null,
) {
    val c = DshTheme.colors
    var open by remember { mutableStateOf(false) }
    // 原生 .pill：height 22（20 行高 + 1px×2 padding）、水平 padding 8、圆角 radius-sm(8)、透明底
    Row(
        modifier = Modifier
            .height(m.heightDp.dp)
            .clip(RoundedCornerShape(DshRadius.sm))
            .clickable(enabled = content != null) { open = true }
            .padding(horizontal = m.hPaddingDp.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(m.iconTextGapDp.dp), // icon-文字（×scale）
    ) {
        // 原生 .pill svg 固定比例；这里随 scale 等比缩小，仍不参与压缩
        Icon(icon, contentDescription = null, modifier = Modifier.size(m.iconDp.dp), tint = c.labelTertiary)
        // 原生 .label：min-width:0 + text-overflow:ellipsis —— 窄屏用省略号，不缩字号
        Row(
            modifier = Modifier.weight(1f, fill = false),
            horizontalArrangement = Arrangement.spacedBy(m.segmentGapDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            segments.forEachIndexed { i, seg ->
                if (i > 0) {
                    Text(
                        "·",
                        style = TextStyle(fontSize = m.fontSp.sp, color = c.labelTertiary).num(),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Text(
                    seg,
                    style = TextStyle(fontSize = m.fontSp.sp, color = c.labelTertiary).num(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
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
