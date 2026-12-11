package cloud.chii.dshmobile.ui.components

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.ui.components.toolviews.BashToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.FileMutationToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.DetailsToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.DeliverableToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.GenericToolCard
import cloud.chii.dshmobile.ui.components.toolviews.QuestionToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.ReadToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.SearchToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.TodoToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.ToolView
import cloud.chii.dshmobile.ui.components.toolviews.WebToolViewBody
import cloud.chii.dshmobile.ui.components.toolviews.toolView
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.design.Motion
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.ToolStatus
import cloud.chii.dshmobile.store.UiPrefs
import cloud.chii.dshmobile.store.presentationPolicyOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * 用户消息：右对齐气泡，宽 ≤ 82%（DSH MessageItem.module.css:3-21：userRow align-end，气泡 min(70.2%, 82%)）。
 * S3 保持形态与签名不动。
 */
@Composable
fun UserBubble(text: String, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Surface(
            modifier = Modifier.widthIn(max = maxWidth * 0.82f),
            color = c.userBubble,
            shape = RoundedCornerShape(DshRadius.bubble), // 审查条目14：气泡圆角统一走 DshRadius.bubble（18dp）
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge.chatScaled(), // §1 字号大小：会话正文随字号设置缩放
                color = c.labelPrimary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * 助手消息：平铺无气泡；reasoning 折叠为 24dp 单行（ReasoningRow.module.css），正文缩进 22dp。
 * S3 新增：整块长按弹上下文菜单（复制全文=纯文本拼接 blocks）。
 * 审查条目6：长按改为 pointerInput 自实现检测——旧 combinedClickable 会消费 up/事件，
 * 子级（行内链接、工具行等 clickable）点按被拦截；现在 awaitFirstDown(requireUnconsumed=false)
 * 全程不消费事件：子级可正常点击，父级在 longPressTimeoutMillis 内未抬起且未滚动才弹菜单。
 */
@Composable
fun AssistantBlock(blocks: List<ContentBlock>, streaming: Boolean, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        // 审查条目6：requireUnconsumed=false 且不消费 down——子级点按不受影响
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        var movedDistance = 0f
                        // 超时返回 null → 触发长按；提前返回（抬起/滚动/子级消费）→ 不弹菜单
                        val gestureEnded = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var ended = false
                            while (!ended) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                ended = when {
                                    change == null -> false
                                    !change.pressed -> true // 抬起：普通点击（即使 up 已被子级消费）
                                    change.isConsumed -> true // 已被子级消费：滚动/拖动 → 取消长按
                                    else -> {
                                        // 预判滚动：累计位移超过 touch slop 即判定滚动，取消长按
                                        movedDistance += change.positionChange().getDistance()
                                        movedDistance > touchSlop
                                    }
                                }
                            }
                            true
                        }
                        if (gestureEnded == null) {
                            menuOpen = true // 长按：弹菜单（不消费事件，子级行为不变）
                            waitForUpOrCancellation() // 等抬起/取消结束本手势，防止立即重复触发
                        }
                    }
                },
        ) {
            blocks.forEachIndexed { i, block ->
                when (block) {
                    is ContentBlock.Reasoning -> ReasoningDisclosure(
                        text = block.text,
                        streaming = streaming && i == blocks.lastIndex,
                    )
                    is ContentBlock.Text -> MarkdownText(
                        text = block.text,
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 6.dp),
                    )
                    is ContentBlock.ToolCall -> ToolRow(
                        name = block.name,
                        summary = block.arguments,
                        status = if (streaming && i == blocks.lastIndex) ToolStatus.Running else ToolStatus.Done,
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 6.dp),
                    )
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("复制全文") },
                onClick = {
                    clipboard.setText(AnnotatedString(blocksPlainText(blocks)))
                    menuOpen = false
                    Toast.makeText(context, "已复制全文", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

/** 「复制全文」纯文本拼接（S3）：只取 prose 块（Text/Reasoning），工具行是 UI 装饰不进剪贴板。 */
private fun blocksPlainText(blocks: List<ContentBlock>): String =
    blocks.mapNotNull { b ->
        when (b) {
            is ContentBlock.Text -> b.text
            is ContentBlock.Reasoning -> b.text
            is ContentBlock.ToolCall -> null
        }
    }.joinToString("\n\n")

@Composable
fun ReasoningDisclosure(text: String, streaming: Boolean, modifier: Modifier = Modifier) {
    // 审查条目4：expanded 不以 text 为 key——流式中 reasoning 文本逐帧增长会重置用户展开态
    var expanded by remember { mutableStateOf(false) }
    val c = DshTheme.colors
    Row(
        modifier = modifier
            .height(24.dp)
            .clip(RoundedCornerShape(DshRadiusSm))
            .clickable { expanded = !expanded }
            .semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(DshIcons.ChevronRight),
            contentDescription = null,
            tint = c.labelSecondary,
            modifier = Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (streaming) "思考中…" else "已深度思考",
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
    }
    if (expanded || streaming) {
        // 流式时右侧 48dp 渐隐（ReasoningRow.module.css:59-61）
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 22.dp, top = 2.dp)
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    if (streaming && !expanded) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, c.bgBase),
                                startX = size.width - 48.dp.toPx(),
                                endX = size.width,
                            ),
                        )
                    }
                },
        )
    }
}

