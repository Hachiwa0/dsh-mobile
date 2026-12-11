package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.store.ScheduleRules
import cloud.chii.dshmobile.store.ScheduleTask
import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.ui.icons.DshIcon
import cloud.chii.dshmobile.ui.icons.DshIcons
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

// ============================================================================
// 任务 A2「transcript 节点卡片化」（深度对齐指导书批 2）+ A8 乙类降噪视图：
//  - MODEL_RETRY：重试卡（DshIcons.RetryLoop 原生图标 + 第 N 次·原因 ellipsis；
//    同 turn 多次 reducer 聚合为一卡，折叠行「重试 N 次后成功/失败」可展开，对标原生
//    RetryNodeView / conversation-nodes/retry.ts）；
//  - JOB：状态点 + 任务名/kind + 运行时长 + 终态；运行中行尾停止（StopConfirmGate
//    两次点击）；展开 job/follow 等宽输出面板，收起即断流（宿主口，见 ChatNodeHost）；
//  - SUBAGENT_CATALOG：树形 label/name + mode + 相对时间，>3 条折叠「N 个子智能体」，
//    点行经宿主口打开 Subagent 视图；
//  - SCHEDULE：规则摘要（ScheduleRules.summary）+ 状态 + 下次触发
//    （ScheduleRules.nextRunLabel），点开经宿主口跳 schedule 抽屉；
//  - A8 乙：审批 / 目标历史投影层聚合视图（单次不聚合，多条默认折叠）。
// 通用约束：全部 DshIcons 向量图标，禁止 emoji（指导书 A2/A8 验收）。
// ============================================================================

/** 卡片容器：浅底圆角列容器（四张实卡共用，视觉与 DeliverablesCardView 同族）。 */
@Composable
private fun CardShell(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DshRadius.card))
            .background(DshTheme.colors.labelPrimary.copy(alpha = 0.04f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        content()
    }
}

// ---- A2.1 模型重试卡 ----

@Composable
internal fun RetryCardView(card: ChatItem.RetryCard) {
    val c = DshTheme.colors
    // 折叠行文案：单次 → 「模型请求重试（第 N 次）· 原因」；多次 → 「重试 N 次后成功/失败」
    val headline = when {
        card.attempts.size == 1 -> {
            val a = card.attempts.first()
            val nth = a.retry?.let { r -> a.maxRetries?.let { "第 $r/$it 次" } ?: "第 $r 次" } ?: "一次尝试"
            val suffix = a.reason?.let { " · $it" } ?: ""
            "模型请求重试（$nth）$suffix"
        }
        card.settled == true -> "重试 ${card.attempts.size} 次后成功"
        card.settled == false -> "重试 ${card.attempts.size} 次后失败"
        else -> "重试中（已 ${card.attempts.size} 次）"
    }
    // 多次或带原因时展开有信息量；单次无原因不值得展开
    var expanded by rememberSaveable(card.key, card.attempts.size) { mutableStateOf(false) }
    val expandable = card.attempts.size > 1
    CardShell {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = expandable) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DshIcon(DshIcons.RetryLoop, contentDescription = "模型重试", tint = c.labelTertiary)
            Text(
                headline,
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (expanded && expandable) {
            card.attempts.forEachIndexed { i, a ->
                Text(
                    "· ${retryAttemptLabel(i, a)}",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 22.dp, top = 2.dp),
                )
            }
        }
    }
}

/** 单次尝试明细行（展开态）：第 r/max 次 · delay 后 · 原因。 */
internal fun retryAttemptLabel(index: Int, a: ChatItem.RetryAttempt): String {
    val nth = a.retry?.let { r -> a.maxRetries?.let { "第 $r/$it 次" } ?: "第 $r 次" }
        ?: "尝试 ${index + 1}"
    val delay = a.delayMs?.let { " · ${it}ms 后" } ?: ""
    val reason = a.reason?.let { " · $it" } ?: ""
    return "$nth$delay$reason"
}

// ---- A2.2 后台任务卡 ----

/** job 终态/状态点语义色与文案（对齐 JobsPanel.JobLifecycle 口径）。 */
private fun jobStatusMeta(status: String, detail: String?): Pair<Boolean, String> = when (status) {
    "running", "stopping" -> true to "运行中"
    "completed" -> false to (detail?.let { "exit " + it.substringAfter("exit code: ").trim() } ?: "已完成")
    "killed" -> false to "已停止"
    else -> false to (detail ?: "已失败")
}

