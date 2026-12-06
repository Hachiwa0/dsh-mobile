package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ContentBlock
import cloud.chii.dshmobile.model.ToolStatus
import cloud.chii.dshmobile.ui.components.AssistantBlock
import cloud.chii.dshmobile.ui.components.ComposerCard
import cloud.chii.dshmobile.ui.components.ToolResultRow
import cloud.chii.dshmobile.ui.components.UserBubble

/**
 * M0 预览屏：用 spike/golden 里抓到的真实一轮（工具调用 + 文本）做静态数据，
 * 目的是把 DSH 的视觉（token + 组件形态）与 Web GUI 并排比对。M1 接协议层后数据改为实时。
 */
@Composable
fun PreviewScreen(modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    var draft by remember { mutableStateOf("") }
    val items = remember { sampleItems() }
    Column(
        modifier
            .fillMaxSize()
            .background(c.bgBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        TopBar(title = "ls -la 验证")
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(items, key = { it.key }) { item ->
                when (item) {
                    is ChatItem.User -> UserBubble(item.text)
                    is ChatItem.Assistant -> AssistantBlock(item.blocks, item.streaming)
                    is ChatItem.ToolResult -> ToolResultRow(item)
                    is ChatItem.AttachmentImage -> Text(
                        // 静态预览不加载图片（session/attachment 读回在 ChatScreen 层）
                        "图片 ${item.attachmentId}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.caption,
                    )
                    // B1-B5 新折叠面（与 ChatScreen 同分派）
                    is ChatItem.ProcessGroup -> cloud.chii.dshmobile.ui.components.ProcessGroupRow(item)
                    is ChatItem.CommandRow -> cloud.chii.dshmobile.ui.components.CommandRowView(item)
                    is ChatItem.CompactionMarker -> cloud.chii.dshmobile.ui.components.CompactionMarkerRow(item)
                    is ChatItem.TriggerRow -> cloud.chii.dshmobile.ui.components.TriggerLine(item)
                    is ChatItem.System -> Text(
                        item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.caption,
                    )
                    // 任务 1.3 新增类型：预览屏不展示这些记录行，else 兜底不渲染
                    else -> {}
                }
            }
        }
        ComposerCard(
            value = draft,
            onValueChange = { draft = it },
            running = false,
            onSend = { draft = "" },
            onStop = { },
            modelLabel = "glm-5.4",
            onModelClick = { },
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
    }
}

/** 头部控件 28×28、radius-sm（HeaderLeadingControls.module.css:17-21）；标题 14/20 w500 */
@Composable
fun TopBar(title: String, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    Row(
        modifier = modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).clickable { }
                .semantics { contentDescription = "打开会话列表" },
            contentAlignment = Alignment.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(2) {
                    Box(Modifier.width(14.dp).height(1.5.dp).background(c.labelPrimary))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
    }
}

private fun sampleItems(): List<ChatItem> = listOf(
    ChatItem.User("u1", "请用 bash 工具执行 `ls -la` 查看当前目录，然后只回复两个字：完成"),
    ChatItem.Assistant(
        key = "a1",
        blocks = listOf(
            ContentBlock.Reasoning(
                "The user wants me to run `ls -la` in the current directory via bash, " +
                    "then reply with only two characters. Let me run the command first.",
            ),
            ContentBlock.ToolCall("call_13abd3767eb5416eb6beb9fb", "bash", """{"command":"ls -la","description":"List files in current directory"}"""),
        ),
    ),
    ChatItem.ToolResult("t1", "call_13abd3767eb5416eb6beb9fb", "bash", ToolStatus.Done, "ls -la · 总计 8"),
    ChatItem.Assistant("a2", blocks = listOf(ContentBlock.Text("完成"))),
    ChatItem.User("u2", "你好"),
    ChatItem.Assistant(
        key = "a3",
        blocks = listOf(ContentBlock.Reasoning("The user greets me. I should reply briefly in Chinese.")),
        streaming = true,
    ),
)
