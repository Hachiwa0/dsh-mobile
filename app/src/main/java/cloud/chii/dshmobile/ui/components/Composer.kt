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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
 * Composer（规范 §4 / 原生 InputBar）：input-major 填充卡 + 文字区 + 底部控制行——
 * `[+ 28dp 圆钮 | 权限 pill] ←空白→ [模型 pill（模型 · effort）| 发送 34dp 圆形品牌色]`；
 * 发送四态：发送（纸飞机）/ 停止（方形）/ 重试（PlayArrow）/ 发送中（disabled + spinner）；
 * 附件并入 "+"（图片 / 命令菜单）；draft 以 "/" 开头弹斜杠命令菜单（§9，↑↓/Enter/Esc 在
 * 输入框 onPreviewKeyEvent 处理，不抢 IME 焦点）。手机端字号 ≥16sp 防系统自动缩放。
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
    // ---- 卡A1/A2/A5 增参（均带默认值，旧调用点兼容）----
    sending: Boolean = false, // 乐观项发送中（disabled + spinner 态）
    canRetry: Boolean = false, // 末条乐观项未送达（重试态）
    onRetry: () -> Unit = {},
    permission: PermissionPillState? = null, // null 隐藏权限 pill
    onPermissionSelect: (String) -> Unit = {},
    onPermissionOpen: () -> Unit = {}, // 展开菜单时触发目录加载
    onPickImage: () -> Unit = {}, // "+" → 图片
    onSlashCommand: (SlashCommand) -> Unit = {}, // 斜杠命令执行（compact/permission 等）
) {
    val c = DshTheme.colors
    // ---- 斜杠菜单状态（§9）----
    var slashForced by remember { mutableStateOf(false) } // "+" 强制展开（query 视为空）
    var slashHighlight by remember { mutableStateOf(0) }
    val slashQuery = slashQueryOf(value)
    val slashVisible = slashForced || slashQuery != null
    val slashItems = filterSlashCommands(slashQuery ?: "")
    val haptics = LocalHapticFeedback.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DshRadius.composer), // §6.2 composer 圆角 24
        color = c.inputMajor,
        border = BorderStroke(0.5.dp, c.border),
        shadowElevation = 3.dp,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 6.dp)) {
            BasicTextField(
                value = value,
                onValueChange = { onValueChange(it); slashHighlight = 0 },
                textStyle = TextStyle(fontSize = 16.sp, lineHeight = 26.sp, color = c.labelPrimary), // §6.2 正文 16/26
                cursorBrush = SolidColor(c.brand),
                maxLines = 8,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { e ->
                        // §9 键盘：↑↓ 换高亮、Enter 执行、Esc 关闭；仅菜单可见时消费，
                        // 且不触碰 IME（onPreviewKeyEvent 只收到硬件/物理键，中文组合不受影响）
                        if (!slashVisible || slashItems.isEmpty()) return@onPreviewKeyEvent false
                        when {
                            e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown -> {
                                slashHighlight = (slashHighlight + 1).mod(slashItems.size); true
                            }
                            e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp -> {
                                slashHighlight = (slashHighlight - 1 + slashItems.size).mod(slashItems.size); true
                            }
                            e.type == KeyEventType.KeyDown && e.key == Key.Enter -> {
                                val cmd = slashItems[slashHighlight.coerceIn(0, slashItems.lastIndex)]
                                if (cmd.enabled) {
                                    slashForced = false
                                    onSlashCommand(cmd)
                                }
                                true
                            }
                            e.type == KeyEventType.KeyDown && e.key == Key.Escape -> {
                                slashForced = false; true
                            }
                            else -> false
                        }
                    },
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text("给 DSH 发送消息", fontSize = 16.sp, lineHeight = 26.sp, color = c.caption)
                    }
                    inner()
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween, // §4：SpaceBetween
            ) {
                // 左组：+ 命令/附件菜单 + 权限 pill（§2/§4）
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AddCommandButton(onPickImage = onPickImage, onOpenCommands = { slashForced = true })
                    if (permission != null) {
                        PermissionPill(
                            state = permission,
                            onSelect = onPermissionSelect,
                            onOpen = onPermissionOpen,
                        )
                    }
                }
                // 右组：模型 pill（模型 · effort）+ 发送（§5/§4）
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModelChip(modelLabel, onModelClick)
                    // §4 发送 34dp 圆形品牌色；四态：发送/停止/重试/发送中
                    SendButtonQuad(
                        running = running,
                        sending = sending,
                        canRetry = canRetry,
                        canSend = value.isNotBlank(),
                        onSend = {
                            slashForced = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress) // §7.2 #12
                            onSend()
                        },
                        onStop = onStop,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }

    // §9 斜杠命令菜单：锚 composer 上方（Popup BottomStart 向上偏移）
    if (slashVisible && slashItems.isNotEmpty()) {
        SlashCommandMenu(
            query = slashQuery ?: "",
            highlighted = slashHighlight,
            onPick = { cmd ->
                slashForced = false
                if (cmd.enabled) onSlashCommand(cmd)
            },
            onDismiss = { slashForced = false },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * "+" 按钮（§4）：28dp 圆形、bg=selector（DshTheme 无 selector token → 用近似色 c.hover）、
 * IconPlus 14dp；点开菜单：图片（Photo Picker）/ 命令（展开斜杠菜单）。
 */
@Composable
private fun AddCommandButton(onPickImage: () -> Unit, onOpenCommands: () -> Unit) {
    val c = DshTheme.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(c.hover)
                .clickable { menu = true }
                .semantics { contentDescription = "添加" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, tint = c.labelPrimary, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            containerColor = c.bgLayer,
            shape = RoundedCornerShape(DshRadius.md),
            shadowElevation = 8.dp,
        ) {
            DropdownMenuItem(
                text = { Text("图片", color = c.labelPrimary) },
                onClick = { menu = false; onPickImage() },
            )
            DropdownMenuItem(
                text = { Text("命令", color = c.labelPrimary) },
                onClick = { menu = false; onOpenCommands() },
            )
        }
    }
}

/** 模型 chip：28px 高透明底、13sp、chevron 12dp + 按压 scale（§7.2 #10）；文案由调用方拼「模型 · effort」。 */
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
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 13.sp, color = c.labelSecondary, maxLines = 1)
            Icon(
                imageVector = Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = c.labelTertiary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/**
 * 发送四态按钮（§4）：34dp 圆形品牌色容器，48dp 触控热区（§6.2）。
 * 优先级：running → 停止（10dp 方形）；sending → disabled + spinner（§3 发送中）；
 * canRetry → 重试（PlayArrow 1.5×）；否则 → 发送（纸飞机，§3 图标映射）。
 */
@Composable
private fun SendButtonQuad(
    running: Boolean,
    sending: Boolean,
    canRetry: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val description = when {
        running -> "停止"
        sending -> "发送中"
        canRetry -> "重试"
        else -> "发送"
    }
    Box(
        modifier = Modifier
            .size(48.dp) // 视觉 34dp → 48dp 热区（§6.2 触控）
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = running || (!sending && (canSend || canRetry)),
                role = Role.Button,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress) // §7.2 #12
                when {
                    running -> onStop()
                    canRetry -> onRetry()
                    else -> onSend()
                }
            }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = Triple(running, sending, canRetry),
            transitionSpec = {
                (
                    fadeIn(tween(Motion.morph, easing = Motion.standard)) +
                        scaleIn(initialScale = 0.8f, animationSpec = tween(Motion.morph, easing = Motion.standard))
                    ) togetherWith (
                    fadeOut(tween(Motion.morph, easing = Motion.standard)) +
                        scaleOut(targetScale = 0.8f, animationSpec = tween(Motion.morph, easing = Motion.standard))
                    )
            },
            label = "sendQuadMorph",
        ) { (isRunning, isSending, isRetry) ->
            when {
                isRunning -> StopVisual()
                isSending -> SendingVisual()
                isRetry -> RetryVisual()
                else -> SendVisual(enabled = canSend)
            }
        }
    }
}

