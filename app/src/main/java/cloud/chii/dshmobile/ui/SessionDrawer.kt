package cloud.chii.dshmobile.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.CrashHook
import cloud.chii.dshmobile.SearchView
import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.pressScale
import cloud.chii.dshmobile.feature.glm.GlmExperimentDialog
import cloud.chii.dshmobile.domain.DirectoryView
import cloud.chii.dshmobile.domain.SessionGroup
import cloud.chii.dshmobile.domain.displayTitle
import cloud.chii.dshmobile.domain.pendingLabel
import cloud.chii.dshmobile.domain.relativeTime

/**
 * 半屏会话抽屉（结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））。
 * v0.6.0 全屏 SessionListScreen 的完整目录 UI 移植：
 *  - 组头折叠 / 搜索框（防抖 300ms，本地 + session/search 合并）/ 长按菜单（置顶/重命名/归档/复制）/
 *    状态徽标（等待审批 > 运行中/子智能体 > 已完成 > 空闲）/ 新会话按钮（搜索框旁）；
 *  - 半屏宽度适配：行高不变、搜索框占满宽、组头缩进收紧、model 标签列去掉；
 *  - 底部功能行：权限（PermissionPresetSheet，fix-picker 契约）+ GLM Key（输入对话框）；
 *  - 打开抽屉即触发一次权限目录加载（VM 内幂等，失败静默）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SessionDrawer(
    vm: AppViewModel,
    onOpenSession: (String) -> Unit,
    onNewSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val directory by vm.directory.collectAsStateWithLifecycle()
    val search by vm.searchState.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val pinnedIds by vm.pinnedSessionIds.collectAsStateWithLifecycle()
    val archivedIds by vm.archivedSessionIds.collectAsStateWithLifecycle()
    val childRunning by vm.childRunningCounts.collectAsStateWithLifecycle()
    val pendingBySession by vm.pendingBySession.collectAsStateWithLifecycle()
    val completed by vm.completedUnread.collectAsStateWithLifecycle()
    val loading by vm.sessionsLoading.collectAsStateWithLifecycle()
    val error by vm.sessionsError.collectAsStateWithLifecycle()
    val permissionOptions by vm.permissionOptions.collectAsStateWithLifecycle()
    val permissionCurrent by vm.permissionCurrent.collectAsStateWithLifecycle()
    val permissionLoading by vm.permissionLoading.collectAsStateWithLifecycle()
    val permissionError by vm.permissionError.collectAsStateWithLifecycle()
    val glmExperimentEnabled by vm.glmExperimentEnabled.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showPermissionSheet by remember { mutableStateOf(false) }
    var showExperimentDialog by remember { mutableStateOf(false) }
    // T3.2：崩溃日志导出（文件列表在打开对话框时枚举一次；清空后刷新）
    val context = LocalContext.current
    var showCrashDialog by remember { mutableStateOf(false) }
    var crashFiles by remember { mutableStateOf<List<java.io.File>>(emptyList()) }

    // 打开抽屉（组合建立）即加载权限目录一次（VM 幂等；失败静默）
    LaunchedEffect(Unit) { vm.loadPermissions() }

    // A5 防抖 300ms：query 停变 300ms 后触发（本地 + session/search 合并在 VM）
    LaunchedEffect(query) {
        if (query.isBlank()) vm.clearSearch()
        else {
            kotlinx.coroutines.delay(300)
            vm.search(query.trim())
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部：搜索框占满宽 + 新会话图标按钮（搜索框旁）
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerSearchField(
                query = query,
                onQuery = { query = it },
                onClear = { query = "" },
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onNewSession) {
                Icon(Icons.Default.Add, contentDescription = "新会话", tint = c.labelPrimary)
            }
        }
        HorizontalDivider(color = c.border)

        Box(Modifier.weight(1f)) {
            PullToRefreshBox(
                isRefreshing = loading,
                onRefresh = { vm.refreshSessions() },
                modifier = Modifier.fillMaxSize(),
            ) {
                val searching = query.isNotBlank() && search != null
                when {
                    searching -> DrawerSearchResults(
                        search = search!!,
                        pendingBySession = pendingBySession,
                        childRunningCounts = childRunning,
                        completedUnread = completed,
                        onOpen = onOpenSession,
                    )
                    directory.groups.isEmpty() && !loading -> DrawerEmptyState(error = error)
                    else -> DrawerGroupedList(
                        directory = directory,
                        pinnedIds = pinnedIds,
                        archivedIds = archivedIds,
                        childRunningCounts = childRunning,
                        pendingBySession = pendingBySession,
                        completedUnread = completed,
                        onOpen = onOpenSession,
                        onPin = { vm.setPinned(it, true) },
                        onUnpin = { vm.setPinned(it, false) },
                        onArchive = { vm.setArchived(it, true) },
                        onUnarchive = { vm.setArchived(it, false) },
                        onRenameRequest = { sid, title -> renameTarget = sid to title },
                    )
                }
            }
        }

        // 审查修复 A4：已归档折叠区——归档行默认隐藏后，取消归档原本无任何入口
        // （对标原生 archivedFilter='only' 的恢复路径；归档行灰显不可打开）
        DrawerArchivedSection(
            sessions = sessions,
            archivedIds = archivedIds,
            onUnarchive = { vm.setArchived(it, false) },
        )

        // 底部功能行（对标原生侧栏底部）：权限 / GLM Key
        HorizontalDivider(color = c.border)
        DrawerActionRow(
            icon = { Icon(Icons.Outlined.AdminPanelSettings, contentDescription = null, tint = c.labelSecondary, modifier = Modifier.size(20.dp)) },
            label = "权限",
            // 审查修复 A5：当前会话语义（/permission 作用于本会话，不是"新会话默认值"）；
            // 审查修复 Minor18：目录未加载显示"—"，不露机器值
            value = permissionOptions?.firstOrNull { it.value == permissionCurrent }?.name
                ?: permissionCurrent?.takeIf { permissionOptions != null }
                ?: "—",
            onClick = {
                vm.loadPermissions(force = true) // Minor10：失败可重试（幂等 flag 已回滚）
                showPermissionSheet = true
            },
        )
        // T3.2：崩溃日志（时间倒序 ≤20 个；目录无文件显示"无崩溃记录"）
        DrawerActionRow(
            icon = { Icon(Icons.Outlined.BugReport, contentDescription = null, tint = c.labelSecondary, modifier = Modifier.size(20.dp)) },
            label = "崩溃日志",
            value = crashFiles.takeIf { it.isNotEmpty() }?.let { "${it.size} 条" } ?: "无崩溃记录",
            onClick = {
                crashFiles = CrashHook.listCrashFiles(context)
                showCrashDialog = true
            },
        )
        DrawerActionRow(
            icon = { Icon(Icons.Outlined.Science, contentDescription = null, tint = c.labelSecondary, modifier = Modifier.size(20.dp)) },
            label = "实验功能",
            value = if (glmExperimentEnabled) "GLM 额度 开" else "—",
            onClick = { showExperimentDialog = true },
        )
        Spacer(Modifier.height(4.dp))
    }

    if (renameTarget != null) {
        val (sid, currentTitle) = renameTarget!!
        DrawerRenameDialog(
            initial = currentTitle,
            onDismiss = { renameTarget = null },
            onConfirm = { title ->
                vm.renameSession(sid, title)
                renameTarget = null
            },
        )
    }

    // 权限预设弹层（fix-picker 契约；danger-full-access 确认弹窗在 Sheet 内部处理）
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

    // T5.1（D-GLM）：GLM Key 对话框移入实验功能对话框（feature/glm），默认关闭不出现
    if (showExperimentDialog) {
        GlmExperimentDialog(
            vm = vm,
            onDismiss = { showExperimentDialog = false },
        )
    }

    // T3.2：崩溃日志对话框（条目点击 ACTION_SEND 分享文本；"清空"删全部）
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

// ---- 顶部搜索框（占满可用宽；有词时给清除按钮）----

@Composable
private fun DrawerSearchField(query: String, onQuery: (String) -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text("搜索会话", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = c.labelTertiary) },
        trailingIcon = if (query.isNotEmpty()) {
            { IconButton(onClick = onClear) { Icon(Icons.Default.Close, contentDescription = "清除搜索", tint = c.labelTertiary) } }
        } else null,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = c.brandPrimary,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

// ---- 分组列表（组头折叠 + 会话行；组头缩进收紧适配半屏）----

@Composable
private fun DrawerGroupedList(
    directory: DirectoryView,
    pinnedIds: Set<String>,
    archivedIds: Set<String>,
    childRunningCounts: Map<String, Int>,
    pendingBySession: Map<String, String>,
    completedUnread: Set<String>,
    onOpen: (String) -> Unit,
    onPin: (String) -> Unit,
    onUnpin: (String) -> Unit,
    onArchive: (String) -> Unit,
    onUnarchive: (String) -> Unit,
    onRenameRequest: (String, String) -> Unit,
) {
    val c = DshTheme.colors
    // 展开/折叠是视图态（组 key → 展开?；默认展开，同 Web 浏览器）
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    // 相对时间的 30s 心跳
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        for (group in directory.groups) {
            item(key = "group:" + group.key) {
                val containsCurrent = directory.currentSessionId != null &&
                    group.sessions.any { it.sessionId == directory.currentSessionId }
                DrawerGroupHeaderRow(
                    group = group,
                    expanded = expanded[group.key] ?: true,
                    containsCurrent = containsCurrent,
                    onToggle = { expanded[group.key] = !(expanded[group.key] ?: true) },
                )
            }
            if (expanded[group.key] ?: true) {
                items(group.sessions, key = { it.sessionId }) { s ->
                    DrawerSessionRow(
                        s = s,
                        nowMs = nowMs,
                        isCurrent = s.sessionId == directory.currentSessionId,
                        pinned = s.sessionId in pinnedIds,
                        archived = s.sessionId in archivedIds,
                        pendingKind = pendingBySession[s.sessionId],
                        childRunning = childRunningCounts[s.sessionId] ?: 0,
                        completed = s.sessionId in completedUnread,
                        onOpen = { onOpen(s.sessionId) },
                        onPin = { onPin(s.sessionId) },
                        onUnpin = { onUnpin(s.sessionId) },
                        onArchive = { onArchive(s.sessionId) },
                        onUnarchive = { onUnarchive(s.sessionId) },
                        onRenameRequest = { onRenameRequest(s.sessionId, displayTitle(s)) },
                    )
                    Box(
                        Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp)
                            .background(c.border),
                    )
                }
            }
        }
    }
}

/** 组头行：展开/折叠箭头 + 组名（当前组 brand 高亮）+ 会话数；半屏适配缩进收紧（12dp → 8dp）。 */
@Composable
private fun DrawerGroupHeaderRow(group: SessionGroup, expanded: Boolean, containsCurrent: Boolean, onToggle: () -> Unit) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (containsCurrent) c.sidebarActive else Color.Transparent)
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = if (expanded) "折叠" else "展开",
            tint = if (containsCurrent) c.brand else c.labelTertiary,
            modifier = Modifier
                .size(16.dp)
                .rotate(if (expanded) 0f else -90f), // 折叠 → 指右
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = group.title,
            style = MaterialTheme.typography.labelMedium,
            color = if (containsCurrent) c.brand else c.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${group.sessions.size}",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
    }
}

