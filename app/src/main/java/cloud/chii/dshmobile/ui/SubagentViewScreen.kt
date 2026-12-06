package cloud.chii.dshmobile.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.ui.components.AssistantBlock
import cloud.chii.dshmobile.ui.components.CommandRowView
import cloud.chii.dshmobile.ui.components.CompactionMarkerRow
import cloud.chii.dshmobile.ui.components.ProcessGroupRow
import cloud.chii.dshmobile.ui.components.ToolResultRow
import cloud.chii.dshmobile.ui.components.TriggerLine
import cloud.chii.dshmobile.ui.components.UserBubble

/**
 * 子智能体会话只读视图（C2，P1；对标原生 dsh-client-ui-subagent 子会话查看）：
 *  - 只读消息列表：复用主会话的渲染组件按 ChatItem 分派（无 composer、无交互应答）；
 *  - 顶栏 = 返回 + lineage 标题（「父title › 子label」）+ 只读徽章；
 *  - 仅 UI composable：VM 侧（session/page + follow 只读流）与装配由主代理（lead）完成，
 *    本组件不接 AppViewModel；[readAttachment] 可选注入图片加载（缺省占位框）。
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
    readAttachment: (suspend (ChatItem.AttachmentImage) -> Bitmap?)? = null,
) {
    val c = DshTheme.colors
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
                        Text(
                            text = titleLineage,
                            style = MaterialTheme.typography.titleMedium,
                            color = c.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 只读徽章（C2：无 composer 的可视提示）
                        Surface(
                            color = c.bgLayer,
                            shape = RoundedCornerShape(4.dp),
                            border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Text(
                                text = "只读",
                                style = MaterialTheme.typography.labelSmall,
                                color = c.labelTertiary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bgBase),
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                error != null -> CenterHint(error, color = c.error)
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items, key = { it.key }, contentType = { it::class.simpleName }) { item ->
                        SubagentItemView(item, readAttachment)
                    }
                    if (loading) {
                        item(key = "subagent-loading") {
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = c.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** ChatItem → 只读渲染分派（复用主会话组件；无 retry/交互入口）。 */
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
        // 任务 1.3 新增类型：子会话只读视图不需要这些记录行，else 兜底不渲染
        else -> {}
    }
}

/** 只读图片：注入了 [readAttachment] 则加载（无 LRU 缓存，子会话量小），否则按比例占位框。 */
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
            Text("图片（只读视图未接附件加载）", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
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
