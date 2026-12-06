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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import cloud.chii.dshmobile.ui.icons.DshIcons
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.CommandCatalogLogic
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
    // 任务 4.3：斜杠菜单数据由调用方传入（宿主目录命令 + 技能 + Permission 本地固定项；
    // 离线兜底已由 CommandCatalogLogic.effectiveCommands 折叠），Composer 只做过滤/高亮/点选
    menuItems: List<CommandCatalogLogic.SlashMenuItem> = emptyList(),
    onSlashCommand: (CommandCatalogLogic.SlashMenuItem) -> Unit = {}, // 斜杠行执行（分流在 ChatScreen）
    // ---- 任务 4.2「@ 引用」：fileReferences/list 候选（防抖拉取在 FileReferenceStore，
    // ChatScreen 监听草稿尾 @token 调 queryFileReferences）；触发/注入逻辑在 FileReferenceLogic
    mentionItems: List<cloud.chii.dshmobile.store.FileRefCandidate> = emptyList(),
    onMentionDrill: (cloud.chii.dshmobile.store.FileRefCandidate) -> Unit = {}, // 目录行默认动词「进入目录」
    onMentionPick: (cloud.chii.dshmobile.store.FileRefCandidate) -> Unit = {}, // 次级动词「选中此项」（注入引用文本）
    // ---- 任务 3.4「计划模式」增参（带默认值，旧调用点兼容）----
    planActive: Boolean = false, // 计划模式开（宿主 plan/mode 回执为准）
    planPending: Boolean = false, // 本端 /plan 选择在途（chip 禁用防抖）
    onTogglePlan: (Boolean) -> Unit = {}, // 开/关计划模式（wire = commands/execute '/plan[ off]'）
) {
    val c = DshTheme.colors
    // ---- 斜杠菜单状态（§9）----
    var slashForced by remember { mutableStateOf(false) } // "+" 强制展开（query 视为空）
    var slashHighlight by remember { mutableStateOf(0) }
    val slashQuery = slashQueryOf(value)
    val slashVisible = slashForced || slashQuery != null
    val slashItems = CommandCatalogLogic.filterMenuItems(slashQuery ?: "", menuItems)
    // ---- 任务 4.2：@ 引用菜单状态（触发判定照抄原生 grammar.ts activeAtToken：
    // @ 须在行首/空白后、token 到空白截止；手机端光标恒在草稿尾部 → cursor = length）----
    var mentionHighlight by remember { mutableStateOf(0) }
    var mentionDismissed by remember { mutableStateOf(false) } // Esc 关闭标记（草稿再变即复位）
    val mentionToken = cloud.chii.dshmobile.store.FileReferenceLogic.activeAtToken(value)
    // 斜杠菜单优先（"/" 与 "@" 前缀互斥，防御双开）；有候选才弹（空候选菜单自隐藏）
    val mentionVisible = mentionToken != null && !slashVisible && !mentionDismissed && mentionItems.isNotEmpty()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DshRadius.composer), // §6.2 composer 圆角 24
        color = c.inputMajor,
        border = BorderStroke(0.5.dp, c.border),
        shadowElevation = 3.dp,
        tonalElevation = 0.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 6.dp)) {
            // C6：Popup 锚到文本框区域（此 Box 即文本框所在行）——斜杠菜单贴输入框正上方弹出，
            // 不再挂整个 composer 容器恒在左下角；水平方向按屏幕宽度 clamp（见 SlashCommandMenu）
            var anchorLeftPx by remember { mutableStateOf(0f) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { anchorLeftPx = it.boundsInWindow().left },
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { onValueChange(it); slashHighlight = 0; mentionHighlight = 0; mentionDismissed = false },
                    textStyle = TextStyle(fontSize = 16.sp, lineHeight = 26.sp, color = c.labelPrimary), // §6.2 正文 16/26
                    cursorBrush = SolidColor(c.brand),
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { e ->
                            // §9 键盘：↑↓ 换高亮、Enter 执行、Esc 关闭；仅菜单可见时消费，
                            // 且不触碰 IME（onPreviewKeyEvent 只收到硬件/物理键，中文组合不受影响）
                            // 任务 4.2：斜杠菜单优先，@ 菜单其次（两前缀互斥，防御双开）
                            if (slashVisible && slashItems.isNotEmpty()) {
                                when {
                                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown -> {
                                        slashHighlight = (slashHighlight + 1).mod(slashItems.size); true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp -> {
                                        slashHighlight = (slashHighlight - 1 + slashItems.size).mod(slashItems.size); true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.Enter -> {
                                        val cmd = slashItems[slashHighlight.coerceIn(0, slashItems.lastIndex)]
                                        slashForced = false
                                        onSlashCommand(cmd)
                                        true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.Escape -> {
                                        slashForced = false; true
                                    }
                                    else -> false
                                }
                            } else if (mentionVisible) {
                                // 任务 4.2：@ 菜单键盘同款；Enter = 默认动词（目录→进入下钻，文件→选中注入）
                                val items = mentionItems
                                when {
                                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown -> {
                                        mentionHighlight = (mentionHighlight + 1).mod(items.size); true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp -> {
                                        mentionHighlight = (mentionHighlight - 1 + items.size).mod(items.size); true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.Enter -> {
                                        val it0 = items[mentionHighlight.coerceIn(0, items.lastIndex)]
                                        if (it0.isDirectory) onMentionDrill(it0) else onMentionPick(it0)
                                        true
                                    }
                                    e.type == KeyEventType.KeyDown && e.key == Key.Escape -> {
                                        mentionDismissed = true; true // Esc 关菜单（草稿不动，再输入即复位重开）
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        },
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            // 任务 3.4：计划模式开启 → placeholder 换「描述要执行的计划…」
                            Text(
                                if (planActive) "描述要执行的计划…" else "给 DSH 发送消息",
                                fontSize = 16.sp,
                                lineHeight = 26.sp,
                                color = c.caption,
                            )
                        }
                        inner()
                    },
                )
                // §9 斜杠命令菜单：锚文本框上方（BottomStart + 上移 4dp + 水平 clamp）
                // 任务 4.2：@ 引用菜单同锚同 clamp（形态复用见 MentionsMenu 头注释）
                val menuOpen = (slashVisible && slashItems.isNotEmpty()) || mentionVisible
                if (menuOpen) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val screenWpx = with(density) {
                        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.roundToPx()
                    }
                    val menuMaxPx = with(density) { 320.dp.roundToPx() } // 与菜单 widthIn max 一致
                    val marginPx = with(density) { 8.dp.roundToPx() } // 屏幕左右至少留 8dp
                    val rawX = 0
                    // 右缘超出 → 左移；再保证不出左缘
                    val clampedX = minOf(rawX, screenWpx - marginPx - menuMaxPx - anchorLeftPx.toInt())
                        .coerceAtLeast(-anchorLeftPx.toInt())
                    if (slashVisible && slashItems.isNotEmpty()) {
                        SlashCommandMenu(
                            query = slashQuery ?: "",
                            items = menuItems, // 任务 4.3：目录数据由调用方传入（Composer 只过滤/渲染）
                            highlighted = slashHighlight,
                            offsetX = clampedX,
                            onPick = { cmd ->
                                slashForced = false
                                onSlashCommand(cmd)
                            },
                            onDismiss = { slashForced = false },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (mentionVisible) {
                        // 任务 4.2：@ 菜单（点目录行=进入下钻默认动词；长按/行尾图标=选中注入次级动词）
                        MentionsMenu(
                            items = mentionItems,
                            highlighted = mentionHighlight,
                            offsetX = clampedX,
                            onDrill = onMentionDrill,
                            onPick = onMentionPick,
                            onDismiss = { mentionDismissed = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween, // §4：SpaceBetween
            ) {
                // 左组：+ 命令/附件菜单 + 计划 pill（任务 3.4）+ 权限 pill（§2/§4）
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AddCommandButton(onPickImage = onPickImage, onOpenCommands = { slashForced = true })
                    // 任务 3.4「计划模式」pill：开关 plan mode；开启高亮（brand 描边+文字），
                    // pending（/plan 在途）禁用防抖，权威状态以宿主 plan/mode 回执事件为准
                    PlanChipPill(
                        active = planActive,
                        pending = planPending,
                        onToggle = onTogglePlan,
                    )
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
                            onSend() // C5：发送态不再触发 haptic（仅停止/重试保留）
                        },
                        onStop = onStop,
                        onRetry = onRetry,
                    )
                }
            }
        }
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
            Icon(DshIcons.Add, contentDescription = null, tint = c.labelPrimary, modifier = Modifier.size(14.dp))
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
 * 发送四态按钮（§4 / C5 对齐 native composer）：30dp 圆形容器，44dp 触控热区。
 * 优先级：running → 停止（深色圆 + 10dp 方形）；sending → spinner 14dp；
 * canRetry → 重试（PlayArrow）；否则 → 发送（纸飞机）。
 * 发送态 disabled：透明底 + tertiary 描边（不整体降 alpha）；
 * haptic 仅停止/重试保留（C5）；morph 动画收敛 ≤180ms（Motion.morph=150）。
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
            .size(44.dp) // 视觉 30dp → 44dp 触控热区（≥44dp）
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = running || (!sending && (canSend || canRetry)),
                role = Role.Button,
            ) {
                when {
                    // C5：haptic 仅停止/重试保留，发送不震动
                    running -> {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onStop()
                    }
                    canRetry -> {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onRetry()
                    }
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

/** 发送视觉（C5）：30dp 圆、enabled=brand 填充 + 白纸飞机 16dp；disabled=透明底 + tertiary 描边。 */
@Composable
private fun SendVisual(enabled: Boolean) {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .then(
                if (enabled) {
                    Modifier.background(c.brandPrimary)
                } else {
                    // disabled：透明底 + tertiary 描边样式（不做整体 alpha 0.4）
                    Modifier.background(Color.Transparent).border(1.dp, c.labelTertiary, CircleShape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = DshIcons.Send,
            contentDescription = null,
            tint = if (enabled) c.onBrandPrimary else c.labelTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 停止视觉（C5）：30dp 深色圆 + 10dp 圆角方块（native 停止是方形 stop）。 */
@Composable
private fun StopVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(c.labelPrimary), // 深色圆（深浅主题自适应反转）
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.bgLayer))
    }
}

/** 发送中视觉（C5）：30dp brand 圆 + 14dp spinner（§3：发送中 spinner）。 */
@Composable
private fun SendingVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(c.brandPrimary),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
            color = c.onBrandPrimary,
        )
    }
}

/** 重试视觉（C5）：30dp brand 圆 + PlayArrow 16dp。 */
@Composable
private fun RetryVisual() {
    val c = DshTheme.colors
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(c.brandPrimary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = DshIcons.Retry, // = PlayArrow（Icons.Outlined.PlayArrow）
            contentDescription = null,
            tint = c.onBrandPrimary,
            modifier = Modifier.size(16.dp),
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

/**
 * 计划模式 pill（任务 3.4「计划模式」；原生参照 dsh-client-ui-plan/src/client/PlanModeControl.tsx）：
 *  - 原生 PlanChip 是「开启态才显示、点了退出」（exitPlanMode = commands/execute '/plan off'）；
 *    手机端按任务口径改为常驻开关 pill：关 → 点开 '/plan'，开 → 点关 '/plan off'（同 wire 通道）；
 *  - 开启态高亮：brand 描边 + brand 文字 + 前置实心点；关闭态灰 pill；
 *  - pending（本端 /plan 选择在途、宿主 plan/mode 回执未到）禁用，防连点造成状态抖动
 *    （原生同口径：`disabled = locked || leaving`，锁定到宿主结算）。
 */
@Composable
fun PlanChipPill(
    active: Boolean,
    pending: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val border = androidx.compose.foundation.BorderStroke(
        1.dp,
        if (active) c.brand else c.border,
    )
    Surface(
        modifier = modifier
            .height(28.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(DshRadius.pill))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !pending,
                role = Role.Button,
            ) { onToggle(!active) }
            .semantics { contentDescription = if (active) "退出计划模式" else "进入计划模式" },
        shape = RoundedCornerShape(DshRadius.pill),
        color = if (active) c.brand.copy(alpha = 0.08f) else Color.Transparent,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // 状态点：开启 = brand 实心；pending = 半透明（切换在途）；关闭 = 灰描边点
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            pending -> c.brand.copy(alpha = 0.4f)
                            active -> c.brand
                            else -> c.labelTertiary
                        },
                    ),
            )
            Text(
                "计划",
                fontSize = 13.sp,
                color = if (active) c.brand else c.labelSecondary,
                maxLines = 1,
            )
        }
    }
}
