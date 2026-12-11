package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.Motion
import cloud.chii.dshmobile.design.pressScale

/**
 * 计划模式开启态状态条（用户反馈修复卡 1；原生参照 dsh-client-ui-plan PlanModeControl.tsx）：
 * 原生语义是「开启后才显示、点击退出」——计划入口收敛为斜杠菜单 /plan（与 "+" 命令菜单可达），
 * 控制行不再常驻 pill 挤占发送按钮；仅在 planActive||pending 时于 composer 卡紧上方渲染本条：
 * 「计划模式」文字 + 状态点（pending 转圈 / active brand 实心）+「点击退出」提示，
 * 整行可点 = 退出计划模式（wire = commands/execute '/plan off'）。
 * 高度 ≤32dp、tertiary 底、brand 描边；pending 期间禁点防抖（锁定到宿主 plan/mode 回执）。
 */
@Composable
fun PlanActiveBar(
    active: Boolean, // 计划模式已开启（宿主 plan/mode 回执为准）
    pending: Boolean, // 本端 /plan 选择在途（转圈，锁定点击）
    onExit: () -> Unit, // 点击退出（= onTogglePlan(false)，同 '/plan off' 通道）
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp) // 状态条 ≤32dp，不挤占 composer 高度
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !pending, // pending 防抖：宿主回执前不响应（原生 disabled = locked || leaving）
                role = Role.Button,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onExit()
            }
            .semantics { contentDescription = if (pending) "计划模式切换中" else "计划模式已开启，点击退出" },
        shape = RoundedCornerShape(DshRadius.sm),
        color = c.labelTertiary.copy(alpha = 0.10f), // tertiary 底（低饱和弱化，不抢输入区视觉）
        border = BorderStroke(1.dp, c.brand), // brand 描边标识「开启态」
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 状态点：pending = 12dp 转圈 spinner；active = 6dp brand 实心点
            if (pending) {
                // 呼吸旋转的 spinner：无 Motion 专用 token，用固定 900ms/圈线性旋转（弱转场，§7 时长上限内）
                val spin = rememberInfiniteTransition(label = "planPendingSpin")
                val angle by spin.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(Motion.planSpin, easing = LinearEasing), RepeatMode.Restart),
                    label = "planPendingAngle",
                )
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp).rotate(angle),
                    strokeWidth = 2.dp,
                    color = c.brand,
                )
            } else {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(c.brand),
                )
            }
            Text(
                "计划模式",
                fontSize = 13.sp,
                color = c.brand,
                maxLines = 1,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            // 「点击退出」提示：pending 期间半透明降级（点击被锁定）
            Text(
                if (pending) "切换中…" else "点击退出",
                fontSize = 12.sp,
                color = c.labelTertiary,
                maxLines = 1,
                modifier = Modifier.alpha(if (pending) 0.6f else 1f),
            )
        }
    }
}
