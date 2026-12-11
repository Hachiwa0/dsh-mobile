package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.ContextBreakdownView

internal fun contextPercent(used: Long?, window: Long?): Int? =
    if (used != null && window != null && window > 0) {
        Math.round(used * 100.0 / window).coerceIn(0L, 100L).toInt()
    } else null

private const val ContextRingDp = 10f
private const val ContextGapDp = 4f
private const val ContextPaddingDp = 4f

internal fun contextChromeWidth(scale: Float) =
    ((ContextRingDp + ContextGapDp + 2 * ContextPaddingDp) * scale).dp

internal fun contextLabelStyle(scale: Float) = TextStyle(
    fontSize = (10f * scale).sp,
    fontFeatureSettings = "tnum",
)

/**
 * Composer 上下文占用圆环 + 面板 —— 对标 dsh-client-ui-conversation
 * src/client/skeleton/ContextMeter.tsx（contextOccupancy 门控 + contextBreakdown 面板）：
 *
 *  - 触发器：14dp 圆环（viewBox 14、2dp 描边；track=border 色、fill=brand 色，顶部起顺时针
 *    sweep=percent，对标 rotate(-90) + strokeDasharray）+ 「45%」（labelSmall）；
 *  - 面板：标题行「上下文已用」（context.used）+ 大号「45%」+ 右侧「~12.3K / 200K」
 *    （used 取 contextUsed 精确值；contextWindow 缺省不显示后半；「~」口径同原生——
 *    used 为下一次请求的启发式预估）；
 *  - 4dp 分段条：整条长度=provider 精确 percent；分段比例只把彩色部分按 breakdown 三段
 *    （系统提示词/工具定义/对话消息）按比例分配（ContextMeter.tsx:93-99 同款），宽度为 0 的
 *    段不渲染；无 breakdown 或总宽 0 时整条单色（brand，对标无 tint 的默认段）；
 *  - breakdown != null 时附色块行列表（context.system/tools/messages 逐字对齐 locales.ts:72-74）。
 *
 * percent 缺（无 contextUsed 或 contextWindow≤0）不渲染（contextOccupancy 返回 null 同款）。
 * 纯参数 composable：contextUsed/contextWindow 来自 usageView()，breakdown 投影 VM 侧拿不到
 * 就传 null；VM 装配由主代理完成，本文件不接 VM。
 */
@Composable
fun ContextMeter(
    contextUsed: Long?,
    contextWindow: Long?,
    breakdown: ContextBreakdownView?,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
) {
    val percent = contextPercent(contextUsed, contextWindow) ?: return
    var open by remember { mutableStateOf(false) }
    val c = DshTheme.colors
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    // C3：面板定位 clamp——用锚点在窗口内的 x + 屏宽计算，保证右缘至少留 8dp、左缘不出屏
    var anchorLeftPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val screenWpx = with(density) { androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val panelMaxPx = with(density) {
        // 面板最大宽 = min(屏宽 - 16dp, 300dp)
        minOf((screenWpx - with(density) { 16.dp.roundToPx() }), 300.dp.roundToPx())
    }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val popupOffsetX = run {
        val rawRight = anchorLeftPx + panelMaxPx
        if (rawRight > screenWpx - marginPx) {
            (screenWpx - marginPx - panelMaxPx - anchorLeftPx).coerceAtLeast(-anchorLeftPx)
        } else 0
    }
    Box(modifier.onGloballyPositioned { anchorLeftPx = it.boundsInWindow().left.toInt() }) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(DshRadius.sm))
                .clickable { open = !open }
                .padding(horizontal = (ContextPaddingDp * scale).dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((ContextGapDp * scale).dp),
        ) {
            // 与 dock 胶囊的图标同尺（原生 dock 的圆环 = 12px，随胶囊一起缩小）
            Canvas(Modifier.size((ContextRingDp * scale).dp)) {
                // 审查修复 D-m3：原生 .fill stroke = label-tertiary（灰），不是品牌蓝
                drawOccupancyRing(percent, track = c.border, fill = c.labelTertiary)
            }
            Text(
                "$percent%",
                style = contextLabelStyle(scale),
                color = c.labelTertiary,
                softWrap = false,
                maxLines = 1,
            )
        }
        if (open) {
            Popup(
                alignment = Alignment.BottomStart,
                offset = IntOffset(popupOffsetX, gap), // C3：x 已按屏幕边距 clamp
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                ContextPanel(percent, checkNotNull(contextUsed), contextWindow, breakdown, maxPanelPx = panelMaxPx)
            }
        }
    }
}

