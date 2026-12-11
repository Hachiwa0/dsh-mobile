package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import cloud.chii.dshmobile.design.Motion
import kotlin.math.sin

/**
 * 扫光式 shimmer 文本（对标原生 dsh-client-ui-primitives TextShimmer + TextShimmer.module.css）。
 *
 * 原生实现：两份文本叠加，高亮副本用 mask（linear-gradient 105deg, transparent 0%,
 * black 40% 60%, transparent 100%）+ translate 从左往右扫过。Android 以等价的
 * 「线性渐变刷 + 渐变起点平移」实现：文本 style 上叠一个 105° 方向的 linearGradient
 * brush（中段 20% 宽为 highlight，两侧 base），渐变起点随动画从文本左侧外扫到右侧外。
 * 动画参数对齐原生编译产物：周期 1.5s、初始延迟 0.3s、steps(48,end) 离散步进、无限循环
 * （Android 用 LinearEasing 连续扫光，视觉等价且更顺滑）。
 *
 * active=false 时直接纯 base 色，不启动动画帧。
 */
@Composable
fun ShimmerText(
    text: String,
    base: Color,
    highlight: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    // 105° 方向单位向量（CSS 角度制：0deg 朝上，顺时针；Android y 轴向下，
    // 故 dx=sin(105°)，dy=-cos(105°)）——渐变近乎水平、略微向下倾斜，与原生 mask 一致
    val dirX = sin(Math.toRadians(105.0)).toFloat()
    val dirY = -kotlin.math.cos(Math.toRadians(105.0)).toFloat()

    // 扫光进度 0..1：0.3s 延迟后，1.5s 一个周期从左外扫到右外
    val progress = remember { Animatable(0f) }
    if (active) {
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(300) // 原生 animation-delay: 0.3s
            while (true) {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(durationMillis = Motion.shimmer, easing = LinearEasing)) // Motion.shimmer：有意例外 token（原生 shimmer 1.5s）
            }
        }
    }

    // 文本像素尺寸（brush 需要绝对坐标；未量到尺寸前退化为纯 base 色）
    var widthPx by remember { mutableStateOf(0f) }
    var heightPx by remember { mutableStateOf(0f) }
    val density = LocalDensity.current

    val textStyle = if (active && widthPx > 0f) {
        // 高亮带中心从 -0.2W 扫到 1.2W（两端越界，保证完全离开文本）；
        // 渐变线段长 1W，colorStops 对齐原生 mask：0-40% base、40-60% highlight、60-100% base
        val w = widthPx
        val center = (progress.value * 1.4f - 0.2f) * w
        val mid = Offset(center, heightPx * 0.5f)
        val start = Offset(mid.x - 0.5f * w * dirX, mid.y - 0.5f * w * dirY)
        val end = Offset(mid.x + 0.5f * w * dirX, mid.y + 0.5f * w * dirY)
        val brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to base,
                0.4f to base,
                0.4f to highlight, // 重复 stop：40% 处瞬间切到 highlight（原生 mask 实心段）
                0.6f to highlight,
                0.6f to base,
                1.0f to base,
            ),
            start = start,
            end = end,
        )
        style.copy(brush = brush)
    } else {
        style.copy(color = base)
    }

    Box(modifier.onSizeChanged {
        widthPx = with(density) { it.width.toFloat() }
        heightPx = with(density) { it.height.toFloat() }
    }) {
        Text(
            text = text,
            style = textStyle,
            maxLines = maxLines,
            overflow = overflow,
        )
    }
}