// ---- 会话行（状态点 + 标题 + 相对时间 + 尾部徽标 + 长按菜单；行高不变，model 标签列去掉）----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerSessionRow(
    s: SessionSummary,
    nowMs: Long,
    isCurrent: Boolean,
    pinned: Boolean,
    archived: Boolean,
    pendingKind: String?,
    childRunning: Int,
    completed: Boolean,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onUnpin: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit,
    onRenameRequest: () -> Unit,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    // 行状态（Rows.tsx sessionStatuses 优先级）：pending > running/子智能体 > completed > idle
    val dotColor = when {
        pendingKind != null -> c.warn
        s.running || childRunning > 0 -> c.done
        completed -> c.success
        else -> c.labelTertiary
    }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isCurrent) c.hover else Color.Transparent) // 当前行微高亮（§6.2 hover）
                .pressScale(interaction) // §7.1 pressScale 0.97
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onOpen,
                    onLongClick = { menuOpen = true }, // A6 长按菜单
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (s.blank) "新会话" else displayTitle(s), // blank 行本地化（同 Web row.newSession）
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = relativeTime(s.updatedAt, nowMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                    s.usage?.cacheHitPercent?.let {
                        Text(
                            text = "缓存 %.0f%%".format(java.util.Locale.US, it),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelTertiary,
                        )
                    }
                    s.usage?.let {
                        Text(
                            text = "↗ ${cloud.chii.dshmobile.ui.components.formatTokens(it.totalTokens)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelTertiary,
                        )
                    }
                    // 半屏适配：model 标签列去掉（宽度让给标题与徽标）
                }
            }
            // 尾部徽标列（A6/A7/A8/A10）
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pendingKind != null) {
                    Text(
                        text = pendingLabel(pendingKind) ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.warn,
                    )
                }
                if (childRunning > 0) {
                    Text(
                        text = "$childRunning 个子智能体",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.done,
                    )
                }
                // 对标 Rows.tsx：completed 只在 pending/running/子智能体全空时展示
                if (completed && pendingKind == null && !s.running && childRunning == 0) {
                    Text(
                        text = "已完成",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.success,
                    )
                }
                if (pinned) DrawerPinIcon(color = c.labelSecondary) // A6 置顶图钉
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(if (pinned) "取消置顶" else "置顶会话", color = c.labelPrimary) },
                onClick = { menuOpen = false; if (pinned) onUnpin() else onPin() },
            )
            DropdownMenuItem(
                text = { Text("重命名", color = c.labelPrimary) },
                onClick = { menuOpen = false; onRenameRequest() },
            )
            DropdownMenuItem(
                text = { Text(if (archived) "取消归档" else "归档会话", color = c.labelPrimary) },
                onClick = { menuOpen = false; if (archived) onUnarchive() else onArchive() },
            )
            DropdownMenuItem(
                text = { Text("复制会话 ID", color = c.labelPrimary) },
                onClick = {
                    menuOpen = false
                    clipboard.setText(AnnotatedString(s.sessionId))
                    Toast.makeText(context, "已复制会话 ID", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

// ---- 搜索结果（A5）----

@Composable
private fun DrawerSearchResults(
    search: SearchView,
    pendingBySession: Map<String, String>,
    childRunningCounts: Map<String, Int>,
    completedUnread: Set<String>,
    onOpen: (String) -> Unit,
) {
    val c = DshTheme.colors
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("搜索结果", style = MaterialTheme.typography.labelMedium, color = c.labelSecondary)
            if (search.loading) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = c.brand)
                Text("正在搜索会话历史…", style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
            }
        }
        if (search.hasMore) {
            Text(
                text = "仅显示前 ${search.rows.size} 条结果，请缩小搜索范围。",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        if (search.rows.isEmpty() && !search.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("无匹配会话", style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(search.rows, key = { it.sessionId }) { row ->
                DrawerSearchRowItem(
                    row = row,
                    pendingKind = pendingBySession[row.sessionId],
                    childRunning = childRunningCounts[row.sessionId] ?: 0,
                    completed = row.sessionId in completedUnread,
                    onOpen = { onOpen(row.sessionId) },
                )
                Box(
                    Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp)
                        .background(c.border),
                )
            }
        }
    }
}

@Composable
private fun DrawerSearchRowItem(
    row: cloud.chii.dshmobile.domain.SearchRow,
    pendingKind: String?,
    childRunning: Int,
    completed: Boolean,
    onOpen: () -> Unit,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val dotColor = when {
        pendingKind != null -> c.warn
        childRunning > 0 -> c.done
        completed -> c.success
        else -> c.labelTertiary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = row.groupLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pendingKind != null) {
                    Text(pendingLabel(pendingKind) ?: "", style = MaterialTheme.typography.labelSmall, color = c.warn)
                }
                if (childRunning > 0) {
                    Text("$childRunning 个子智能体", style = MaterialTheme.typography.labelSmall, color = c.done)
                }
            }
            row.snippet?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---- 已归档折叠区（审查修复 A4：归档行的唯一恢复入口）----

@Composable
private fun DrawerArchivedSection(
    sessions: List<cloud.chii.dshmobile.data.SessionSummary>,
    archivedIds: Set<String>,
    onUnarchive: (String) -> Unit,
) {
    if (archivedIds.isEmpty()) return
    val c = DshTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val archived = sessions.filter { it.sessionId in archivedIds }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = c.labelTertiary,
                modifier = Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "已归档 (${archived.size})",
                style = MaterialTheme.typography.labelMedium,
                color = c.labelTertiary,
            )
        }
        if (expanded) {
            archived.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = s.title?.ifBlank { null } ?: "未命名会话",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "取消归档",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onUnarchive(s.sessionId) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

// ---- 底部功能行（权限 / GLM Key）----

@Composable
private fun DrawerActionRow(
    icon: @Composable () -> Unit,
    label: String,
    value: String?,
    onClick: () -> Unit,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            modifier = Modifier.weight(1f),
        )
        value?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = c.labelTertiary,
            modifier = Modifier.size(16.dp).rotate(-90f), // 指右的进入箭头
        )
    }
}

