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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.CrashHook
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.pressScale
import cloud.chii.dshmobile.feature.glm.GlmExperimentDialog
import cloud.chii.dshmobile.data.presetDisplayName
import cloud.chii.dshmobile.store.UiPrefs
import cloud.chii.dshmobile.ui.icons.DshIcon
import cloud.chii.dshmobile.ui.icons.DshIcons

/**
 * 设置页（规范 §1）：ModalBottomSheet（与 ModelPickerSheet 同一弹层形态），
 * tab = 常规 / 关于。General 行视觉：上下 16dp padding、0.5dp 底部分隔线、title 14sp + desc 12sp
 * tertiary、右对齐控件 36dp 高。抽屉原「崩溃日志 / 实验功能」两行迁入本页（§1 实现要点）。
 * 常规页对齐 native DSH General：默认权限模式 / 语言 / 外观 / 字号 / 工作步骤 / 代码工作视图 /
 * 快捷键 / 繁忙发送 / 性能与用量。无真实渲染能力的项（语言等）存值 + 描述说明范围，不灰显不造假行为。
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
    var showShortcutDialog by remember { mutableStateOf(false) } // §1 快捷键：列出真实存在的按键行为
    // （权限入口在会话内 composer 的权限 pill / /permission 命令——12-06 反馈：设置页不放会话级设置）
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
                    // ---- A1 保活通知说明（不持久化偏好：直接读系统权限状态渲染；拒绝时降级为尽力保活）----
                    val notifGranted = remember {
                        android.os.Build.VERSION.SDK_INT < 33 ||
                            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                    }
                    if (!notifGranted) {
                        SettingsRow(
                            title = "通知权限",
                            desc = "未授予通知权限：长回合保活降级为尽力而为",
                        ) { }
                    }
                    // ---- A4 密钥脱敏说明（静态行，无控件：打码行为固定开启，不可配置）----
                    SettingsRow(
                        title = "密钥打码",
                        desc = "已发送消息中的密钥会被自动打码（长按气泡可临时显示原文）",
                    ) { }
                    // ---- 新会话默认权限模式（§1 default_permission：存 preset id；
                    //      新会话创建成功后经 SettingsStore.applyDefaultPermission 走 /permission 通道应用）----
                    val permOptions by vm.permissionOptions.collectAsStateWithLifecycle()
                    val defaultPerm by UiPrefs.defaultPermission.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "新会话默认权限模式",
                        desc = "新会话创建后自动应用该权限模式",
                    ) {
                        MenuSelector(
                            currentLabel = permissionLabel(defaultPerm, permOptions),
                            contentDescription = "选择新会话默认权限模式",
                            onOpen = { vm.loadPermissions() }, // 展开时拉目录（一次即可，失败可重试）
                            options = buildList {
                                add("" to "不预设")
                                permOptions.orEmpty().forEach { add(it.value to presetDisplayName(it)) }
                            },
                            onSelect = { UiPrefs.setDefaultPermission(it) },
                        )
                    }
                    // ---- 语言（§1 language：存值待渲染——应用内文案当前仅中文，不假装切换）----
                    val language by UiPrefs.language.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "语言",
                        desc = "应用内文案当前仅中文（偏好已保存，文案本地化待后续版本）",
                    ) {
                        MenuSelector(
                            currentLabel = when (language) {
                                UiPrefs.Language.Chinese -> "中文"
                                UiPrefs.Language.English -> "English"
                                UiPrefs.Language.System -> "跟随系统"
                            },
                            contentDescription = "选择语言",
                            options = listOf(
                                UiPrefs.Language.Chinese to "中文",
                                UiPrefs.Language.English to "English",
                                UiPrefs.Language.System to "跟随系统",
                            ),
                            onSelect = { UiPrefs.setLanguage(it) },
                        )
                    }
                    // ---- 字号大小（§1 font-size：12–20；会话消息文本经 LocalChatFontScale 应用）----
                    val fontSize by UiPrefs.fontSize.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "字号大小",
                        desc = "仅影响会话内容字号",
                    ) {
                        FontSizeStepper(
                            size = fontSize,
                            onMinus = { UiPrefs.setFontSize(fontSize - 1) },
                            onPlus = { UiPrefs.setFontSize(fontSize + 1) },
                        )
                    }
                    // ---- 工作步骤展示（§1 step-detail：接工具行渲染——简洁隐藏摘要且禁展开，详细默认展开）----
                    val stepDetail by UiPrefs.stepDetail.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "工作步骤展示",
                        desc = "简洁：不显示参数与推理预览；标准：显示详情；详细：仅历史回合折叠；冗长：不折叠任何回合",
                    ) {
                        MenuSelector(
                            currentLabel = stepDetailLabel(stepDetail),
                            contentDescription = "选择工作步骤展示",
                            options = UiPrefs.StepDetail.entries.map { it to stepDetailLabel(it) },
                            onSelect = { UiPrefs.setStepDetail(it) },
                        )
                    }
                    // Native collapseTiming has completion and next-input; legacy modes remain available.
                    val stepCollapse by UiPrefs.stepCollapse.collectAsStateWithLifecycle()
                    SettingsRow(title = "工作步骤收起时机") {
                        MenuSelector(
                            currentLabel = when (stepCollapse) {
                                UiPrefs.StepCollapse.AfterReply -> "回答结束后"
                                UiPrefs.StepCollapse.NextInput -> "下次有新消息时"
                                UiPrefs.StepCollapse.Immediate -> "立即"
                                UiPrefs.StepCollapse.Manual -> "手动"
                            },
                            contentDescription = "选择工作步骤收起时机",
                            options = listOf(
                                UiPrefs.StepCollapse.AfterReply to "回答结束后",
                                UiPrefs.StepCollapse.NextInput to "下次有新消息时",
                                UiPrefs.StepCollapse.Immediate to "立即",
                                UiPrefs.StepCollapse.Manual to "手动",
                            ),
                            onSelect = { UiPrefs.setStepCollapse(it) },
                        )
                    }
                    // ---- 收起后显示的回复（§1 step-reply-filter：存值待渲染——影响步骤收起后保留哪些回复；
                    //      当前无对应折叠渲染，偏好已保存待接入）----
                    val replyFilter by UiPrefs.stepReplyFilter.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "收起后显示的回复",
                        desc = "步骤收起后保留全部 / 仅最终回复 / 仅摘要；当前无对应折叠渲染，偏好已保存待接入",
                    ) {
                        MenuSelector(
                            currentLabel = when (replyFilter) {
                                UiPrefs.StepReplyFilter.All -> "全部回复"
                                UiPrefs.StepReplyFilter.FinalOnly -> "仅最终回复"
                                UiPrefs.StepReplyFilter.Summary -> "仅摘要"
                            },
                            contentDescription = "选择收起后显示的回复",
                            options = listOf(
                                UiPrefs.StepReplyFilter.All to "全部回复",
                                UiPrefs.StepReplyFilter.FinalOnly to "仅最终回复",
                                UiPrefs.StepReplyFilter.Summary to "仅摘要",
                            ),
                            onSelect = { UiPrefs.setStepReplyFilter(it) },
                        )
                    }
                    // ---- 显示代码工作视图（§1 code-view：接工具行渲染——展开区改显原始调用/输出轨迹）----
                    val codeView by UiPrefs.codeView.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "显示代码工作视图",
                        desc = "开启后工具行展开区显示原始调用 / 输出轨迹（不做 JSON 美化）",
                    ) {
                        Switch(
                            checked = codeView,
                            onCheckedChange = { UiPrefs.setCodeView(it) },
                            modifier = Modifier.height(36.dp),
                        )
                    }
                    // ---- 快捷键（§1 shortcuts：只列 Composer 物理键盘真实存在的按键行为）----
                    SettingsRow(
                        title = "快捷键",
                        desc = "物理键盘可用按键操作",
                        value = "查看",
                        onClick = { showShortcutDialog = true },
                    )
                    // ---- 繁忙时的发送行为（§1 busy-send：接 ChatStore 发送路径的真实策略；
                    //      替代原「Enter 行为」灰显占位行）----
                    val busySend by UiPrefs.busySend.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "繁忙时的发送行为",
                        desc = "智能体运行中点发送：入队=进宿主队列（可在队列条编辑/插话/删除）；追加=直接发送；阻止=不发送",
                    ) {
                        MenuSelector(
                            currentLabel = when (busySend) {
                                UiPrefs.BusySend.Queue -> "入队"
                                UiPrefs.BusySend.Append -> "直接追加"
                                UiPrefs.BusySend.Block -> "阻止"
                            },
                            contentDescription = "选择繁忙时的发送行为",
                            options = listOf(
                                UiPrefs.BusySend.Queue to "入队",
                                UiPrefs.BusySend.Append to "直接追加",
                                UiPrefs.BusySend.Block to "阻止",
                            ),
                            onSelect = { UiPrefs.setBusySend(it) },
                        )
                    }
                    // ---- 性能与用量详细程度（§1 performance-usage，原「统计胶囊」改名；键 stats_capsule 保留现值迁移）----
                    val capsule by UiPrefs.statsCapsule.collectAsStateWithLifecycle()
                    SettingsRow(
                        title = "性能与用量详细程度",
                        desc = "输入框下方的活动 / 用量读数（隐藏仍保留上下文环）",
                    ) {
                        CapsuleSelector(capsule) { UiPrefs.setStatsCapsule(it) }
                    }
                    val showPermission by UiPrefs.showPermission.collectAsStateWithLifecycle()
                    val showModel by UiPrefs.showModel.collectAsStateWithLifecycle()
                    SettingsRow(title = "显示权限选择") {
                        androidx.compose.material3.Switch(showPermission, UiPrefs::setShowPermission)
                    }
                    SettingsRow(title = "显示模型选择") {
                        androidx.compose.material3.Switch(showModel, UiPrefs::setShowModel)
                    }
                    val showContext by UiPrefs.showContextMeter.collectAsStateWithLifecycle()
                    SettingsRow(title = "显示上下文占用") {
                        androidx.compose.material3.Switch(
                            checked = showContext,
                            onCheckedChange = UiPrefs::setShowContextMeter,
                        )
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
    if (showShortcutDialog) {
        ShortcutDialog(onDismiss = { showShortcutDialog = false })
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

/** 通用下拉选择（§1 General 右控件）：36dp 行 + DropdownMenu，options = 值 to 标签；onOpen 在展开时触发（如拉目录）。 */
@Composable
private fun <T> MenuSelector(
    currentLabel: String,
    contentDescription: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    onOpen: () -> Unit = {},
) {
    val c = DshTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable {
                    onOpen()
                    open = true
                }
                .padding(horizontal = 10.dp)
                .semantics { this.contentDescription = contentDescription },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(currentLabel, fontSize = 12.sp, color = c.labelSecondary, maxLines = 1)
            DshIcon(DshIcons.More, contentDescription = null, tint = c.labelTertiary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.bgLayer) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label, fontSize = 12.sp, color = c.labelPrimary) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

