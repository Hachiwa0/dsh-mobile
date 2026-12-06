package cloud.chii.dshmobile.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.ui.components.AssistantBlock
import cloud.chii.dshmobile.ui.components.CommandRowView
import cloud.chii.dshmobile.ui.components.CompactionMarkerRow
import cloud.chii.dshmobile.ui.components.ProcessGroupRow
import cloud.chii.dshmobile.ui.components.ToolResultRow
import cloud.chii.dshmobile.ui.components.TriggerLine
import cloud.chii.dshmobile.ui.components.UserBubble

/**
 * 子智能体会话视图（任务 4.6「从只读改活」；对标原生 dsh-client-ui-subagent）：
 *  - 消息列表：复用主会话的渲染组件按 ChatItem 分派；数据端已改子会话 session/follow 活通道；
 *  - composer（canContinue=true 才显示）：发送经 session/prompt 到子会话 id（[onSend]）；
 *  - Stop 按钮（running 时显示）：session/cancel，两次点击防误触——纯状态机
 *    [StopConfirmGate]（方案 4.4 jobs 的两次点击口径），首点变「再点一次确认停止」；
 *  - 顶栏 = 返回 + 多级 lineage 面包屑（「父title › 子label › 孙…」，[crumbs]）+ 状态徽章：
 *    external → 「外部子智能体」（只读保留）；不可续聊的 one-shot/unknown → 「只读」；
 *    continuable → 「可续聊」；
 *  - 纯 UI composable：活通道/发送/停止的 VM 侧在 store/SubagentPanel（MainActivity 装配）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentReadOnlyScreen(
    titleLineage: String,
    items: List<ChatItem>,
    loading: Boolean,
    error: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    // —— 任务 4.6 活化参数（均有默认值，旧只读装配仍可编译）——
    crumbs: List<String> = emptyList(),
    external: Boolean = false,
    canContinue: Boolean = false,
    running: Boolean = false,
    onSend: (String) -> Unit = {},
    onStop: () -> Unit = {},
    readAttachment: (suspend (ChatItem.AttachmentImage) -> Bitmap?)? = null,
) {
    val c = DshTheme.colors
    // Stop 两次点击防误触门（视图关闭/回合结束时复位）
    val stopGate = remember { StopConfirmGate() }
    var stopArmed by remember { mutableStateOf(false) }
    LaunchedEffect(running, onClose) {
        if (!running) {
            stopGate.reset()
            stopArmed = false
        }
    }
    // 新消息到达自动滚到底（活通道体验；用户上翻历史时不强拉）
    val listState = rememberLazyListState()
    LaunchedEffect(items.size) {
        if (items.isNotEmpty()) listState.animateScrollToItem(items.size - 1)
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = c.bgBase,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = c.labelPrimary)
                    }
                },
                title = {
                    Column {
                        // 多级面包屑（任务 4.6）：根 › … › 当前子会话；超长中间省略
                        Text(
                            text = crumbs.ifEmpty { listOf(titleLineage) }.joinToString(" › "),
                            style = MaterialTheme.typography.titleMedium,
                            color = c.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 状态徽章：external 优先（「外部子智能体」），其次按可续聊/只读区分
                        SubagentBadge(
                            text = when {
                                external -> "外部子智能体"
                                canContinue -> "可续聊"
                                else -> "只读"
                            },
                            color = when {
                                external -> c.labelTertiary
                                canContinue -> c.success
                                else -> c.labelTertiary
                            },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bgBase),
            )
        },
        bottomBar = {
            // composer：仅可续聊（external=false 且 mode=continuable）时显示；
            // external / one-shot / unknown 保持只读（原生 SubagentReadOnlyComposer 口径）
            if (canContinue) {
                SubagentComposer(
                    running = running,
                    stopArmed = stopArmed,
                    onSend = onSend,
                    onStopTap = {
                        // 两次点击防误触：门放行才真正发 session/cancel
                        if (stopGate.tap()) {
                            stopArmed = false
                            onStop()
                        } else {
                            stopArmed = true
                        }
                    },
                )
            } else {
                // 只读场合保留一条可视提示（external / one-shot / unknown）
                Text(
                    text = if (external) "外部子智能体不可续聊，仅可查看执行记录" else "该子智能体不接受追问，仅可查看执行记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                error != null -> CenterHint(error, color = c.error)
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items, key = { it.key }, contentType = { it::class.simpleName }) { item ->
                        SubagentItemView(item, readAttachment)
                    }
                }
            }
        }
    }
}

/** 状态徽章（顶栏 lineage 下的小 pill）。 */
@Composable
private fun SubagentBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    val c = DshTheme.colors
    Surface(
        color = c.bgLayer,
        shape = RoundedCornerShape(4.dp),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        modifier = Modifier.padding(top = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/**
 * 子会话 composer（任务 4.6）：简版输入行 + 发送；运行中在左侧给 Stop
 * （两次点击：armed 时文案换「再点一次确认停止」，3s 超窗自动回落由 StopConfirmGate 判定）。
 */
@Composable
private fun SubagentComposer(
    running: Boolean,
    stopArmed: Boolean,
    onSend: (String) -> Unit,
    onStopTap: () -> Unit,
) {
    val c = DshTheme.colors
    var input by remember { mutableStateOf("") }
    Surface(color = c.bgLayer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running) {
                // Stop（session/cancel；两次点击防误触）
                IconButton(onClick = onStopTap, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Stop,
                        contentDescription = if (stopArmed) "再点一次确认停止" else "停止",
                        tint = if (stopArmed) c.error else c.labelSecondary,
                    )
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("发送给子智能体…", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary) },
                textStyle = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                shape = RoundedCornerShape(DshRadius.card),
            )
            val text = input.trim()
            IconButton(
                onClick = {
                    if (text.isNotEmpty()) {
                        onSend(text)
                        input = ""
                    }
                },
                enabled = text.isNotEmpty(),
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = "发送",
                    tint = if (text.isNotEmpty()) c.accent else c.labelTertiary,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** ChatItem → 渲染分派（复用主会话组件）。 */
@Composable
private fun SubagentItemView(
    item: ChatItem,
    readAttachment: (suspend (ChatItem.AttachmentImage) -> Bitmap?)?,
) {
    when (item) {
        is ChatItem.User -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            UserBubble(text = item.text, modifier = Modifier.widthIn(max = 320.dp))
        }
        is ChatItem.Assistant -> AssistantBlock(blocks = item.blocks, streaming = item.streaming)
        is ChatItem.ToolResult -> ToolResultRow(item = item)
        is ChatItem.ProcessGroup -> ProcessGroupRow(group = item)
        is ChatItem.CommandRow -> CommandRowView(item = item)
        is ChatItem.CompactionMarker -> CompactionMarkerRow(item = item)
        is ChatItem.TriggerRow -> TriggerLine(item = item)
        is ChatItem.AttachmentImage -> SubagentAttachment(item, readAttachment)
        is ChatItem.System -> Text(
            text = item.text,
            style = MaterialTheme.typography.labelSmall,
            color = DshTheme.colors.labelTertiary,
        )
        // 任务 1.3 新增类型：子会话视图不需要这些记录行，else 兜底不渲染
        else -> {}
    }
}

/** 图片：注入了 [readAttachment] 则加载，否则按比例占位框。 */
@Composable
private fun SubagentAttachment(
    item: ChatItem.AttachmentImage,
    readAttachment: (suspend (ChatItem.AttachmentImage) -> Bitmap?)?,
) {
    val c = DshTheme.colors
    if (readAttachment == null) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(item.width.toFloat() / item.height.toFloat())
                .clip(RoundedCornerShape(DshRadius.card))
                .background(c.codeBlockBg),
            contentAlignment = Alignment.Center,
        ) {
            Text("图片（视图未接附件加载）", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        return
    }
    var bitmap by remember(item.attachmentId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.attachmentId) {
        bitmap = readAttachment(item)
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "图片",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DshRadius.card)),
        )
    } else {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(item.width.toFloat() / item.height.toFloat())
                .clip(RoundedCornerShape(DshRadius.card))
                .background(c.codeBlockBg),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
        }
    }
}

@Composable
private fun CenterHint(text: String, color: androidx.compose.ui.graphics.Color) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}
