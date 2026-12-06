package cloud.chii.dshmobile.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.CrashHook
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.pressScale
import cloud.chii.dshmobile.feature.glm.GlmExperimentDialog
import cloud.chii.dshmobile.store.UiPrefs
import cloud.chii.dshmobile.ui.icons.DshIcon
import cloud.chii.dshmobile.ui.icons.DshIcons

/**
 * 设置页（规范 §1）：ModalBottomSheet（与 PermissionPresetSheet / ModelPickerSheet 同一弹层形态），
 * tab = 常规 / 关于。General 行视觉：上下 16dp padding、0.5dp 底部分隔线、title 14sp + desc 12sp
 * tertiary、右对齐控件 36dp 高。抽屉原「权限 / 崩溃日志 / 实验功能」三行迁入本页（§1 实现要点）。
 * 不放安卓端无对应能力的行（语言 / 开发者工具 / 快捷键等），不造假开关。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onDismiss: () -> Unit) {
    val c = DshTheme.colors
    var tab by rememberSaveable { mutableStateOf(0) } // 0=常规 1=关于
    var showExperimentDialog by remember { mutableStateOf(false) }
    // 崩溃日志（自抽屉迁入；目录在打开对话框时枚举一次，清空后刷新）
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showCrashDialog by remember { mutableStateOf(false) }
    var crashFiles by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    // 默认权限模式（复用 PermissionPresetSheet，fix-picker 契约）
    var showPermissionSheet by remember { mutableStateOf(false) }
    val permissionOptions by vm.permissionOptions.collectAsStateWithLifecycle()
    val permissionCurrent by vm.permissionCurrent.collectAsStateWithLifecycle()
    val permissionLoading by vm.permissionLoading.collectAsStateWithLifecycle()
    val permissionError by vm.permissionError.collectAsStateWithLifecycle()
    val glmExperimentEnabled by vm.glmExperimentEnabled.collectAsStateWithLifecycle()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.bgLayer,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            // header：标题 + 常规/关于切换
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("设置", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.labelPrimary)
                SettingsTab("常规", tab == 0, onClick = { tab = 0 })
                SettingsTab("关于", tab == 1, onClick = { tab = 1 })
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = c.border)
            if (tab == 0) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    // ---- 外观（§1 appearance：亮/暗/跟随系统，接 UiPrefs → MainActivity DshTheme）----
                    val appearance by UiPrefs.appearance.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "外观",
                        desc = "亮色 / 暗色 / 跟随系统",
                    ) {
                        AppearanceSelector(appearance) { UiPrefs.setAppearance(it) }
                    }
                    // ---- 默认权限模式（复用 PermissionPresetSheet；语义仍为当前会话权限，见报告偏差）----
                    SettingsRow(
                        title = "权限模式",
                        desc = "调整当前会话的权限模式",
                        value = permissionOptions?.firstOrNull { it.value == permissionCurrent }?.name
                            ?: permissionCurrent?.takeIf { permissionOptions != null }
                            ?: "—",
                        onClick = {
                            vm.loadPermissions(force = true) // 失败可重试（幂等 flag 已回滚）
                            showPermissionSheet = true
                        },
                    )
                    // ---- Enter 行为（无实现：灰显占位，不造假开关）----
                    SettingsRow(
                        title = "Enter 行为",
                        desc = "发送 / 换行 / 排队",
                        value = "暂不支持",
                        enabled = false,
                    )
                    // ---- 统计胶囊显示（full/compact/隐藏；ComposerDock 尊重该偏好）----
                    val capsule by UiPrefs.statsCapsule.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "统计胶囊",
                        desc = "输入框下方的活动 / 用量读数",
                    ) {
                        CapsuleSelector(capsule) { UiPrefs.setStatsCapsule(it) }
                    }
                    // ---- GLM 实验功能（自抽屉迁入；对话框复用 feature/glm）----
                    SettingsRow(
                        title = "实验功能",
                        desc = "GLM 额度（实验功能，默认关闭）",
                        value = if (glmExperimentEnabled) "开" else "—",
                        onClick = { showExperimentDialog = true },
                    )
                    // ---- 崩溃日志（自抽屉迁入；对话框复用）----
                    SettingsRow(
                        title = "崩溃日志",
                        desc = "本机崩溃记录（可分享 / 清空）",
                        value = "查看",
                        onClick = {
                            crashFiles = CrashHook.listCrashFiles(context)
                            showCrashDialog = true
                        },
                    )
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    SettingsRow(
                        title = "当前版本",
                        desc = "DSH Mobile",
                        value = appVersionName(context),
                    )
                    SettingsRow(
                        title = "DSH 地址",
                        desc = "当前配对的 DSH 服务地址",
                        value = vm.gateway?.baseUrl ?: "未配对",
                        onClick = {
                            val base = vm.gateway?.baseUrl ?: return@SettingsRow
                            clipboard.setText(AnnotatedString(base))
                            Toast.makeText(context, "已复制 DSH 地址", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
    }

    if (showExperimentDialog) {
        GlmExperimentDialog(vm = vm, onDismiss = { showExperimentDialog = false })
    }
    if (showCrashDialog) {
        CrashLogDialog(
            files = crashFiles,
            onShare = { file ->
                val text = CrashHook.readCrashFile(file) ?: return@CrashLogDialog
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, file.name)
                            putExtra(Intent.EXTRA_TEXT, text)
                        },
                        "分享崩溃日志",
                    ),
                )
            },
            onClear = {
                CrashHook.clearCrashFiles(context)
                crashFiles = CrashHook.listCrashFiles(context)
            },
            onDismiss = { showCrashDialog = false },
        )
    }
    if (showPermissionSheet) {
        PermissionPresetSheet(
            current = permissionCurrent,
            options = permissionOptions.orEmpty(),
            loading = permissionLoading,
            error = permissionError,
            onSelect = { value ->
                vm.selectPermission(value)
                showPermissionSheet = false
            },
            onDismiss = { showPermissionSheet = false },
        )
    }
}

// ---- General 行骨架（§1：16dp 垂直 padding + 0.5dp 分隔线 + title 14sp / desc 12sp tertiary + 右控件 36dp）----

@Composable
private fun SettingsRow(
    title: String,
    desc: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .then(
                    if (onClick != null && enabled) {
                        Modifier
                            .pressScale(interaction)
                            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                    } else Modifier,
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    color = if (enabled) c.labelPrimary else c.labelTertiary,
                )
                if (desc != null) {
                    Text(
                        desc,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            value?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    fontSize = 12.sp,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing?.invoke(this)
        }
        HorizontalDivider(thickness = 0.5.dp, color = c.border)
    }
}

/** tab 胶囊（选中 c.hover 底色，§附：高亮统一 interactive-bg-hover）。 */
@Composable
private fun SettingsTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = DshTheme.colors
    Text(
        label,
        fontSize = 13.sp,
        color = if (selected) c.labelPrimary else c.labelTertiary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) c.hover else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** 外观三段选择（§1 appearance）：亮 / 暗 / 跟随系统，控件高 36dp。 */
