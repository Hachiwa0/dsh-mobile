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

    // ---- 有意例外（U4 动效收敛豁免登记）----
    // 以下三个时长不属于转场动效，是氛围/循环动画，原生出处如下；就地 tween 只允许引用这里的 token。

    /** ShimmerText 扫光：1.5s 一个周期从左外扫到右外。有意例外 + 出处：原生骨架屏
     *  shimmer `animation: 1.5s`（dsh-web-frontend skeleton 样式，见 ShimmerText.kt 注释）。 */
    const val shimmer = 1500

    /** PlanActiveBar pending 转圈 spinner：900ms/圈 线性旋转。有意例外 + 出处：
     *  无 Motion 专用 token，弱循环指示（≤1s 圈速，§7 时长上限内），见 PlanActiveBar.kt。 */
    const val planSpin = 900

    /** Messages.kt 过程行 Running 状态点呼吸脉冲：650ms 出 / 650ms 回。有意例外 + 出处：
     *  原生 running 状态点 alpha 脉冲节奏（Messages.kt StatusDot，S3 定档）。 */
    const val breath = 650

    /**
     * 触感分级表（U4，全仓统一；按平台语义选型，不许全用一种）：
     *
     * | 场景                     | HapticFeedbackType | 说明 |
     * |--------------------------|--------------------|------|
     * | 轻点确认（一般点击）     | TextOnly（或不动效）| 轻量确认，不打扰 |
     * | 发送 / 停止 / 重试       | LongPress          | Composer.SendButtonQuad（既有） |
     * | 审批通过 / 拒绝          | LongPress          | ApprovalCard 两动词（确认类） |
     * | 切换权限模式             | LongPress          | PermissionPill / PermissionPresetSheet |
     * | 置顶 / 归档会话          | LongPress          | SessionDrawer 长按菜单项 |
     * | 错误 / 拒绝性反馈        | Reject             | 平台语义：操作被拒（暂无消费点，落点登记真机清单） |
     * | **发送成功**             | **不震**           | 既有决策（C5），保留——成功是常态路径，震动会过噪 |
     */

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