/** 圆环绘制（ContextMeter.module.css .track/.fill：2px 描边、圆头，顶部起顺时针）。 */
private fun DrawScope.drawOccupancyRing(percent: Int, track: Color, fill: Color) {
    val strokeW = size.minDimension * 0.15f
    val arcSize = Size(size.width - strokeW, size.height - strokeW)
    val topLeft = Offset(strokeW / 2, strokeW / 2)
    val style = Stroke(width = strokeW, cap = StrokeCap.Round)
    drawArc(track, 0f, 360f, false, topLeft, arcSize, style = style)
    val sweep = 360f * percent / 100f
    if (sweep > 0f) drawArc(fill, -90f, sweep, false, topLeft, arcSize, style = style)
}

/** 面板（ContextMeter.module.css .panel：12px 内距、menu 表面；移动端以 bgLayer + 0.5 border 呈现）。 */
@Composable
private fun ContextPanel(
    percent: Int,
    used: Long,
    window: Long?,
    breakdown: ContextBreakdownView?,
    maxPanelPx: Int, // C3：min(屏宽-16dp, 300dp)（px），由调用方计算
) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.bgLayer,
        border = BorderStroke(0.5.dp, c.border),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 236.dp, max = with(LocalDensity.current) { maxPanelPx.toDp() })
                .padding(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("上下文已用", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                Text(
                    "$percent%",
                    style = MaterialTheme.typography.titleMedium.num(),
                    color = c.labelPrimary,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                val figures = buildString {
                    append('~').append(formatTokens(used))
                    if (window != null && window > 0) append(" / ").append(formatTokens(window))
                }
                Text(
                    figures,
                    style = MaterialTheme.typography.labelMedium.num(),
                    color = c.labelPrimary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            ContextBar(percent, breakdown)
            Spacer(Modifier.height(8.dp))
            if (breakdown != null) {
                // 色板对标 design-platform.css：chart-system=neutral bluish / chart-tools=violet / chart-messages=blue
                listOf(
                    Triple(c.labelTertiary, "系统提示词", breakdown.systemTokens),
                    Triple(c.done, "工具定义", breakdown.toolsTokens),
                    Triple(c.brand, "对话消息", breakdown.messageTokens),
                ).forEach { (color, label, tokens) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
                            Text(label, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                        }
                        Text(
                            "~${formatTokens(tokens)}",
                            style = MaterialTheme.typography.bodySmall.num(),
                            color = c.labelPrimary,
                            maxLines = 1,
                        )
                    }
                }
            } else {
                // U7：breakdown 为 null（宿主投影未接通）时显式说明「未接通」，
                // 不伪装成真实三段（上方分段条此时为单色，只表达总量占比）。
                Text(
                    "上下文构成未接通（宿主统计未同步）",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * 分段条（ContextMeter.module.css .bar：4dp 高、全宽药丸；段间 1px gap）。
 * 权重 = percent × 段占比（整条长度永远是 provider 精确 percent，breakdown 只分彩色部分），
 * 零宽段丢弃；无 breakdown/总宽 0 → 整条单色（brand）。
 */
@Composable
private fun ContextBar(percent: Int, breakdown: ContextBreakdownView?) {
    val c = DshTheme.colors
    val total = breakdown?.let { it.systemTokens + it.toolsTokens + it.messageTokens } ?: 0L
    val segments: List<Pair<Color, Float>> = if (breakdown == null || total <= 0L) {
        listOf(c.brand to percent / 100f)
    } else {
        listOf(
            c.labelTertiary to (percent * breakdown.systemTokens.toDouble() / total / 100.0).toFloat(),
            c.done to (percent * breakdown.toolsTokens.toDouble() / total / 100.0).toFloat(),
            c.brand to (percent * breakdown.messageTokens.toDouble() / total / 100.0).toFloat(),
        )
    }.filter { it.second > 0f }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(DshRadius.pill))
            .background(c.border),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        segments.forEach { (color, fraction) ->
            // 审查修复 D-m4：原生 .segment min-width:2px 保留发丝线——weight 下极小段会渲染为 0
            Box(Modifier.weight(fraction).widthIn(min = 2.dp).fillMaxHeight().background(color))
        }
    }
}

/** 数值等宽样式：Monospace + tnum（等宽数字约束，与 StatsDock 同款）。 */
private fun TextStyle.num(): TextStyle = copy(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
)