private val DshRadiusSm = 4.dp

/**
 * 工具调用行：24dp 单行 [16 leading] title 13/24 w500 · 2×2 圆点 · 摘要截断（ToolRow.module.css:1-7 注释）。
 * S3 新增：点按展开完整 arguments（JSON 美化：try 缩进 2 空格），展开区可复制。
 * §1 设置接线：工作步骤展示（简洁=隐藏摘要且不可展开 / 标准 / 详细=默认展开）+
 * 显示代码工作视图（开启后展开区显示原始轨迹，不做 JSON 美化）。
 */
@Composable
fun ToolRow(name: String, summary: String, status: ToolStatus, modifier: Modifier = Modifier) {
    ExpandableToolRow(
        name = name,
        summary = summary,
        status = status,
        detailLabel = if (UiPrefs.codeView.collectAsStateWithLifecycle().value) "原始调用" else "arguments",
        detailText = remember(summary) { prettyJsonArguments(summary) },
        rawText = summary,
        modifier = modifier,
    )
}

/**
 * 工具结果行（0.1 修工具结果丢失）：收起态仍是单行（name + summary 摘要），展开区按节展示——
 *  - output：message.content text 块拼接的真输出（等宽、可滚动、非空判断）
 *  - meta：工具私有表现层 payload（原样 JSON），在输出下方小节展示
 *  - errorMessage：顶层 error 的 name/code/reason，错误色
 *  - arguments：tool/call 入参，单独小节，不与输出混淆
 * 都没有时显示「（无文本输出）」。diff/bash 等专门视图是下一阶段，本卡只做通用文本展示。
 */
