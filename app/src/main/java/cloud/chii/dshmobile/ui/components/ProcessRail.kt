package cloud.chii.dshmobile.ui.components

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import cloud.chii.dshmobile.R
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.LiveProcess
import cloud.chii.dshmobile.domain.ProcessActivity
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.liveProcessOf
import cloud.chii.dshmobile.domain.liveToolDetail
import cloud.chii.dshmobile.domain.processActivityOf
import cloud.chii.dshmobile.domain.processDoneLabel
import cloud.chii.dshmobile.domain.processDoneTitle
import cloud.chii.dshmobile.domain.toolTitle
import cloud.chii.dshmobile.domain.processRunningLabel
import cloud.chii.dshmobile.domain.reasoningTailDetail
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.store.UiPrefs
import cloud.chii.dshmobile.store.presentationPolicyOf
import kotlinx.coroutines.delay

/**
 * 对话过程指示组件（B1-B5，对标原生 dsh-client-ui-chat）：
 *  - [LiveProcessRail]：流式活动状态行（对标 ChatGroupSeat.tsx ProcessGroupHeader 的运行中标题）；
 *  - [ProcessGroupRow]：回合完成折叠组（对标 TurnProcessNodeView + 关闭态 ProcessGroupHeader）；
 *  - [CommandRowView]：/compact 等命令行（对标 CommandNodeView / CompactionCommandCard）；
 *  - [CompactionMarkerRow]：上下文压缩标记（对标 CompactionItem.tsx）；
 *  - [TriggerLine]：回合触发来源行（对标 TurnTriggerNodeView.tsx）。
 *
 * 图标对齐（卡4 复核 + 原生素材替换）：活动图标逐条对照原生 PROCESS_ICONS
 * （ChatGroupSeat.tsx:38-54），已全部换成原生 SVG 转制的 VectorDrawable
 * （ic_dsh_*，来源 dsh-web-frontend dist Vw 注册表 / dsh-client-ui-primitives），
 * 不再用 Material 近似图标；命令行/压缩标记按原生 CompactionItem.tsx 与
 * GenericCommandCard.tsx 均用 api-outline（ic_dsh_api，非压缩/闪电类图标）；
 * 触发行图标对照 TRIGGER_ICONS（TurnTriggerNodeView.tsx:14-26）。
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

/**
 * 活动标题 shimmer（对标原生 ProcessGroupHeader 的 TextShimmer）：
 * 高亮色用主题默认 --dsw-alias-label-shimmer（DshColors.labelShimmer，中性灰），
 * 标题颜色继承（非蓝色）；扫光式动画统一由 ShimmerText 实现，不再用 alpha 呼吸。
 */
@Composable
private fun rememberShimmerHighlight(): Color = DshTheme.colors.labelShimmer

/**
 * 活动类别 → 14dp 图标（逐条对照原生 PROCESS_ICONS，ChatGroupSeat.tsx:38-54；
 * 原生图标 → 原生 SVG 转制 VectorDrawable ic_dsh_*，不再是 Material 近似）：
 *  - thinking            ← IconThinkOutlineRegular        → ic_dsh_think
 *  - read/readImage      ← IconBrowseOutlineRegular       → ic_dsh_browse
 *  - webFetch            ← IconBrowseOutlineRegular       → ic_dsh_browse（原生 read/readImage/webFetch 同图标）
 *  - search              ← IconSearchOutlineRegular       → ic_dsh_search
 *  - edit/write          ← IconEditOutlineRegular         → ic_dsh_edit（原生 write 与 edit 同图标）
 *  - commands            ← IconApiOutlineRegular          → ic_dsh_api（原生运行命令用 API 插头图标）
 *  - code                ← IconCodeOutlineRegular         → ic_dsh_code
 *  - webSearch           ← IconGlobeOutlineRegular        → ic_dsh_globe
 *  - subagents           ← IconAgentPresetOutlineRegular  → ic_dsh_agent_preset
 *  - plan                ← IconPlanOutlineRegular         → ic_dsh_plan
 *  - questions           ← IconQuestionOutlineRegular     → ic_dsh_question
 *  - tools               ← IconSparkleRegular             → ic_dsh_sparkle
 * 尺寸：安卓统一 14dp 展示（调用点统一传 14.dp）。
 */
