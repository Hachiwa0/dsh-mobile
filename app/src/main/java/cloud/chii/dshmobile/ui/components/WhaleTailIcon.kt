package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * B6 鲸尾动态图标（用户指认的原生形态：蓝色鲸鱼尾随「深度求索中 · 已用时」摆动）。
 *  - 形态：双叶鲸尾（左右对称弧线）+ 尾柄；对标原生 chat.deepDiving 的 whale-tail；
 *  - 动画：尾叶绕根部 ±14° 摆动（1.1s 往复）+ 轻微 alpha 呼吸；纯 Canvas，无图片资源；
 *  - 颜色：DeepSeek 品牌蓝（调用方传 c.brand）。
 * 布局坐标系（24×24 视口）：根点 (12,13)，尾柄垂至 (12,20)，双叶自根向左上/右上展开。
 */
@Composable
fun WhaleTailIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    val transition = rememberInfiniteTransition(label = "whale-tail")
    // 摆动角：-14°..+14° 往复（缓入缓出，形似尾鳍拍水）
    val swing by transition.animateFloat(
        initialValue = -14f,
        targetValue = 14f,
        animationSpec = infiniteRepeatable(tween(550, easing = LinearEasing), RepeatMode.Reverse),
        label = "swing",
    )
    // 呼吸：1.0..0.72（与摆动同周期，视觉上是同一只尾巴在动）
    val breath by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(550, easing = LinearEasing), RepeatMode.Reverse),
        label = "breath",
    )

    Canvas(modifier = modifier) {
        val s = this.size.minDimension / 24f // 视口缩放
        val root = Offset(12f * s, 13.2f * s)
        rotate(degrees = swing, pivot = root) {
            val color = tint.copy(alpha = tint.alpha * breath)
            // 尾柄：根点向下的一条微弯短杆
            drawLine(
                color = color,
                start = root,
                end = Offset(12.6f * s, 20f * s),
                strokeWidth = 2.2f * s,
                cap = StrokeCap.Round,
            )
            // 左叶：根 → 左上弧 → 叶尖回根部（贝塞尔双弧勾出鲸尾凹口）
            val left = Path().apply {
                moveTo(root.x, root.y)
                cubicTo(
                    9.5f * s, 12.2f * s, 6.2f * s, 10.6f * s, 3.4f * s, 6.6f * s, // 外缘弧
                )
                cubicTo(
                    5.2f * s, 11.4f * s, 8.2f * s, 13.0f * s, root.x, root.y, // 内缘弧（凹口）
                )
                close()
            }
            // 右叶：镜像
            val right = Path().apply {
                moveTo(root.x, root.y)
                cubicTo(
                    14.5f * s, 12.2f * s, 17.8f * s, 10.6f * s, 20.6f * s, 6.6f * s,
                )
                cubicTo(
                    18.8f * s, 11.4f * s, 15.8f * s, 13.0f * s, root.x, root.y,
                )
                close()
            }
            drawPath(left, color)
            drawPath(right, color)
            // 根部小圆点衔接尾柄与双叶
            drawCircle(color = color, radius = 1.5f * s, center = root)
        }
    }
}

