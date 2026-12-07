package cloud.chii.dshmobile.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.LiveProcess
import cloud.chii.dshmobile.domain.ProcessActivity
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.liveProcessOf
import cloud.chii.dshmobile.domain.processActivityOf
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.store.UiPrefs
import kotlinx.coroutines.delay

/**
 * 对话过程指示组件（B1-B5，对标原生 dsh-client-ui-chat）：
 *  - [LiveProcessRail]：流式活动状态行（对标 ChatGroupSeat.tsx ProcessGroupHeader 的运行中标题）；
 *  - [ProcessGroupRow]：回合完成折叠组（对标 TurnProcessNodeView + 关闭态 ProcessGroupHeader）；
 *  - [CommandRowView]：/compact 等命令行（对标 CommandNodeView / CompactionCommandCard）；
 *  - [CompactionMarkerRow]：上下文压缩标记（对标 CompactionItem.tsx）；
 *  - [TriggerLine]：回合触发来源行（对标 TurnTriggerNodeView.tsx）。
 *
 * 图标对齐（卡4 复核）：活动图标逐条对照原生 PROCESS_ICONS（ChatGroupSeat.tsx:38-54）
 * 更正为 Psychology/FolderOpen/Search/Edit/Api/Code/Public/Language/Groups/Assignment/
 * HelpOutline/AutoAwesome；命令行/压缩标记用 Bolt/Compress。
 */

private const val PROCESS_TITLE_MINIMUM_MS = 150L

/** 与 Messages.kt 同款 4dp 小圆角（该常量为文件私有，此处独立声明）。 */
private val DshRadiusSm = 4.dp

/**
 * 每条活动标题最短显示 150ms 再切换（PROCESS_TITLE_MINIMUM_MS，ChatGroupSeat.tsx:28）：
 * remember 记 displayed+displayedAt，LaunchedEffect delay 补齐剩余时间；帧闸纪律——
 * 不用 withFrameNanos（主线程 dispatcher 无 clock），只 delay。
 */
@Composable
private fun rememberStableLiveProcess(desired: LiveProcess): LiveProcess {
    var displayed by remember { mutableStateOf(desired) }
    var displayedAtMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(desired) {
        if (desired == displayed) return@LaunchedEffect
        val remaining = PROCESS_TITLE_MINIMUM_MS - (System.currentTimeMillis() - displayedAtMs)
        if (remaining > 0) delay(remaining)
        displayed = desired
        displayedAtMs = System.currentTimeMillis()
    }
    return displayed
}

/** shimmer 透明度（0.35↔1.0，650ms 线性循环）：Animatable+LaunchedEffect，不用 infiniteTransition。 */
@Composable
private fun rememberShimmerAlpha(): Float {
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        while (true) {
            alpha.animateTo(0.35f, tween(durationMillis = 650, easing = LinearEasing))
            alpha.animateTo(1f, tween(durationMillis = 650, easing = LinearEasing))
        }
    }
    return alpha.value
}

/**
 * 活动类别 → 14dp 图标（卡4 逐条对照原生 PROCESS_ICONS，ChatGroupSeat.tsx:38-54；
 * 原生图标 → Material extended 等价）：
 *  - thinking  ← IconThinkOutlineRegular        → Psychology
 *  - read/readImage/webFetch ← IconBrowseOutlineRegular → FolderOpen / Language（浏览类）
 *  - search    ← IconSearchOutlineRegular       → Search
 *  - edit/write← IconEditOutlineRegular         → Edit（原生 write 与 edit 同图标）
 *  - commands  ← IconApiOutlineRegular          → Api（不是 Terminal——原生运行命令用 API 插头图标）
 *  - code      ← IconCodeOutlineRegular         → Code
 *  - webSearch ← IconGlobeOutlineRegular        → Public（地球）
 *  - subagents ← IconAgentPresetOutlineRegular  → Groups
 *  - plan      ← IconPlanOutlineRegular         → Assignment（规范 §3 已登记）
 *  - questions ← IconQuestionOutlineRegular     → HelpOutline
 *  - tools     ← IconSparkleRegular             → AutoAwesome
 * 尺寸：原生 thinking/commands/webSearch/plan/questions 用默认 16px、其余 14px
 * （ChatGroupSeat.tsx:38-54 size 属性）；安卓统一 14dp 展示（调用点统一传 14.dp）。
 */
internal fun processActivityIcon(activity: ProcessActivity): ImageVector = when (activity) {
    ProcessActivity.Thinking -> Icons.Outlined.Psychology
    ProcessActivity.Read, ProcessActivity.ReadImage -> Icons.Outlined.FolderOpen
    ProcessActivity.Search -> Icons.Outlined.Search
    ProcessActivity.Write, ProcessActivity.Edit -> Icons.Outlined.Edit
    ProcessActivity.Commands -> Icons.Outlined.Api
    ProcessActivity.Code -> Icons.Outlined.Code
    ProcessActivity.WebSearch -> Icons.Outlined.Public
    ProcessActivity.WebFetch -> Icons.Outlined.Language
    ProcessActivity.Subagents -> Icons.Outlined.Groups
    ProcessActivity.Plan -> Icons.Outlined.Assignment
    ProcessActivity.Questions -> Icons.Outlined.HelpOutline
    ProcessActivity.Tools -> Icons.Outlined.AutoAwesome
}