// ---- 空态 / 重命名 / GLM Key 对话框 / 图钉 ----

@Composable
private fun DrawerEmptyState(error: String?) {
    val c = DshTheme.colors
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = error ?: "还没有会话",
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
    }
}

@Composable
private fun DrawerRenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val c = DshTheme.colors
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名会话", color = c.labelPrimary) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    cursorColor = c.brandPrimary,
                    focusedBorderColor = c.brandPrimary,
                    unfocusedBorderColor = c.border,
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text.trim()) },
                enabled = text.isNotBlank(),
            ) { Text("确定", color = if (text.isNotBlank()) c.brandPrimary else c.labelTertiary) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = c.labelSecondary) }
        },
        containerColor = c.bgLayer,
    )
}

/** GLM Key 输入对话框已移至 feature/glm/GlmExperimentDialog.kt（T5.1，决策 D-GLM）。 */

// ---- T3.2：崩溃日志对话框（列表条目=文件名+大小，点击分享；"清空"删全部）----

@Composable
private fun CrashLogDialog(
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

// ---- 置顶图钉（core 图标集无 PushPin，Canvas 画 12dp 小钉）----

@Composable
private fun DrawerPinIcon(color: Color, size: Dp = 12.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // 钉帽
        drawCircle(color, radius = w * 0.30f, center = Offset(w * 0.5f, h * 0.28f))
        // 钉肩（三角）
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.40f)
            lineTo(w * 0.86f, h * 0.40f)
            lineTo(w * 0.5f, h * 0.66f)
            close()
        }
        drawPath(path, color)
        // 针杆
        drawLine(color, Offset(w * 0.5f, h * 0.66f), Offset(w * 0.5f, h * 0.96f), strokeWidth = w * 0.10f)
    }
}
