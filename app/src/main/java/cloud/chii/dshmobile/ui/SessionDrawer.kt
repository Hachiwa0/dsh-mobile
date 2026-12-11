package cloud.chii.dshmobile.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.R
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.SearchView
import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.pressScale
import cloud.chii.dshmobile.domain.DirectoryView
import cloud.chii.dshmobile.domain.SessionGroup
import cloud.chii.dshmobile.domain.displayTitle
import cloud.chii.dshmobile.domain.pendingLabel
import cloud.chii.dshmobile.domain.relativeTime

/**
 * 半屏会话抽屉（对标原生侧栏，规范 §7 重样式）：
 *  - header 36dp：搜索框 28dp 高（常驻、收窄，带清除钮）+ 28×28 新会话图标钮（AddComment，§3）；
 *  - 会话行 52dp 高（12-06 反馈：32→52dp 降密度）、圆角 md、水平 padding 8dp：StateDot（仅
 *    running/pending/已完成未读渲染，灰色 idle 态不渲染且不留空位）→ 标题 15sp → 尾部
 *    「相对时间 11sp labelTertiary + pin（PushPin 12dp）」；resting 态只留 时间+pin（徽标/缓存读数不再常驻，
 *    状态由行首 StateDot 颜色承载）；行间距 +2dp；长按菜单保持：置顶 / 重命名 / 归档 / 复制会话 ID；
 *  - 组头 36dp（12-06 反馈：32→36dp、11→12sp）；选中/按压底色统一 c.hover（§附 interactive-bg-hover）；
 *  - 已归档折叠区保留（归档行恢复唯一入口）；
 *  - 底部唯一功能行「设置」（Settings 图标，§1）：权限 / 崩溃日志 / GLM 实验功能已迁入
 *    SettingsScreen（ui/SettingsScreen.kt）。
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
    // 任务 0.2：运行态权威覆盖（session/state 的 running）；已拉过快照的会话优先
    val runningOverride by vm.runningOverride.collectAsStateWithLifecycle()
    val completed by vm.completedUnread.collectAsStateWithLifecycle()
    val loading by vm.sessionsLoading.collectAsStateWithLifecycle()
    val error by vm.sessionsError.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    // A5 防抖 300ms：query 停变 300ms 后触发（本地 + session/search 合并在 VM）
    LaunchedEffect(query) {
        if (query.isBlank()) vm.clearSearch()
        else {
            kotlinx.coroutines.delay(300)
            vm.search(query.trim())
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 顶部 header 36dp：搜索框（28dp 收窄）+ 新会话图标钮（C4：水平内边距统一 16dp）
        Row(
            modifier = Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerSearchField(
                query = query,
                onQuery = { query = it },
                onClear = { query = "" },
                modifier = Modifier.weight(1f),
            )
        }
        // 原生侧栏是「整宽的新会话按钮」（SidebarRoot.tsx 的 NewChatOutline），不是一个孤立的小图标钮。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .height(38.dp)
                .clip(RoundedCornerShape(DshRadius.sm))
                .background(c.bgLayer)
                .clickable { onNewSession() }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(painterResource(R.drawable.ic_drawer_new_chat_outline), contentDescription = null, tint = c.labelPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("新会话", style = MaterialTheme.typography.labelLarge, color = c.labelPrimary)
        }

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
                        onOpen = onOpenSession,
                    )
                    directory.groups.isEmpty() && !loading -> DrawerEmptyState(error = error)
                    else -> DrawerGroupedList(
                        directory = directory,
                        pinnedIds = pinnedIds,
                        archivedIds = archivedIds,
                        childRunningCounts = childRunning,
                        pendingBySession = pendingBySession,
                        runningOverride = runningOverride,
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
        DrawerArchivedSection(
            sessions = sessions,
            archivedIds = archivedIds,
            onUnarchive = { vm.setArchived(it, false) },
        )

        // 底部唯一功能行（§1 sidebar.settings）：设置页（C4：去掉多余分隔线，行高对齐 32dp）
        DrawerActionRow(
            label = "设置",
            onClick = { showSettings = true },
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

    // 设置页（§1）：权限 / 崩溃日志 / GLM 实验功能已迁入
    if (showSettings) {
        SettingsScreen(vm = vm, onDismiss = { showSettings = false })
    }
}

// ---- 顶部搜索框（§7：28dp 高收窄；有词时给清除钮）----

@Composable
private fun DrawerSearchField(query: String, onQuery: (String) -> Unit, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(RoundedCornerShape(DshRadius.sm))
            .background(c.hover)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_drawer_search_outline), null, Modifier.size(14.dp), tint = c.labelTertiary)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text("搜索会话", fontSize = 13.sp, lineHeight = 18.sp, color = c.labelTertiary, maxLines = 1)
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, color = c.labelPrimary),
                cursorBrush = SolidColor(c.brandPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                painterResource(R.drawable.ic_drawer_close_fill),
                contentDescription = "清除搜索",
                tint = c.labelTertiary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onClear)
                    .padding(2.dp)
                    .size(14.dp),
            )
        }
    }
}

// ---- 分组列表（组头折叠 + 会话行；§7 行 32dp / 组头 36dp / 无行分隔线）----

@Composable
private fun DrawerGroupedList(
    directory: DirectoryView,
    pinnedIds: Set<String>,
    archivedIds: Set<String>,
    childRunningCounts: Map<String, Int>,
    pendingBySession: Map<String, String>,
    runningOverride: Map<String, Boolean>,
    completedUnread: Set<String>,
    onOpen: (String) -> Unit,
    onPin: (String) -> Unit,
    onUnpin: (String) -> Unit,
    onArchive: (String) -> Unit,
    onUnarchive: (String) -> Unit,
    onRenameRequest: (String, String) -> Unit,
) {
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
                        running = runningOverride[s.sessionId] ?: s.running, // 任务 0.2：session/state 权威优先
                        childRunning = childRunningCounts[s.sessionId] ?: 0,
                        completed = s.sessionId in completedUnread,
                        onOpen = { onOpen(s.sessionId) },
                        onPin = { onPin(s.sessionId) },
                        onUnpin = { onUnpin(s.sessionId) },
                        onArchive = { onArchive(s.sessionId) },
                        onUnarchive = { onUnarchive(s.sessionId) },
                        onRenameRequest = { onRenameRequest(s.sessionId, displayTitle(s)) },
                    )
                }
            }
        }
    }
}

/** 组头行（C4：行高 32dp 对齐、11sp tertiary、去 hover 底杂色；含当前会话时仅箭头 brand 提示）。 */
@Composable
private fun DrawerGroupHeaderRow(group: SessionGroup, expanded: Boolean, containsCurrent: Boolean, onToggle: () -> Unit) {
    val c = DshTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(if (expanded) R.drawable.ic_drawer_folder_open else R.drawable.ic_drawer_folder_close),
            contentDescription = if (expanded) "折叠工作区" else "展开工作区",
            tint = if (containsCurrent) c.brand else c.labelSecondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = group.title,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = c.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "${group.sessions.size}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = c.labelTertiary,
            maxLines = 1,
        )
    }
}

