package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import cloud.chii.dshmobile.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.data.AUTO_REVIEW_PRESET
import cloud.chii.dshmobile.data.FULL_ACCESS_PRESET
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.pressScale
import cloud.chii.dshmobile.ui.permissionPresetLabel

/**
 * Composer 权限 pill（规范 §2 / 原生 conversation.input.permission PermissionSelect）：
 *  - Trigger：28dp 高、无边框透明底、圆角 sm、13sp/500 labelSecondary、padding 0 4 0 8、gap 4；
 *    内容 = 权限图标 14dp + 名称 + ArrowDropDown 12dp；
 *  - 点开 DropdownMenu 列 preset（readOnly/workspaceWrite/fullAccess/autoReview + auto 的 EXP badge，
 *    当前值行尾 Check）；fullAccess / autoReview 选中需确认对话框（PermissionConfirmDialog，
 *    勾选 acknowledge 后才能 enable——文案与 PermissionPresetSheet 的确认层同源）；
 *  - 目录加载由调用方在展开时触发（onOpen）。
 */

/** 权限 pill 状态束（ChatScreen 从 SettingsStore 投影收集后整束下传）。 */
data class PermissionPillState(
    val current: String?,
    val options: List<PresetOptionUi>,
    val loading: Boolean,
    val error: String?,
)

/** PermissionSelect.tsx maps built-in presets to the four regular permission glyphs. */
internal fun permissionIcon(value: String?): Int? = when (value) {
    "read-only" -> R.drawable.ic_dsh_composer_read_only
    "workspace-write" -> R.drawable.ic_dsh_composer_workspace_write
    FULL_ACCESS_PRESET -> R.drawable.ic_dsh_composer_full_access
    AUTO_REVIEW_PRESET -> R.drawable.ic_dsh_composer_auto_review
    else -> null
}

/** 当前权限显示名：目录命中中文名 > 机器值；目录未加载显示「—」。 */
internal fun currentPermissionLabel(state: PermissionPillState): String =
    state.options.firstOrNull { it.value == state.current }?.let(::permissionPresetLabel)
        ?: state.current?.takeIf { state.options.isNotEmpty() }
        ?: "—"

/** 权限 pill（规范 §2 视觉）。 */
@Composable
fun PermissionPill(
    state: PermissionPillState,
    onSelect: (String) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
) {
    val c = DshTheme.colors
    var open by remember { mutableStateOf(false) }
    // needsConfirmation（fullAccess/autoReview）选中后先弹确认对话框，确认才 onSelect
    var confirmTarget by remember { mutableStateOf<PresetOptionUi?>(null) }
    // 触感分级（Motion.kt 表）：切换权限 = LongPress 确认类
    val haptics = LocalHapticFeedback.current

    Box(
        modifier
            // U6 无障碍：视觉 28dp 行 → 包 ≥48dp 点击区（不改变视觉尺寸，48dp 区可溢出到相邻空隙）
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                onOpen()
                open = true
            }
            .semantics { contentDescription = "权限模式" },
    ) {
        Row(
            modifier = Modifier
                .height(28.dp)
                .padding(start = (8 * scale).dp, end = (4 * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((4 * scale).dp),
        ) {
            permissionIcon(state.current)?.let { res ->
                Icon(painterResource(res), null, Modifier.size((14 * scale).dp), c.labelSecondary)
            }
            Text(
                currentPermissionLabel(state),
                fontSize = (13 * scale).sp,
                lineHeight = (18 * scale).sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                color = c.labelSecondary,
                maxLines = 1,
                // 真机反馈：权限名较长（如"自动审查"组合档）时按权重压缩并省略，
                // 不要靠压缩右侧发送键来腾地方（Modifier.weight 由调用方传入）
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                painterResource(R.drawable.ic_dsh_composer_chevron),
                contentDescription = null,
                tint = c.labelTertiary,
                modifier = Modifier.size((12 * scale).dp),
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = c.bgLayer,
            shape = RoundedCornerShape(DshRadius.md),
            shadowElevation = 8.dp,
        ) {
            when {
                state.loading -> DropdownMenuItem(text = { Text("加载中", color = c.labelTertiary) }, onClick = {})
                state.error != null -> DropdownMenuItem(text = { Text(state.error, color = c.error) }, onClick = {})
                state.options.isEmpty() -> DropdownMenuItem(text = { Text("不可用", color = c.labelTertiary) }, onClick = {})
                else -> for (option in state.options) {
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                permissionIcon(option.value)?.let { res ->
                                    Icon(painterResource(res), null, Modifier.size(14.dp), c.labelSecondary)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    permissionPresetLabel(option),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.labelPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (option.value == AUTO_REVIEW_PRESET) { // auto 的 EXP 徽标
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "EXP",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(c.accent.copy(alpha = 0.08f))
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        },
                        trailingIcon = if (option.value == state.current) {
                            { Icon(painterResource(R.drawable.ic_dsh_composer_check), contentDescription = "当前权限", tint = c.brand, modifier = Modifier.size(14.dp)) }
                        } else null,
                        onClick = {
                            open = false
                            if (option.value == state.current) return@DropdownMenuItem // 同值 no-op
                            if (option.needsConfirmation) confirmTarget = option else {
                                // 触感分级（Motion.kt 表）：切换权限 = LongPress
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelect(option.value)
                            }
                        },
                    )
                }
            }
        }
    }

    confirmTarget?.let { option ->
        PermissionConfirmDialog(
            option = option,
            onConfirm = {
                confirmTarget = null
                // 触感分级（Motion.kt 表）：确认升级权限 = LongPress
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onSelect(option.value)
            },
            onDismiss = { confirmTarget = null },
        )
    }
}

/**
 * fullAccess / autoReview 确认对话框（复用 PermissionPresetSheet 确认层文案：
 * 「我已了解风险…」勾选后才能启用——PermissionSelect.tsx:135-141 的确认闸）。
 */
@Composable
fun PermissionConfirmDialog(
    option: PresetOptionUi,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    val isAuto = option.value == AUTO_REVIEW_PRESET
    var acknowledged by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.bgLayer,
        title = {
            Text(
                if (isAuto) "确认启用自动审查（实验）？" else "确认启用完全权限？",
                color = c.labelPrimary,
            )
        },
        text = {
            Column {
                Text(
                    if (isAuto)
                        "自动审查不使用沙箱。每次原生工具调用和 PTC 内层调用前，都会由与当前 agent 相同的模型进行审查；审查拒绝的调用由你批准或拒绝。此功能仍属实验性，可能误放行或误拒绝，并会消耗额外 token。"
                    else
                        "启用完全权限后，新会话将减少确认步骤，并且可以直接执行更多操作，包括敏感操作、文件修改或外部命令。仅建议在你信任后续任务时使用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { acknowledged = !acknowledged },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = acknowledged,
                        onCheckedChange = { acknowledged = it },
                        colors = CheckboxDefaults.colors(checkedColor = c.brand),
                    )
                    Text(
                        if (isAuto) "我已了解这些风险，并愿意继续" else "我已了解风险，并愿意继续",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelPrimary,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = acknowledged, // 未勾选确认前禁用（确认闸）
                colors = ButtonDefaults.buttonColors(containerColor = c.brand, contentColor = c.onBrandPrimary),
            ) {
                Text(if (isAuto) "启用自动审查" else "启用完全权限")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = c.labelSecondary) }
        },
    )
}
