package cloud.chii.dshmobile.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.data.AUTO_REVIEW_PRESET
import cloud.chii.dshmobile.data.FULL_ACCESS_PRESET
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * 权限预设选择底部弹层（新；对标 @deepseek-ai/dsh-client-ui-permission-presets 的
 * PermissionSelect.tsx / PermissionRow.tsx / locales.ts zh / presentation.ts）：
 *  - 标题「权限」+ 副标「调整当前会话的权限模式」（/permission 作用于当前会话；审查 A5）；
 *  - radio 行列表 = 内置 preset 中文标签（displayPermissionPreset 映射，presentation.ts）
 *    + description 小字；当前值行尾 brand 色 check（DshIcons.Check）；
 *  - 确认规则（PermissionSelect.tsx:135-141）：value == FULL_ACCESS_PRESET（'danger-full-access'）
 *    必须先在 sheet 内确认层勾选「我已了解风险，并愿意继续」再提交；
 *    「启用完全权限」未勾选时禁用，「取消」返回列表；确认后才 onSelect(value)；
 *  - 其余选项点行直接 onSelect；切换由 VM 侧经 `/permission <value>` 命令提交；
 *  - loading → 「加载中」；error → 错误文案（locales.ts settings zh 的形态）。
 */

/** 内置 preset 标签的英文缺省（presentation.ts DEFAULT_PRESET_LABELS，匹配时才映射中文）。 */
private const val EN_READ_ONLY = "Read Only"
private const val EN_WORKSPACE_WRITE = "Workspace Write"
private const val EN_FULL_ACCESS = "Full access"

/** kebab-case 名称 → Title Case（对标 presentation.ts displayPresetName）；非常规名原样返回。 */
private fun presetDisplayName(name: String): String =
    if (!Regex("^[a-z0-9]+(-[a-z0-9]+)*$").matches(name)) name
    else name.split("-").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

/**
 * 预设行标签：内置三档在 name 为机器值或英文缺省时映射中文
 * （'仅可查看'/'工作区内修改'/'完全权限'），自定义 preset 走 displayPresetName。
 */
internal fun permissionPresetLabel(option: PresetOptionUi): String {
    val builtin = when (option.value) {
        "read-only" -> if (option.name == option.value || option.name == EN_READ_ONLY) "仅可查看" else null
        "workspace-write" -> if (option.name == option.value || option.name == EN_WORKSPACE_WRITE) "工作区内修改" else null
        FULL_ACCESS_PRESET -> if (option.name == option.value || option.name == EN_FULL_ACCESS) "完全权限" else null
        // 审查修复 B3：auto →「自动审查」（含机器值/英文名缺省两种形态）
        AUTO_REVIEW_PRESET -> if (option.name == option.value || option.name.equals("auto", true) || option.name == "Auto review") "自动审查" else null
        else -> null
    }
    return builtin ?: presetDisplayName(option.name)
}