@Composable
fun ToolResultRow(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val stepDetail by UiPrefs.stepDetail.collectAsStateWithLifecycle()
    val concise = !presentationPolicyOf(stepDetail).liveProcessDetail // 原生 liveProcessDetail（含 verbose 档）
    var expanded by remember { mutableStateOf(stepDetail == UiPrefs.StepDetail.Detailed) }
    Column(modifier.fillMaxWidth()) {
        // 折叠头：与 ExpandableToolRow 同形态（状态点 + name + 单行摘要）
        Row(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .then(if (concise) Modifier else Modifier.clickable { expanded = !expanded }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                StatusDot(item.status, size = if (item.status == ToolStatus.Running) 8.dp else 6.dp)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelMedium,
                color = c.labelPrimary,
                maxLines = 1,
            )
            if (!concise) {
                Spacer(Modifier.width(8.dp))
                Dot(2.dp, c.labelTertiary)
                Spacer(Modifier.width(2.dp))
                Dot(2.dp, c.labelTertiary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        if (expanded && !concise) {
            Surface(
                color = c.codeBlockBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .fillMaxWidth(),
            ) {
                // 阶段 2（任务 2.1-2.9）：先查分派表，命中专用视图渲染专用展开区；
                // 未注册的工具名回落 GenericToolCard（= 下方通用文本卡的包装）。
                // 收起态单行不在这里（保持上方现状：状态点 + 工具名 + 摘要）。
                when (toolView(item.name)) {
                    ToolView.Bash -> BashToolViewBody(item)
                    ToolView.Read -> ReadToolViewBody(item)
                    ToolView.FileMutation -> FileMutationToolViewBody(item)
                    ToolView.Search -> SearchToolViewBody(item)
                    ToolView.Web -> WebToolViewBody(item)
                    ToolView.Todo -> TodoToolViewBody(item)
                    ToolView.Question -> QuestionToolViewBody(item)
                    ToolView.Deliverable -> DeliverableToolViewBody(item) // 任务 4.7：present 交付卡
                    ToolView.Details -> DetailsToolViewBody(item)
                    null -> GenericToolCard(item)
                }
            }
        }
    }
}

/**
 * 通用工具卡正文（阶段 2 由 ToolResultRow 展开区原样搬出，供 toolviews/GenericToolCard
 * 兜底调用）：按节展示 arguments / output / meta / errorMessage，逻辑零改动。
 */
@Composable
internal fun ToolResultGenericBody(item: ChatItem.ToolResult) {
    val c = DshTheme.colors
    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        // 入参小节（tool/call arguments，与输出分开）
        item.arguments?.takeIf { it.isNotBlank() }?.let { args ->
            DetailSection(label = "arguments", text = prettyJsonArguments(args))
            Spacer(Modifier.height(6.dp))
        }
        // 真输出小节：等宽、限高可滚动（长输出不撑爆屏幕）
        val output = item.output?.takeIf { it.isNotBlank() }
        if (output != null) {
            DetailSection(
                label = "output",
                text = output,
                textModifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            )
        }
        // meta 小节：工具私有 payload 原样 JSON
        item.meta?.takeIf { it.isNotBlank() }?.let { meta ->
            Spacer(Modifier.height(6.dp))
            DetailSection(label = "meta", text = prettyJsonArguments(meta))
        }
        // 错误信息：错误色一句话
        item.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = c.error,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // 无 output / meta / error 任何内容 → 空态占位
        if (output == null && item.meta.isNullOrBlank() && item.errorMessage.isNullOrBlank()) {
            Text(
                text = "（无文本输出）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
    }
}

/** 展开区通用小节：小标题 + 「复制」+ 等宽正文（[textModifier] 供调用方加滚动等修饰）。 */
@Composable
private fun DetailSection(label: String, text: String, textModifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val clipboard = LocalClipboardManager.current
    // A4：展示侧打码（等宽段替换），复制钮仍复制原文（主动复制视为知情，A4 要点 3）
    val masked = remember(text, c.codeBlockBg, c.labelPrimary) {
        maskedAnnotated(text, maskBg = c.codeBlockBg, maskFg = c.labelPrimary)
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "复制",
                style = MaterialTheme.typography.labelSmall,
                color = c.accent,
                modifier = Modifier.clickable { clipboard.setText(AnnotatedString(text)) },
            )
        }
        Text(
            text = masked,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = c.labelPrimary,
            modifier = textModifier.fillMaxWidth(),
        )
    }
}

/**
 * 工具行公共实现：单行 + 可展开详情面板（代码底、标题栏带「复制」）。
 * [detailText] 为展开区文本（调用方已做好 JSON 美化）；[rawText] 为原始轨迹
 * （代码工作视图开启时替代 detailText 展示）。
 * §1 设置：工作步骤展示 = 简洁（隐藏摘要 + 禁展开）/ 详细（默认展开详情）。
 */
@Composable
private fun ExpandableToolRow(
    name: String,
    summary: String,
    status: ToolStatus,
    detailLabel: String,
    detailText: String,
    rawText: String,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val clipboard = LocalClipboardManager.current
    val stepDetail by UiPrefs.stepDetail.collectAsStateWithLifecycle()
    val codeView by UiPrefs.codeView.collectAsStateWithLifecycle()
    val concise = !presentationPolicyOf(stepDetail).liveProcessDetail // 原生 liveProcessDetail（含 verbose 档）
    val codeRaw = codeView // 代码工作视图：展开区显示原始轨迹（不做 JSON 美化）
    // 审查条目4：expanded 不以 name/summary 为 key——流式期间 arguments 增长会重置用户展开态；
    // 无 key remember（位置记忆），detailText 仍按 summary 缓存刷新；「详细」模式默认展开
    var expanded by remember { mutableStateOf(stepDetail == UiPrefs.StepDetail.Detailed) }
    val shownDetail = if (codeRaw) rawText else detailText
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(DshRadiusSm))
                .then(if (concise) Modifier else Modifier.clickable { expanded = !expanded }), // 简洁：禁展开
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                StatusDot(status, size = if (status == ToolStatus.Running) 8.dp else 6.dp)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                color = c.labelPrimary,
                maxLines = 1,
            )
            if (!concise) {
                // 简洁模式：隐藏参数摘要，只留标题行（§1 工作步骤展示）
                Spacer(Modifier.width(8.dp))
                Dot(2.dp, c.labelTertiary)
                Spacer(Modifier.width(2.dp))
                Dot(2.dp, c.labelTertiary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        if (expanded && !concise) {
            // S3：展开区可复制
            Surface(
                color = c.codeBlockBg,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .fillMaxWidth(),
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = detailLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelTertiary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "复制",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.accent,
                            modifier = Modifier.clickable {
                                clipboard.setText(AnnotatedString(shownDetail))
                            },
                        )
                    }
                    Text(
                        text = shownDetail,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = c.labelPrimary,
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** JSON 美化（修改计划-v2 S3）：try 解析为 JsonElement 后按 2 空格缩进输出；失败原样返回。 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private val prettyJsonFormat = Json { prettyPrint = true; prettyPrintIndent = "  " }

internal fun prettyJsonArguments(raw: String): String =
    runCatching {
        val element: JsonElement = prettyJsonFormat.parseToJsonElement(raw)
        prettyJsonFormat.encodeToString(JsonElement.serializer(), element)
    }.getOrDefault(raw)

/**
 * 状态点（S3）：Running 时 8dp 点 alpha 脉冲——LaunchedEffect while 循环驱动
 * Animatable（按任务要求不使用 infiniteTransition）；非 Running 恒定不透明。
 */
@Composable
private fun StatusDot(status: ToolStatus, size: Dp) {
    val c = DshTheme.colors
    val color = when (status) {
        ToolStatus.Running -> c.done
        ToolStatus.Done -> c.success
        ToolStatus.Error -> c.error
    }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(status) {
        if (status == ToolStatus.Running) {
            while (true) {
                alpha.animateTo(0.35f, tween(durationMillis = Motion.breath, easing = LinearEasing))
                alpha.animateTo(1f, tween(durationMillis = Motion.breath, easing = LinearEasing))
            }
        } else {
            alpha.snapTo(1f)
        }
    }
    Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = alpha.value)))
}

@Composable
private fun Dot(size: Dp, color: Color) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}