internal fun processActivityIcon(activity: ProcessActivity): Int = when (activity) {
    ProcessActivity.Thinking -> R.drawable.ic_dsh_think
    ProcessActivity.Read, ProcessActivity.ReadImage -> R.drawable.ic_dsh_browse
    ProcessActivity.Search -> R.drawable.ic_dsh_search
    ProcessActivity.Write, ProcessActivity.Edit -> R.drawable.ic_dsh_edit
    ProcessActivity.Commands -> R.drawable.ic_dsh_api
    ProcessActivity.Code -> R.drawable.ic_dsh_code
    ProcessActivity.WebSearch -> R.drawable.ic_dsh_globe
    ProcessActivity.WebFetch -> R.drawable.ic_dsh_browse
    ProcessActivity.Subagents -> R.drawable.ic_dsh_agent_preset
    ProcessActivity.Plan -> R.drawable.ic_dsh_plan
    ProcessActivity.Questions -> R.drawable.ic_dsh_question
    ProcessActivity.Tools -> R.drawable.ic_dsh_sparkle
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
    val detailOn = presentationPolicyOf(UiPrefs.stepDetail.collectAsStateWithLifecycle().value).liveProcessDetail
    val c = DshTheme.colors
    val shimmer = rememberShimmerHighlight()
    val tint = c.labelSecondary
    // 运行态行精确格式（原生 ChatGroupSeat.tsx:114）：`${label} · ${detail}`，分隔符「 · 」
    //（locale.ts:171 message.turnProcess.separator）；detail 为空时只出 label
    val title = displayed.label +
        (if (detailOn && displayed.detail.isNotEmpty()) " · ${displayed.detail}" else "")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(processActivityIcon(displayed.activity)),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        // 运行中步骤标题套扫光 shimmer（对标 ChatGroupSeat.tsx:125-127 的 TextShimmer；
        // 标题继承中性色、高亮为主题默认中性灰）
        ShimmerText(
            text = title,
            base = tint,
            highlight = shimmer,
            active = true,
            style = MaterialTheme.typography.bodyMedium,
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
 * 组内成员行（反馈修复卡 B，对标原生 turn-process 展开态成员行）：
 * 图标 14dp + 标题 + 「 · 」（locale message.turnProcess.separator，空格·空格）+
 * 次要色 detail（labelTertiary）。简洁档（liveProcessDetail=false 口径）不显示 detail。
 */
@Composable
internal fun ProcessMemberRow(
    @androidx.annotation.DrawableRes iconRes: Int,
    title: String,
    detail: String,
    /** 是否显示 detail——由调用方按展示策略决定（工具行=liveProcessDetail，推理行=settledReasoningPreview）。 */
    detailVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val detailOn = detailVisible
    Row(modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(iconRes), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = c.labelPrimary,
            maxLines = 1,
        )
        if (detailOn && detail.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = " · ",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelTertiary,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * 回合完成折叠组（B3 + 卡4）：折叠行=图标+chevron+标题（「已停止/处理失败/已读取文件并执行了
 * 命令，用时 X秒」式），点行展开/收起原工具行；aborted/interrupted/error 回合默认展开
 * （对标 ChatGroupSeat alwaysOpen）。展开态按 turn 号 remember，不以内容为键。
 * 反馈修复卡 3：foldCompletedTurns 档（简洁/标准/详细）已完成回合组收起——成员行
 * （bash/skill/read/search 等工具行）整体隐藏，只显示组标题；展开组才逐条可见。
 * 卡4 对齐点：
 *  - chevron：原生收起=向下 ChevronDown、展开=向上 ChevronUp（ChatGroupSeat.tsx:121-123）；
 *  - [ChatItem.ProcessGroup.expandable]=false（ui_step_reply_filter=仅摘要）：点行无效；
 *  - 展开态：组标题切换为实时活动语（message.stepProcess.* 现在时 +「 · 」+ detail）；
 *    成员行=推理行（think 图标+「思考」+ 尾段 detail，locale message.think）与
 *    工具行（活动图标+完成语+「 · 」+ arguments detail），折进组的回复 Text 块保持 Markdown。
 */
@Composable
fun ProcessGroupRow(group: ChatItem.ProcessGroup, modifier: Modifier = Modifier) {
    var expanded by remember(group.turn) { mutableStateOf(group.autoExpand) }
    val c = DshTheme.colors
    val policy = presentationPolicyOf(UiPrefs.stepDetail.collectAsStateWithLifecycle().value)
    val activity = remember(group.turn, group.items) { topProcessActivity(group.items.map { it.name }) }
    // 组头文案（逐条对齐原生两层揭示）：
    //  - 运行中（closed=false）：原生 turn-process 节点此时**自身不渲染**，屏上只有组头一行
    //    实时活动语 message.stepProcess.<activity>，detail 紧随 liveProcessDetail（ChatGroupSeat.tsx:103-114）；
    //  - 已结束折叠态：原生 TurnProcessNodeView 的标签只有「已完成 / 已完成，用时 X秒」；
    //  - 已结束展开态：原生组头 processTitle(summary)——「已读取文件并执行了命令」这类活动摘要
    //    （step-process.ts:12-30；共用前缀合并成「…并…」）。
    val liveDetail = if (policy.liveProcessDetail) liveToolDetail(group.items.lastOrNull()?.arguments) else ""
    val summary = remember(group.items) { processDoneTitle(group.items.map { it.name }) }
    // 组头文案严格分两类（原生 ChatGroupSeat.tsx:110-114 + TurnProcessNodeView.tsx:27-30）：
    //  - 回合级控制行（control）：只有回合结束后出现，标题「已完成 / 已完成，用时 X秒」；
    //  - 运行段组头：已结算 → 活动摘要（「修改了文件并执行了命令」）；未结算 → 实时活动语。
    val headerTitle = when {
        group.control -> if (expanded) summary else group.title
        group.closed -> summary
        else -> processRunningLabel(activity) + if (liveDetail.isEmpty()) "" else " · $liveDetail"
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .clickable(enabled = group.expandable) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(processActivityIcon(activity)), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            if (group.expandable) {
                Icon(
                    // 卡4：原生 chevron 方向——收起向下 / 展开向上（ChatGroupSeat.tsx:121-123）
                    painter = painterResource(if (expanded) R.drawable.ic_dsh_chevron_up else R.drawable.ic_dsh_chevron_down),
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = c.labelTertiary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            // 运行中的组头套扫光（原生 ChatGroupSeat.tsx:125-127 `<TextShimmer active={!data.closed}>`）
            if (group.closed) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                ShimmerText(
                    text = headerTitle,
                    base = c.labelSecondary,
                    highlight = c.labelShimmer,
                    active = true,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (expanded) {
            // 推理成员（原生 process-groups.ts:158「推理进组」）：think 图标 + 「思考」，
            // detail 跟 settledReasoningPreview（简洁档关闭首行预览）。
            group.reasoning.forEach { r ->
                ProcessMemberRow(
                    iconRes = R.drawable.ic_dsh_think,
                    title = "思考",
                    detail = reasoningTailDetail(r.text),
                    detailVisible = policy.settledReasoningPreview,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                )
            }
            // 卡4：折进组的助手回复——推理块呈成员行（think 图标+「思考」，locale
            // message.think；detail=尾段摘要），Text 块保持 Markdown 补显；
            group.replies.forEach { reply ->
                reply.blocks.forEach { block ->
                    when (block) {
                        is cloud.chii.dshmobile.model.ContentBlock.Reasoning ->
                            ProcessMemberRow(
                                iconRes = R.drawable.ic_dsh_think,
                                title = "思考",
                                // 原生 settledReasoningPreview：简洁档不显示首行预览
                                detail = reasoningTailDetail(block.text),
                                detailVisible = policy.settledReasoningPreview,
                                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                            )
                        is cloud.chii.dshmobile.model.ContentBlock.Text ->
                            MarkdownText(
                                text = block.text,
                                modifier = Modifier.padding(start = 2.dp, top = 4.dp),
                            )
                        else -> Unit
                    }
                }
            }
            // 工具行成员：活动图标 + 完成语 + 「 · 」+ arguments detail（次要色；
            // 简洁档 detail 关闭——liveProcessDetail 口径）
            group.items.forEach { tr ->
                val act = processActivityOf(tr.name)
                ProcessMemberRow(
                    iconRes = processActivityIcon(act),
                    // 原生成员行是工具行本体：标题 tool.title.<name>（「运行命令」），
                    // 副标题是本次调用的关键参数摘要——不受 liveProcessDetail 门控
                    //（那个开关只管组头 detail，ChatGroupSeat.tsx:103）。
                    title = toolTitle(tr.name),
                    detail = liveToolDetail(tr.arguments),
                    detailVisible = true,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                )
            }
        }
    }
}

/** trigger kind → 小图标（对照 TRIGGER_ICONS，TurnTriggerNodeView.tsx:14-26）。 */
private fun triggerIcon(kind: String?): Int = when (kind) {
    "continue" -> R.drawable.ic_dsh_play
    "goal" -> R.drawable.ic_dsh_goal
    "request" -> R.drawable.ic_dsh_context_injection
    "agent", "team" -> R.drawable.ic_dsh_paper_plane
    "agent-message", "team-message" -> R.drawable.ic_dsh_paper_plane
    "subagent", "subagent-settled" -> R.drawable.ic_dsh_users
    "github" -> R.drawable.ic_dsh_branch
    "webhook" -> R.drawable.ic_dsh_globe
    "schedule" -> R.drawable.ic_dsh_clock
    "job" -> R.drawable.ic_dsh_queue
    "plugin" -> R.drawable.ic_dsh_plugin
    else -> R.drawable.ic_dsh_play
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
            Icon(painterResource(R.drawable.ic_dsh_api), null, tint = c.accent, modifier = Modifier.size(14.dp))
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
                // shimmer 运行态（对标 CompactionCommandCard 的 TextShimmer，扫光式）
                ShimmerText(
                    text = statusText,
                    base = c.labelSecondary,
                    highlight = c.labelShimmer,
                    active = true,
                    style = MaterialTheme.typography.bodySmall,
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
            Icon(painterResource(R.drawable.ic_dsh_api), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            if (expandable) {
                Icon(
                    painter = painterResource(R.drawable.ic_dsh_chevron_down),
                    contentDescription = if (expanded) "收起摘要" else "展开摘要",
                    tint = c.labelTertiary,
                    modifier = Modifier.size(14.dp).rotate(if (expanded) 180f else 0f),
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
        Icon(painterResource(triggerIcon(item.kind)), null, tint = c.labelTertiary, modifier = Modifier.size(12.dp))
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