/**
 * 权限预设弹层。
 * @param current 当前生效值（会话投影 permissions.currentValue）
 * @param options 可选预设（permissionPresets/catalog options[]）
 * @param loading 目录加载中
 * @param error 目录加载失败文案（非 null 时显示错误行）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionPresetSheet(
    current: String?,
    options: List<PresetOptionUi>,
    loading: Boolean,
    error: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // 审查条目7 同款：显式 containerColor/shape，与 ModelPickerSheet 同形态（移动端 ModalBottomSheet）
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DshTheme.colors.bgLayer,
        shape = RoundedCornerShape(DshRadius.sheet),
    ) {
        PermissionPresetContent(
            current = current,
            options = options,
            loading = loading,
            error = error,
            onSelect = onSelect,
        )
    }
}

/** 弹层本体（列表页 ↔ 完全权限确认层的 sheet 内切页）。 */
@Composable
internal fun PermissionPresetContent(
    current: String?,
    options: List<PresetOptionUi>,
    loading: Boolean,
    error: String?,
    onSelect: (String) -> Unit,
) {
    val c = DshTheme.colors
    // 触感分级（design/Motion.kt 表）：切换权限 = LongPress 确认类
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    // 确认层目标（仅完全权限会进入；PermissionSelect.tsx:133-137 的 confirmation state）
    var confirming by remember { mutableStateOf<PresetOptionUi?>(null) }
    var acknowledged by remember { mutableStateOf(false) }

    val confirmTarget = confirming
    if (confirmTarget != null) {
        FullAccessConfirmPane(
            option = confirmTarget,
            acknowledged = acknowledged,
            onAcknowledgedChange = { acknowledged = it },
            onCancel = {
                acknowledged = false
                confirming = null
            },
            onConfirm = {
                acknowledged = false
                confirming = null
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                onSelect(confirmTarget.value)
            },
        )
        return
    }

    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text("权限", style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Spacer(Modifier.height(4.dp))
        // 审查修复 A5：本入口经 /permission 作用于【当前会话】，"新会话默认值"文案与行为不符
        Text("调整当前会话的权限模式", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        Spacer(Modifier.height(8.dp))

        when {
            loading -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                Text("加载中", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
            }
            error != null -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = c.error)
            }
            options.isEmpty() -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                Text("不可用", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
            }
            else -> Column {
                for (option in options) {
                    PresetRow(
                        option = option,
                        selected = option.value == current,
                        badge = option.value == AUTO_REVIEW_PRESET, // 审查修复 B3：auto 的 EXP 徽标
                        onClick = {
                            // 审查修复 D-m13：同值 no-op（对标 PermissionSelect choose）
                            if (option.value == current) return@PresetRow
                            // PermissionSelect.tsx:133-139：完全权限与自动审查都先确认，其余直接提交
                            if (option.needsConfirmation) {
                                acknowledged = false
                                confirming = option
                            } else {
                                // 触感分级（design/Motion.kt 表）：切换权限 = LongPress
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                onSelect(option.value)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 单个预设行：标签（+EXP 徽标仅 auto）+ description 小字；当前值行尾 brand 色 check。 */
@Composable
private fun PresetRow(option: PresetOptionUi, selected: Boolean, badge: Boolean = false, onClick: () -> Unit) {
    val c = DshTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    permissionPresetLabel(option),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "EXP",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .border(0.5.dp, c.accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            option.description?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        if (selected) {
            Icon(
                painterResource(DshIcons.Check),
                contentDescription = "当前权限",
                tint = c.brand,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * 完全权限确认层（sheet 内切页，对标原生 RiskConfirmation 的字段形态；
 * locales.ts settings.permission zh：confirm.title/description/acknowledge/cancel/enable）。
 * 复选框未勾选时「启用完全权限」禁用（PermissionSelect.tsx:135-141 的确认闸）。
 */
@Composable
private fun FullAccessConfirmPane(
    option: PresetOptionUi,
    acknowledged: Boolean,
    onAcknowledgedChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val c = DshTheme.colors
    val isAuto = option.value == AUTO_REVIEW_PRESET // 审查修复 B3：auto 独立确认文案（locales auto.confirm.*）
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text(
            if (isAuto) "确认启用自动审查（实验）？" else "确认启用完全权限？",
            style = MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (isAuto) "自动审查不使用沙箱。每次原生工具调用和 PTC 内层调用前，都会由与当前 agent 相同的模型进行审查；审查拒绝的调用由你批准或拒绝。此功能仍属实验性，可能误放行或误拒绝，并会消耗额外 token。"
            else "启用完全权限后，新会话将减少确认步骤，并且可以直接执行更多操作，包括敏感操作、文件修改或外部命令。仅建议在你信任后续任务时使用。",
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onAcknowledgedChange(!acknowledged) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = acknowledged,
                onCheckedChange = onAcknowledgedChange,
                colors = CheckboxDefaults.colors(checkedColor = c.brand),
            )
            Text(
                if (isAuto) "我已了解这些风险，并愿意继续" else "我已了解风险，并愿意继续",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelPrimary,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) {
                Text("取消", style = MaterialTheme.typography.labelLarge, color = c.labelSecondary)
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onConfirm,
                enabled = acknowledged, // 未勾选确认前禁用提交（确认闸）
                colors = ButtonDefaults.buttonColors(containerColor = c.brand, contentColor = c.onBrandPrimary),
            ) {
                Text(
                    if (isAuto) "启用自动审查" else "启用完全权限",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