// ---- 会话行（§7：32dp 高、圆角 md、水平 padding 8dp；resting = 时间 10sp + pin）----

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerSessionRow(
    s: SessionSummary,
    nowMs: Long,
    isCurrent: Boolean,
    pinned: Boolean,
    archived: Boolean,
    pendingKind: String?,
    running: Boolean,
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
    // 触感分级（design/Motion.kt 表）：置顶/归档 = LongPress 确认类
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    // U6 字号 delta：抽屉行高与标题字号随设置值联动（design/DshFontDelta.kt）
    val fontDelta = cloud.chii.dshmobile.design.LocalDshFontDelta.current

    // 行状态（Rows.tsx sessionStatuses 优先级）：pending > running/子智能体 > completed > idle
    // 任务 0.2：pending 徽标以 session/state 权威 pendingInput + waterfall 归属合并结果为准
    // （AppViewModel.pendingBySession）；running 已由调用方按权威快照覆盖。
    // 用户反馈 12-06：灰色 idle 态状态点不再渲染；仅保留
    //   - pending（等待审批等）→ warn 橙点
    //   - running / 子智能体运行 → done 绿点
    //   - 已完成未读 → success 绿点
    // 无点时标题行首不留空位（不渲染占位 Spacer，标题直接顶到行首）。
    val showDot = pendingKind != null || running || childRunning > 0 || completed
    val dotColor = when {
        pendingKind != null -> c.warn
        running || childRunning > 0 -> c.done
        else -> c.success
    }

    Box(Modifier.padding(bottom = 2.dp)) { // 用户反馈 12-06：行间距 +2dp，降低列表密度
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height((32 + fontDelta).dp) // 行高随字号 delta 联动（32dp 基准，U6）
                .clip(RoundedCornerShape(DshRadius.md))
                .background(if (isCurrent) c.hover else Color.Transparent) // 选中/按压统一 c.hover（§附）
                .pressScale(interaction) // §7.1 pressScale 0.97
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onOpen,
                    onLongClick = { menuOpen = true }, // A6 长按菜单
                )
                .padding(start = 38.dp, end = 16.dp), // workspace child indentation
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 用户反馈 12-06：灰色 idle 态不渲染状态点，也不留占位（Spacer 一并去掉）
            if (showDot) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = if (s.blank) "新会话" else displayTitle(s), // blank 行本地化（同 Web row.newSession）
                fontSize = (14 + fontDelta).sp, // 字号随 delta 联动（基准 14sp，U6）
                lineHeight = (20 + fontDelta * 1.714f).sp, // 行高按 1.714 比例跟进，不只缩字号
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // pending（等待审批/计划待审/等待回答）→ 橙色小徽标（user 12-06 反馈：resting 行回加，
            // 纯色点不够醒目）；文案同 locales.ts zh。
            if (pendingKind != null) {
                pendingLabel(pendingKind)?.let { label ->
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.warn.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(label, fontSize = 10.sp, lineHeight = 14.sp, color = c.warn, maxLines = 1)
                    }
                }
            }
            // rowResting（§7 默认显示）：相对时间 10sp labelTertiary + pin 指示（C4：短文本也加省略保护）
            Text(
                text = relativeTime(s.updatedAt, nowMs),
                fontSize = 11.sp, // 用户反馈 12-06：相对时间 10→11sp
                lineHeight = 17.sp,
                color = c.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(min = 28.dp),
            )
            if (pinned) {
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_drawer_pin_fill), "已置顶", Modifier.size(14.dp), tint = c.labelSecondary)
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(if (pinned) "取消置顶" else "置顶会话", color = c.labelPrimary) },
                onClick = {
                    menuOpen = false
                    // 触感分级（design/Motion.kt 表）：置顶 = LongPress
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    if (pinned) onUnpin() else onPin()
                },
            )
            DropdownMenuItem(
                text = { Text("重命名", color = c.labelPrimary) },
                onClick = { menuOpen = false; onRenameRequest() },
            )
            DropdownMenuItem(
                text = { Text(if (archived) "取消归档" else "归档会话", color = c.labelPrimary) },
                onClick = {
                    menuOpen = false
                    // 触感分级（design/Motion.kt 表）：归档 = LongPress
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    if (archived) onUnarchive() else onArchive()
                },
            )
            DropdownMenuItem(
                text = { Text("复制会话 ID", color = c.labelPrimary) },
                onClick = {
                    menuOpen = false
                    clipboard.setText(AnnotatedString(s.sessionId))
                    android.widget.Toast.makeText(context, "已复制会话 ID", android.widget.Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

// ---- 搜索结果（A5；§7 行高对齐：32dp、时间 10sp）----

@Composable
private fun DrawerSearchResults(
    search: SearchView,
    onOpen: (String) -> Unit,
) {
    val c = DshTheme.colors
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
                    onOpen = { onOpen(row.sessionId) },
                )
            }
        }
    }
}