@Composable
internal fun JobCardView(card: ChatItem.JobCard) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    val (live, terminal) = jobStatusMeta(card.status, card.detail)
    // 运行时长（事件时间差，回放可复现；运行中不显示壁钟时长）
    val duration = if (!live && card.startedAt != null && card.finishedAt != null) {
        val s = ((card.finishedAt - card.startedAt).coerceAtLeast(0)) / 1000
        " · ${s}s"
    } else ""
    // 停止两次点击（复用 domain/SubagentLive.StopConfirmGate：武装 3s，超窗自动解除）
    val stopGate = remember { StopConfirmGate() }
    var stopArmed by remember { mutableStateOf(false) }
    // 武装超窗自动解除（3s 后回落文案，与 StopConfirmGate.DEFAULT_ARM_WINDOW_MS 同窗）
    androidx.compose.runtime.LaunchedEffect(stopArmed) {
        if (stopArmed) {
            kotlinx.coroutines.delay(StopConfirmGate.DEFAULT_ARM_WINDOW_MS)
            stopArmed = false
        }
    }
    // 输出面板展开态：展开/收起经 LaunchedEffect 对齐宿主 follow 流（收起即断流）
    var expanded by rememberSaveable(card.key) { mutableStateOf(false) }
    LaunchedOutputFollow(expanded, card.jobId, host)
    val outputText = host?.jobOutputs?.collectAsState()?.value?.get(card.jobId)
    CardShell {
        Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 状态点：运行中 accent，终态 tertiary / 失败 error
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            live -> c.accent
                            card.status == "completed" -> c.labelTertiary
                            else -> c.error
                        }
                    ),
            )
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    listOfNotNull(card.label, card.kind?.let { "[$it]" }).joinToString(" "),
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelMedium),
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (live) "运行中" else "$terminal$duration",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (live && host != null) {
                // 行尾停止：首击武装（红 + 「再点一次停止」），3s 内再击才 job/kill
                Text(
                    if (stopArmed) "再点一次停止" else "停止",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = if (stopArmed) c.error else c.labelSecondary,
                    modifier = Modifier
                        .clickable {
                            if (stopGate.tap()) {
                                stopArmed = false
                                host.killJob(card.jobId)
                            } else {
                                stopArmed = true
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        // 输出面板：job/follow 流式输出等宽（固定高度、可滚动；收起经宿主口断流）
        if (expanded) {
            Text(
                outputText?.text?.ifBlank { "（暂无输出）" } ?: "（暂无输出）",
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall).copy(fontFamily = FontFamily.Monospace),
                color = c.labelSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(160.dp)
                    .verticalScroll(rememberScrollState()),
            )
            Text(
                "收起输出",
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                color = c.accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickable { expanded = false },
            )
        } else {
            Text(
                "展开输出",
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                color = c.accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickable { expanded = true },
            )
        }
        }
    }
}

/** 展开/收起与宿主输出流对齐（收起即断流，宿主口实现见 ChatScreen/JobTranscriptLive）。 */
@Composable
private fun LaunchedOutputFollow(expanded: Boolean, jobId: String, host: ChatNodeHost?) {
    androidx.compose.runtime.LaunchedEffect(expanded, jobId) {
        if (host == null) return@LaunchedEffect
        if (expanded) host.expandJobOutput(jobId) else host.collapseJobOutput(jobId)
    }
}

// ---- A2.3 子智能体目录卡 ----

/** 相对时间（childCreatedAt → 「N 分钟前」式；纯函数便于单测）。 */
internal fun relativeTime(ms: Long?, now: Long): String {
    if (ms == null || ms <= 0) return ""
    val d = (now - ms).coerceAtLeast(0)
    return when {
        d < 60_000L -> "刚刚"
        d < 3_600_000L -> "${d / 60_000L} 分钟前"
        d < 86_400_000L -> "${d / 3_600_000L} 小时前"
        else -> "${d / 86_400_000L} 天前"
    }
}

