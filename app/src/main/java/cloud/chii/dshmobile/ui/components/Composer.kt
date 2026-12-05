package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.Motion
import cloud.chii.dshmobile.design.pressScale

/**
 * Composer（修改计划-v2 §6.3：圆角 24、placeholder、发送键 morph）：
 * input-major 填充卡 + 顶部文字区 + 底部按钮 dock（gap 12）。手机端字号 ≥16sp 防系统自动缩放。
 */
@Composable
fun ComposerCard(
    value: String,
    onValueChange: (String) -> Unit,
    running: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modelLabel: String,
    onModelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DshRadius.composer), // §6.2 composer 圆角 24
        color = c.inputMajor,
        border = BorderStroke(0.5.dp, c.border),
        shadowElevation = 3.dp,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = TextStyle(fontSize = 16.sp, lineHeight = 26.sp, color = c.labelPrimary), // §6.2 正文 16/26
                cursorBrush = SolidColor(c.brand),
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text("给 DSH 发送消息", fontSize = 16.sp, lineHeight = 26.sp, color = c.caption)
                    }
                    inner()
                },
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModelChip(modelLabel, onModelClick)
                Spacer(Modifier.weight(1f))
                // §7.2 #8 发送 ↔ 停止：同一容器内 morph（视觉 28dp 不变）
                SendStopButton(running = running, canSend = value.isNotBlank(), onSend = onSend, onStop = onStop)
            }
        }
    }
}

/** 模型 chip：28px 高、radius-sm、padding 0 4px 0 8px、chevron 12px + 按压 scale（§7.2 #10）。 */
@Composable
fun ModelChip(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .height(28.dp)
            .pressScale(interaction) // §7.2 #10 按压 scale 0.97
            .clip(RoundedCornerShape(DshRadius.sm))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        color = ColorTransparent,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = c.labelPrimary, maxLines = 1)
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = c.labelTertiary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/**
 * 发送 ↔ 停止 morph 按钮（§7.2 #8 + #12）：
 * - 视觉 28dp 圆不变，外层 48dp 触控热区（§6.2 触控）；
 * - AnimatedContent scale 0.8 + fade 150ms（Motion.morph）切换图标，容器 rotate 150ms 加强 morph 手感
 *   （180° 对圆角方块视觉对称，静止时无残余角度）；
 * - 点击发送/停止触发触觉（#12）。
 */
@Composable
private fun SendStopButton(
    running: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val rotation by animateFloatAsState(
        targetValue = if (running) 180f else 0f,
        animationSpec = tween(durationMillis = Motion.morph, easing = Motion.standard),
        label = "sendStopRotate",
    )
    Box(
        modifier = Modifier
            .size(48.dp) // §6.2：视觉 28dp 按钮 → 48dp 热区
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = running || canSend,
                role = Role.Button,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress) // §7.2 #12
                if (running) onStop() else onSend()
            }
            .semantics { contentDescription = if (running) "停止" else "发送" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { rotationZ = rotation }) {
            AnimatedContent(
                targetState = running,
                transitionSpec = {
                    // §7.2 #8：进入/退出均 scale 0.8 + fade，150ms standard 缓动
                    (
                        fadeIn(tween(Motion.morph, easing = Motion.standard)) +
                            scaleIn(initialScale = 0.8f, animationSpec = tween(Motion.morph, easing = Motion.standard))
                        ) togetherWith (
                        fadeOut(tween(Motion.morph, easing = Motion.standard)) +
                            scaleOut(targetScale = 0.8f, animationSpec = tween(Motion.morph, easing = Motion.standard))
                        )
                },
                label = "sendStopMorph",
            ) { isRunning ->
                if (isRunning) StopVisual() else SendVisual(enabled = canSend)
            }
        }
    }
}

/** 发送视觉：28dp 圆、brand 填充、向上箭头。 */
@Composable
private fun SendVisual(enabled: Boolean) {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(c.brandPrimary)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.KeyboardArrowUp,
            contentDescription = null,
            tint = c.onBrandPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 停止视觉：28dp 圆、brand 填充、10dp 圆角方块。 */
@Composable
private fun StopVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(c.brandPrimary)
            .border(1.dp, c.bgBase, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.onBrandPrimary))
    }
}

/** 发送按钮（兼容保留，旧调用点可用；新代码走 ComposerCard 内建 morph 按钮）。 */
@Composable
fun SendButton(enabled: Boolean, onSend: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.semantics { contentDescription = "发送" },
        contentAlignment = Alignment.Center,
    ) {
        SendVisual(enabled = enabled)
    }
}

/** 停止按钮（兼容保留，同上）。 */
@Composable
fun StopButton(onStop: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.semantics { contentDescription = "停止" },
        contentAlignment = Alignment.Center,
    ) {
        StopVisual()
    }
}

private val ColorTransparent = androidx.compose.ui.graphics.Color.Transparent