/** 发送视觉：34dp 圆、brand 填充、白色纸飞机 16dp（§3：Icons.Outlined.Send）。 */
@Composable
private fun SendVisual(enabled: Boolean) {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(c.brandPrimary)
            .alpha(if (enabled) 1f else 0.4f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.Send,
            contentDescription = null,
            tint = c.onBrandPrimary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 停止视觉：34dp 圆、brand 填充、10dp 圆角方块（§3：停止自绘方形）。 */
@Composable
private fun StopVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(c.brandPrimary)
            .border(1.dp, c.bgBase, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.onBrandPrimary))
    }
}

/** 发送中视觉：34dp 圆（disabled 弱化）+ 14dp spinner（§3：发送中 spinner）。 */
@Composable
private fun SendingVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(c.brandPrimary)
            .alpha(0.5f),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = c.onBrandPrimary,
        )
    }
}

/** 重试视觉：34dp 圆、brand 填充、PlayArrow 1.5×（24dp，§3：IconTriangleRightFill → PlayArrow）。 */
@Composable
private fun RetryVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(c.brandPrimary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Outlined.PlayArrow,
            contentDescription = null,
            tint = c.onBrandPrimary,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 发送按钮（兼容保留，旧调用点可用；新代码走 ComposerCard 内建四态按钮）。 */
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