@Composable
internal fun SubagentCatalogCardView(card: ChatItem.SubagentCatalogCard) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    // >3 条默认折叠为「N 个子智能体」（指导书 A2.3）
    val collapsed = card.children.size > 3
    var expanded by rememberSaveable(card.key, card.children.size) { mutableStateOf(!collapsed) }
    CardShell {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DshIcon(DshIcons.Subagents, contentDescription = "子智能体", tint = c.labelTertiary)
            Text(
                if (expanded) "子智能体 · ${card.children.size}" else "${card.children.size} 个子智能体",
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelMedium),
                color = c.labelSecondary,
            )
            if (collapsed) {
                Text(
                    if (expanded) "收起" else "展开",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = c.accent,
                    modifier = Modifier.clickable { expanded = !expanded },
                )
            }
        }
        if (expanded) {
            card.children.forEach { child ->
                val title = child.label ?: child.name ?: child.childId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { host?.openSubagent(child.childId) }
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 运行点：目录登记即子会话存在（活态由 Subagent 视图承接），此点为索引标记
                    Box(Modifier.size(6.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.6f)))
                    Text(
                        title,
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    child.mode?.let {
                        Text(it, style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall), color = c.labelTertiary)
                    }
                    Text(
                        relativeTime(child.childCreatedAt, System.currentTimeMillis()),
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.labelTertiary,
                    )
                }
            }
        }
    }
}

// ---- A2.4 定时任务卡 ----

@Composable
internal fun ScheduleCardView(card: ChatItem.ScheduleCard) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    val task: ScheduleTask? = remember(card.scheduleJson) {
        card.scheduleJson?.let {
            runCatching { ScheduleRules.parseTask(Json.parseToJsonElement(it).jsonObject) }.getOrNull()
        }
    }
    CardShell {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { host?.openScheduleDrawer() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DshIcon(DshIcons.ScheduleClock, contentDescription = "定时任务", tint = c.labelTertiary)
            Column(Modifier.weight(1f)) {
                when {
                    task != null -> {
                        Text(
                            "定时任务：${task.title}",
                            style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelMedium),
                            color = c.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 规则摘要（一次性/每日/每周…）+ 状态（启用/暂停/结束）+ 下次触发
                        val status = when (task.status) {
                            "active" -> "启用"
                            "paused" -> "暂停"
                            "ended" -> "结束"
                            else -> task.status
                        }
                        Text(
                            "${ScheduleRules.summary(task)} · $status · 下次 ${ScheduleRules.nextRunLabel(task.scheduledAt)}",
                            style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                            color = c.labelTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    card.operation == "delete" -> SmallCardText("定时任务已删除")
                    card.operation == "dispatch" -> SmallCardText("定时任务已触发")
                    else -> SmallCardText("定时任务变更：${card.operation}")
                }
            }
            Text(
                "查看",
                style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                color = c.accent,
            )
        }
    }
}

@Composable
private fun SmallCardText(text: String) {
    Text(
        text,
        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
        color = DshTheme.colors.labelSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// ---- A8 乙类：审批 / 目标历史聚合视图 ----

/** 审批记录（谁批准了什么）：单条直排一行；连续多条（投影层 ApprovalGroup）默认折叠。 */
@Composable
internal fun ApprovalRecordsView(item: ChatItem) {
    val c = DshTheme.colors
    when (item) {
        is ChatItem.ApprovalGroup -> {
            var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth()) {
                Text(
                    if (expanded) "审批记录 · ${item.rows.size} 条（收起）" else "审批记录 ${item.rows.size} 条",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = c.accent,
                    modifier = Modifier.clickable { expanded = !expanded },
                )
                if (expanded) item.rows.forEach { row ->
                    Text(
                        row.text,
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.labelTertiary,
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                    )
                }
            }
        }
        is ChatItem.NoteRow -> Text(
            item.text,
            style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
            color = c.labelTertiary,
        )
        else -> {}
    }
}

/** 目标变更历史：单次 goalNoteText 直排；连续多次默认折叠「目标变更 N 次」。 */
@Composable
internal fun GoalHistoryView(item: ChatItem) {
    val c = DshTheme.colors
    when (item) {
        is ChatItem.GoalGroup -> {
            var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth()) {
                Text(
                    if (expanded) "目标变更 · ${item.rows.size} 次（收起）" else "目标变更 ${item.rows.size} 次",
                    style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                    color = c.accent,
                    modifier = Modifier.clickable { expanded = !expanded },
                )
                if (expanded) item.rows.forEach { row ->
                    Text(
                        goalNoteText(row),
                        style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
                        color = c.labelTertiary,
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                    )
                }
            }
        }
        is ChatItem.GoalRow -> Text(
            goalNoteText(item),
            style = cloud.chii.dshmobile.design.dshContentStyle(MaterialTheme.typography.labelSmall),
            color = c.labelTertiary,
        )
        else -> {}
    }
}
