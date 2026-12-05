package cloud.chii.dshmobile.design

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 动效 token（修改计划-v2 §7.1 MotionTokens）。
 * 规则（§7）：只动 transform / alpha / 颜色；所有时长走本 token，禁止就地写 tween(300)。
 * 本 object 取代 DshTheme.kt 里遗留的 DshMotion（后者仅为兼容保留）。
 */
object Motion {
    /** 时长 ms */
    const val fast = 120
    const val normal = 200
    const val slow = 320

    /** §7.2 #8 发送↔停止 morph 专用时长 */
    const val morph = 150

    /** §7.2 #11 数字滚动专用时长 */
    const val counter = 220

    /** 标准缓动 cubic-bezier(0.2, 0, 0, 1) */
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 强调弹簧（§7.1） */
    val emphasized: SpringSpec<Float> = spring(dampingRatio = 0.8f, stiffness = 380f)

    /** 柔和弹簧（§7.1，抽屉松手等） */
    val soft: SpringSpec<Float> = spring(dampingRatio = 0.75f, stiffness = 260f)

    /** 按压缩放（§7.2 #10：视觉反馈用 scale，不用 ripple 叠加） */
    const val pressScale = 0.97f
}

/**
 * 按压缩放修饰符（§7.1/§7.2 #10）：按压时经 [Motion.emphasized] 弹簧缩放到 [pressedScale]。
 * 用法：`Modifier.pressScale(interactionSource).clickable(interactionSource = interactionSource, indication = null, ...)`。
 */
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = Motion.pressScale,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Motion.emphasized.dampingRatio,
            stiffness = Motion.emphasized.stiffness,
        ),
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