@Composable
private fun DrawerSearchRowItem(
    row: cloud.chii.dshmobile.domain.SearchRow,
    onOpen: () -> Unit,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    // U6 字号 delta：搜索结果行与会话行同口径联动
    val fontDelta = cloud.chii.dshmobile.design.LocalDshFontDelta.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height((32 + fontDelta).dp)
            .clip(RoundedCornerShape(DshRadius.md))
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onOpen)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 用户反馈 12-06：搜索结果行同样不渲染灰色状态点，标题顶到行首与会话行对齐
        Text(
            text = row.title,
            fontSize = (15 + fontDelta).sp, // 与会话行同口径随 delta 联动（U6）
            lineHeight = (21 + fontDelta * 1.714f).sp,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = row.groupLabel,
            fontSize = 10.sp,
            lineHeight = 16.sp,
            color = c.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp).widthIn(min = 24.dp),
        )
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
                .height(36.dp)
                .clip(RoundedCornerShape(DshRadius.md))
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_drawer_triangle_right_fill),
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

// ---- 底部功能行（§1 sidebar.settings：设置页唯一入口）----

@Composable
private fun DrawerActionRow(
    label: String,
    onClick: () -> Unit,
) {
    val c = DshTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .pressScale(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_drawer_settings_outline), null, Modifier.size(16.dp), tint = c.labelSecondary)
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painterResource(R.drawable.ic_drawer_chevron_right_outline),
            contentDescription = null,
            tint = c.labelTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

// ---- 空态 / 重命名 ----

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
    androidx.compose.material3.AlertDialog(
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