/** 字号大小步进器（§1 font-size）：− / 数字 / +，范围 UiPrefs.FONT_MIN–FONT_MAX，控件高 36dp。 */
@Composable
private fun FontSizeStepper(size: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.hover),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "−",
            fontSize = 16.sp,
            color = if (size > UiPrefs.FONT_MIN) c.labelPrimary else c.labelTertiary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = size > UiPrefs.FONT_MIN, onClick = onMinus)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
        Text(
            "$size",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = c.labelPrimary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Text(
            "+",
            fontSize = 16.sp,
            color = if (size < UiPrefs.FONT_MAX) c.labelPrimary else c.labelTertiary,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = size < UiPrefs.FONT_MAX, onClick = onPlus)
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/** 默认权限模式当前值文案：空 = 不预设；目录未含该 id 时回显原始值（避免空白）。 */
private fun permissionLabel(presetId: String, options: List<cloud.chii.dshmobile.data.PresetOptionUi>?): String {
    if (presetId.isBlank()) return "不预设"
    return options.orEmpty().firstOrNull { it.value == presetId }?.let { presetDisplayName(it) } ?: presetId
}

/**
 * 快捷键对话框（§1 shortcuts）：只列 App 实际支持的物理键盘行为
 * （Composer 输入框 onPreviewKeyEvent：仅斜杠命令菜单处理 ↑/↓/Enter/Esc）；
 * 未实现的行为（如 Enter 发送）不列出，不编造。
 */
@Composable
private fun ShortcutDialog(onDismiss: () -> Unit) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("快捷键", color = c.labelPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "↑ / ↓" to "斜杠命令菜单：移动高亮",
                    "Enter" to "斜杠命令菜单：执行高亮命令",
                    "Esc" to "斜杠命令菜单：关闭菜单",
                ).forEach { (key, desc) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            key,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.labelPrimary,
                            modifier = Modifier.width(72.dp),
                        )
                        Text(desc, fontSize = 12.sp, color = c.labelSecondary)
                    }
                }
                Text(
                    "以上为当前版本实际支持的按键操作（输入框物理键盘）；Enter 发送等尚不支持。",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = c.labelTertiary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = c.brandPrimary) }
        },
        containerColor = c.bgLayer,
    )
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

/**
 * 工作步骤展示档位中文名（四档，对标原生 settings 文案：Compact/Standard/Detailed/Verbose）。
 * 与 [presentationPolicyOf] 的四个开关一一对应，勿单独改名。
 */
private fun stepDetailLabel(mode: UiPrefs.StepDetail): String = when (mode) {
    UiPrefs.StepDetail.Concise -> "简洁"
    UiPrefs.StepDetail.Standard -> "标准"
    UiPrefs.StepDetail.Detailed -> "详细"
    UiPrefs.StepDetail.Verbose -> "冗长"
}