/**
 * 流式活动状态行（B1/B2，P0）：「图标 正在xxx · detail」+ shimmer。
 * detail：运行工具 → arguments JSON 按键优先级提取；无运行工具 → 最后一段 reasoning 尾段。
 * 卡4：ui_step_detail=简洁（Concise）时隐藏 detail——对标原生 liveProcessDetail 策略
 * （presentation-policy.ts:25-33：compact 档 detail 关闭，standard/detailed 档开启）；
 * 与工具行 ExpandableToolRow 的 detail 开关互不影响（折叠组的组头 detail 只来自本行）。
 */
@Composable
fun LiveProcessRail(tail: TailState, modifier: Modifier = Modifier) {
    // desired 每帧重算（纯函数，便宜）；展示端经 150ms 防抖稳定
    val desired = liveProcessOf(tail.runningToolName, tail.runningToolArgsSoFar, tail.lastReasoningTail)
    val displayed = rememberStableLiveProcess(desired)
    // ui_step_detail 读取（原生 liveProcessDetail 策略的安卓映射：仅简洁档关闭）
    val detailOn = UiPrefs.stepDetail.collectAsStateWithLifecycle().value != UiPrefs.StepDetail.Concise
    val c = DshTheme.colors
    val shimmer = rememberShimmerAlpha()
    val tint = c.labelSecondary.copy(alpha = shimmer)
    // 运行态行精确格式（原生 ChatGroupSeat.tsx:114）：`${label} · ${detail}`，分隔符「 · 」
    //（locale.ts:171 message.turnProcess.separator）；detail 为空时只出 label
    val title = displayed.label +
        (if (detailOn && displayed.detail.isNotEmpty()) " · ${displayed.detail}" else "")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = processActivityIcon(displayed.activity),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 类别计数 top-1（次数降序、并列保持首现顺序；对标 ProcessGroupHeader 关闭态 activity）。 */
internal fun topProcessActivity(toolNames: List<String>): ProcessActivity {
    val counts = LinkedHashMap<ProcessActivity, Int>()
    for (n in toolNames) {
        val k = processActivityOf(n)
        counts[k] = (counts[k] ?: 0) + 1
    }
    return counts.entries.sortedByDescending { it.value }.firstOrNull()?.key ?: ProcessActivity.Thinking
}

/**
 * 回合完成折叠组（B3 + 卡4）：折叠行=图标+chevron+标题（「已停止/处理失败/已读取文件并执行了
 * 命令，用时 X秒」式），点行展开/收起原工具行；aborted/interrupted/error 回合默认展开
 * （对标 ChatGroupSeat alwaysOpen）。展开态按 turn 号 remember，不以内容为 key。
 * 卡4 对齐点：
 *  - chevron：原生收起=向下 ChevronDown、展开=向上 ChevronUp（ChatGroupSeat.tsx:121-123），
 *    不再用右向箭头旋转；chevron 位于活动图标之后（原生 leading 顺序同）；
 *  - [ChatItem.ProcessGroup.expandable]=false（ui_step_reply_filter=仅摘要）：点行无效，
 *    只剩 done-title 行、无 chevron；
 *  - 展开态先补显折进组的助手回复 Text 块（foldedReplies=final 折进来的回复，展开可见
 *    ——对标原生展开显示全部成员），再列工具行。
 */
@Composable
fun ProcessGroupRow(group: ChatItem.ProcessGroup, modifier: Modifier = Modifier) {
    var expanded by remember(group.turn) { mutableStateOf(group.autoExpand) }
    val c = DshTheme.colors
    val activity = remember(group.turn) { topProcessActivity(group.items.map { it.name }) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .clickable(enabled = group.expandable) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(processActivityIcon(activity), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            if (group.expandable) {
                Icon(
                    // 卡4：原生 chevron 方向——收起向下 / 展开向上（ChatGroupSeat.tsx:121-123）
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = c.labelTertiary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = group.title,
                style = MaterialTheme.typography.labelMedium,
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (expanded) {
            // 卡4：折进组的助手回复（FinalOnly/Summary 档 foldTurn 搬入）——只补显 Text 块
            //（reasoning 在原生折叠面同样隐藏，AssistantNodeView.tsx reasoningHidden 口径）
            group.replies.forEach { reply ->
                reply.blocks.filterIsInstance<cloud.chii.dshmobile.model.ContentBlock.Text>()
                    .forEach { block ->
                        MarkdownText(
                            text = block.text,
                            modifier = Modifier.padding(start = 2.dp, top = 4.dp),
                        )
                    }
            }
            group.items.forEach { tr ->
                ToolResultRow(item = tr, modifier = Modifier.padding(start = 2.dp, top = 2.dp))
            }
        }
    }
}

/** trigger kind → 小图标（近似映射；对标 turn-trigger.ts 的 source-family 图标语义）。 */
private fun triggerIcon(kind: String?): ImageVector = when (kind) {
    "goal" -> Icons.Filled.PlayArrow
    "schedule" -> Icons.Filled.DateRange
    "agent-message", "team-message" -> Icons.Filled.Email
    "job" -> Icons.Filled.Notifications
    "subagent", "subagent-settled" -> Icons.Filled.Person
    else -> Icons.Filled.Refresh
}

/**
 * 命令行（B4）：图标+命令名+状态。running：compact→shimmer「正在压缩…」，其余→「执行中…」；
 * done：成功显示 done.text（缺省「已完成」），失败「命令失败」（text 拼接展示）。
 * 点行展开 args 原文与 outcome 文本。
 */
@Composable
fun CommandRowView(item: ChatItem.CommandRow, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val c = DshTheme.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Bolt, null, tint = c.accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelMedium,
                color = c.labelPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            val statusText = when {
                item.running -> if (item.name == "compact") "正在压缩…" else "执行中…"
                item.success == true -> item.outcomeText?.takeIf { it.isNotBlank() } ?: "已完成"
                else -> "命令失败"
            }
            if (item.running) {
                // shimmer 运行态（对标 CompactionCommandCard 的 TextShimmer）
                val shimmer = rememberShimmerAlpha()
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary.copy(alpha = shimmer),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                val statusColor = if (item.success == true) c.success else c.error
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (expanded) {
            Surface(
                color = c.codeBlockBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .fillMaxWidth(),
            ) {
                Column {
                    item.args?.takeIf { it.isNotBlank() }?.let { args ->
                        DetailHeader("args") { clipboard.setText(androidx.compose.ui.text.AnnotatedString(args)) }
                        Text(
                            text = args,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = c.labelPrimary,
                            modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth(),
                        )
                    }
                    item.outcomeText?.takeIf { it.isNotBlank() }?.let { outcome ->
                        DetailHeader("output") { clipboard.setText(androidx.compose.ui.text.AnnotatedString(outcome)) }
                        Text(
                            text = outcome,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = c.labelPrimary,
                            modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth(),
                        )
                    }
                    if (item.args.isNullOrBlank() && item.outcomeText.isNullOrBlank()) {
                        Text(
                            text = "无详细信息",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelTertiary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 展开区标题行（label + 复制），与 Messages.kt ExpandableToolRow 同形态。 */
@Composable
private fun DetailHeader(label: String, onCopy: () -> Unit) {
    val c = DshTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary, modifier = Modifier.weight(1f))
        Text(
            text = "复制",
            style = MaterialTheme.typography.labelSmall,
            color = c.accent,
            modifier = Modifier.clickable(onClick = onCopy),
        )
    }
}

/**
 * 上下文压缩标记（B4）：图标+「上下文已压缩」+「已压缩 N 条历史记录（约 X tokens）」；
 * 计数缺失（summary 未配对）时降级为无计数版；有摘要时点行展开 Markdown 摘要
 * （对标 CompactionItem.tsx：marker 不替换被压缩的历史行，仅展开看引用摘要）。
 */
@Composable
fun CompactionMarkerRow(item: ChatItem.CompactionMarker, modifier: Modifier = Modifier) {
    val expandable = item.summaryText != null
    var expanded by remember { mutableStateOf(false) }
    val c = DshTheme.colors
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .clickable(enabled = expandable) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Compress, null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            if (expandable) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "收起摘要" else "展开摘要",
                    tint = c.labelTertiary,
                    modifier = Modifier.size(14.dp).rotate(if (expanded) 90f else 0f),
                )
                Spacer(Modifier.width(2.dp))
            }
            Text(
                text = "上下文已压缩",
                style = MaterialTheme.typography.labelMedium,
                color = c.labelPrimary,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            val summary = when {
                item.itemCount != null && item.tokenCount != null ->
                    "已压缩 ${item.itemCount} 条历史记录（约 ${formatTokens(item.tokenCount)} tokens）"
                expandable -> "点击查看压缩摘要"
                else -> ""
            }
            if (summary.isNotEmpty()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        if (expanded && expandable) {
            Surface(
                color = c.codeBlockBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .fillMaxWidth(),
            ) {
                MarkdownText(
                    text = item.summaryText.orEmpty(),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** 回合触发来源行（B5）：小行灰字+小图标，无交互（对标 TurnTriggerNodeView）。A4：label 密钥打码。 */
@Composable
fun TriggerLine(item: ChatItem.TriggerRow, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // A4：展示侧打码（渲染层 only，wire 不变；触发行无"显示原文"交互）
    val masked = remember(item.label, c.codeBlockBg) {
        cloud.chii.dshmobile.ui.components.maskedAnnotated(item.label, maskBg = c.codeBlockBg, maskFg = c.labelPrimary)
    }
    Row(modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(triggerIcon(item.kind), null, tint = c.labelTertiary, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = masked,
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