@Composable
private fun AppearanceSelector(current: UiPrefs.Appearance, onSelect: (UiPrefs.Appearance) -> Unit) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.hover),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            UiPrefs.Appearance.Light to "亮",
            UiPrefs.Appearance.Dark to "暗",
            UiPrefs.Appearance.System to "跟随系统",
        ).forEach { (mode, label) ->
            val selected = mode == current
            Text(
                label,
                fontSize = 12.sp,
                color = if (selected) c.labelPrimary else c.labelTertiary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) c.bgLayer else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(mode) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** 统计胶囊三段选择（§1 performance-usage）：完整 / 紧凑 / 隐藏。 */
@Composable
private fun CapsuleSelector(current: UiPrefs.StatsCapsule, onSelect: (UiPrefs.StatsCapsule) -> Unit) {
    val c = DshTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { open = true }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                when (current) {
                    UiPrefs.StatsCapsule.Full -> "完整"
                    UiPrefs.StatsCapsule.Compact -> "紧凑"
                    UiPrefs.StatsCapsule.Hidden -> "隐藏"
                },
                fontSize = 12.sp,
                color = c.labelSecondary,
            )
            DshIcon(DshIcons.More, contentDescription = "切换统计胶囊显示", tint = c.labelTertiary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.bgLayer) {
            listOf(
                UiPrefs.StatsCapsule.Full to "完整",
                UiPrefs.StatsCapsule.Compact to "紧凑（只留图标 + 数字）",
                UiPrefs.StatsCapsule.Hidden to "隐藏",
            ).forEach { (mode, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontSize = 12.sp, color = c.labelPrimary) },
                    onClick = {
                        open = false
                        onSelect(mode)
                    },
                )
            }
        }
    }
}

// ---- 关于页工具 / 崩溃日志对话框（自 SessionDrawer 原样迁入）----

/** 版本名（PackageManager versionName；构建时与 version.properties 同源，见 app/build.gradle.kts）。 */
@Composable
private fun appVersionName(context: android.content.Context): String = remember {
    runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "—"
}

/** 崩溃日志对话框（SessionDrawer 同款：条目点击 ACTION_SEND 分享文本；"清空"删全部）。 */
@Composable
internal fun CrashLogDialog(
    files: List<java.io.File>,
    onShare: (java.io.File) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("崩溃日志", color = c.labelPrimary) },
        text = {
            if (files.isEmpty()) {
                Text("无崩溃记录", style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            } else {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    files.forEach { file ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onShare(file) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.labelPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatCrashFileSize(file.length()),
                                style = MaterialTheme.typography.labelSmall,
                                color = c.labelTertiary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = c.brandPrimary) }
        },
        dismissButton = if (files.isNotEmpty()) {
            {
                TextButton(onClick = onClear) { Text("清空", color = c.warn) }
            }
        } else null,
        containerColor = c.bgLayer,
    )
}

/** 崩溃文件大小（B/KB/MB，一位小数省略 .0）。 */
private fun formatCrashFileSize(bytes: Long): String = when {
    bytes >= 1 shl 20 -> "%.1f MB".format(java.util.Locale.US, bytes / 1048576.0)
    bytes >= 1 shl 10 -> "%.1f KB".format(java.util.Locale.US, bytes / 1024.0)
    else -> "$bytes B"
}
