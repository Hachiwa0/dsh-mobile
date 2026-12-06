package cloud.chii.dshmobile.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.data.AssistantActionWire
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNode
import cloud.chii.dshmobile.model.ChatNodeRenderers
import cloud.chii.dshmobile.model.NodeKeys
import cloud.chii.dshmobile.model.SendState
import cloud.chii.dshmobile.ui.icons.DshIcon
import cloud.chii.dshmobile.ui.icons.DshIcons

// ============================================================================
// 任务 1.2（审计方案 §5 阶段 1.2）：按原生 node key 建渲染器。
// 本文件是 ChatNode kind → composable 的注册中心：
//  - ChatScreen 的消息列表不再 when(ChatItem)，只做 registry.get(kind).Render(node)；
//  - 新增节点类型从此 = 这里 register 一个 renderer + reducer 加一个分支，ChatScreen 零改动；
//  - 本阶段 renderer 全部委托既有 composable（视觉零回归），不做任何重画；
//  - kind 一律用 NodeKeys 的原生同名校（正名对照见 ChatNode.kt 的 NodeKeys 注释）。
// ============================================================================

// 节点宿主动作口：少数 renderer 需要回宿主（ChatScreen）取动作——
// - user 节点：乐观项未送达时整项点按重试（按 id，同旧 UserItem 口径）；
// - attachment-image 节点：经 vm.readAttachmentBitmap（rpc "session/attachment"）读回图片 + 缓存。
// ChatScreen 用 CompositionLocalProvider 注入实现；renderer 内经 [LocalChatNodeHost] 取用。
// renderer 签名只收 ChatNode，动作走宿主口是本架构的约定（保持 registry 可离 UI 单测）。
interface ChatNodeHost {
    // 重试末条未送达乐观项（id = 节点 key 去掉 "opt-" 前缀，由 renderer 侧处理）。 
    fun retryUserById(id: String)

    // 读回会话附件位图（null = 加载失败，renderer 显示失败态）。 
    suspend fun readAttachmentBitmap(att: ChatItem.AttachmentImage): Bitmap?

    // 图片内存缓存命中（null = 未缓存）。 
    fun cachedAttachment(attachmentId: String): Bitmap?

    // 写入图片内存缓存。 
    fun cacheAttachment(attachmentId: String, bitmap: Bitmap)

    // ---- 任务 3.8「消息动作栏」宿主口扩展（renderer 不直接持 vm）----

    // 复制助手消息全文（宿主侧写剪贴板 + 一句话提示；renderer 不碰 ClipboardManager）。
    fun copyMessageText(text: String)

    // 赞踩提交：positive=👍/negative=👎；note 仅负向可选理由（原生 👍/👎 均弹理由弹窗，
    // 本端简化：👍 直接提交，👎 弹可选理由输入——由 renderer 弹窗，宿主只收最终值）。
    fun submitFeedback(messageId: String, positive: Boolean, note: String?)

    // messageId → 已记录评级（"positive"/"negative"，null = 未记录）：驱动已评实心态与撤回。
    val feedbackRatings: kotlinx.coroutines.flow.StateFlow<Map<String, String>>

    // 分支会话：atSeq = 该消息的精确含端事件 seq（null = 最近完成回合前缀）；
    // 宿主 fork 成功后自行走 openChat 通道切新会话。
    fun forkSession(atSeq: Long?)

    // seq → 已提交助手消息的原生 id（null = 尚未捕获到，动作栏不显示）。
    fun assistantMessageId(seq: Long): String?
}

// 宿主口的 CompositionLocal；未注入（如只读视图未接）时 renderer 走无动作降级。 
val LocalChatNodeHost = staticCompositionLocalOf<ChatNodeHost?> { null }

// 取节点载荷（过渡期 payload = 原 ChatItem 实例，见 ChatNode.payload 注释）。 
private fun payloadOf(node: ChatNode): ChatItem = node.payload as ChatItem

// 安装全部 node renderer（任务 1.2 核心）：把 ChatScreen 旧 when(item) 的每个分支体
// 原样搬进来（同一 composable、同一参数，视觉零回归），按 kind 注册进 registry。
// 幂等：重复调用只是覆盖同名注册（register 语义即覆盖），ChatScreen 每次进入组合调用无害。
fun installChatNodeRenderers() {
    val r = ChatNodeRenderers.registry
    // user：旧 ChatScreen.UserItem（乐观项状态行 + 整项点按重试）
    r.register(NodeKeys.USER) { node ->
        val item = payloadOf(node) as ChatItem.User
        val host = LocalChatNodeHost.current // 组合期取一次宿主口，回调里不再触组合
        UserNode(item = item, onRetryById = { id -> host?.retryUserById(id) })
    }
    // assistant-step：旧分支 AssistantBlock(blocks, streaming)；任务 3.8：已提交完成
    // （非 streaming）且宿主能解析出原生消息 id 时，块底追加 复制/赞踩/分支 动作栏
    r.register(NodeKeys.ASSISTANT_STEP) { node ->
        val item = payloadOf(node) as ChatItem.Assistant
        Column(modifier = Modifier.fillMaxWidth()) {
            AssistantBlock(blocks = item.blocks, streaming = item.streaming)
            if (!item.streaming) AssistantActionsBar(item)
        }
    }
    // tool-call：旧分支 ToolResultRow(item)
    r.register(NodeKeys.TOOL_CALL) { node ->
        ToolResultRow(item = payloadOf(node) as ChatItem.ToolResult)
    }
    // turn-process：旧分支 ProcessGroupRow(item)（原生 TurnProcessNodeView 对应面）
    r.register(NodeKeys.PROCESS_GROUP) { node ->
        ProcessGroupRow(payloadOf(node) as ChatItem.ProcessGroup)
    }
    // command：旧分支 CommandRowView(item)
    r.register(NodeKeys.COMMAND) { node ->
        CommandRowView(payloadOf(node) as ChatItem.CommandRow)
    }
    // compaction：旧分支 CompactionMarkerRow(item)
    r.register(NodeKeys.COMPACTION) { node ->
        CompactionMarkerRow(payloadOf(node) as ChatItem.CompactionMarker)
    }
    // turn-trigger：旧分支 TriggerLine(item)
    r.register(NodeKeys.TRIGGER) { node ->
        TriggerLine(payloadOf(node) as ChatItem.TriggerRow)
    }
    // system-prompt：旧分支 labelSmall/labelTertiary 系统行
    r.register(NodeKeys.SYSTEM) { node ->
        val item = payloadOf(node) as ChatItem.System
        Text(
            text = item.text,
            style = MaterialTheme.typography.labelSmall,
            color = DshTheme.colors.labelTertiary,
        )
    }
    // attachment-image：旧分支 AttachmentImageView(item, vm)（宿主口取图片动作）
    r.register(NodeKeys.ATTACHMENT_IMAGE) { node ->
        AttachmentImageView(item = payloadOf(node) as ChatItem.AttachmentImage)
    }
    // steering：旧分支 SteeringRowView(item)
    r.register(NodeKeys.STEERING) { node ->
        SteeringRowView(item = payloadOf(node) as ChatItem.SteeringRow)
    }
    // plan：旧分支 MiniNoteRow("🗒" / 开关文案)
    r.register(NodeKeys.PLAN_MODE) { node ->
        val item = payloadOf(node) as ChatItem.PlanModeRow
        MiniNoteRow(
            icon = "🗒",
            text = if (item.active) "计划模式已开启" else "计划模式已关闭",
        )
    }
    // todo：旧分支 TodoCardView(item)
    r.register(NodeKeys.TODO) { node ->
        TodoCardView(item = payloadOf(node) as ChatItem.TodoCard)
    }
    // goal：旧分支 MiniNoteRow("🎯" + operation 文案）
    r.register(NodeKeys.GOAL) { node ->
        val item = payloadOf(node) as ChatItem.GoalRow
        MiniNoteRow(icon = "🎯", text = goalNoteText(item))
    }
    // NoteRow 承载的 8 个记录 kind：旧分支 MiniNoteRow(noteIcon(nodeKind), item.text)
    for (kind in NOTE_ROW_KINDS) {
        r.register(kind) { node ->
            val item = payloadOf(node) as ChatItem.NoteRow
            MiniNoteRow(icon = noteIcon(item.nodeKind), text = item.text)
        }
    }
    // turn-tail：任务 4.7「本轮变更文件」折叠卡（reducer 在 turn/end 产出的 DeliverablesCard；
    // 原生为 turn-tail 挂载点承载，安卓改为 reducer 落卡，差异见 ChatItem.DeliverablesCard 注释）
    r.register(NodeKeys.TURN_TAIL) { node ->
        DeliverablesCardView(payloadOf(node) as ChatItem.DeliverablesCard)
    }
}

// NoteRow 的 nodeKind 集合（与 SessionReducerEvents 的 NoteRow 写点一一对应）。 
private val NOTE_ROW_KINDS = setOf(
    NodeKeys.MODEL_SELECTION,
    NodeKeys.PERMISSION_PRESET,
    NodeKeys.APPROVAL,
    NodeKeys.MODEL_RETRY,
    NodeKeys.IMAGE_OFFLOAD,
    NodeKeys.JOB,
    NodeKeys.SCHEDULE,
    NodeKeys.SUBAGENT_CATALOG,
)

// ---- 以下为自 ChatScreen 原样迁入的分支体（任务 1.2 瘦身：ChatScreen 只留分派）----

// 用户项（S2 §8.2 接线）：opt- 乐观项在气泡下方加状态行——
// Sending→「发送中…」、Sent→「排队中…」、Failed→ 红色「未送达 · 点按重试」（整项可点重试）。
// 审查条目11：重试按 id（key 去掉 "opt-" 前缀）而非文本，避免同文本多条乐观项错位。
@Composable
internal fun UserNode(item: ChatItem.User, onRetryById: (String) -> Unit) {
    val c = DshTheme.colors
    val failed = item.sendState == SendState.Failed
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = failed) { onRetryById(item.key.removePrefix("opt-")) },
        horizontalAlignment = Alignment.End,
    ) {
        UserBubble(text = item.text, modifier = Modifier.widthIn(max = 320.dp))
        when (item.sendState) {
            SendState.Sending -> StatusLine("发送中…", c.labelTertiary)
            SendState.Sent -> StatusLine("排队中…", c.labelTertiary)
            SendState.Failed -> StatusLine("未送达 · 点按重试", c.error)
            null -> { // 正式消息：无状态行
            }
        }
    }
}

@Composable
private fun StatusLine(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.padding(top = 2.dp, end = 4.dp),
    )
}

// 接收端图片（S3.6 §14.4）：首次进入组合经宿主口 readAttachmentBitmap（rpc "session/attachment"）
// 取 base64 → BitmapFactory → Image；命中 imageCache（T3.2 实例化缓存）直接显示。
// 加载中按 W:H 比例占位，失败显示文案。
@Composable
internal fun AttachmentImageView(item: ChatItem.AttachmentImage) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    var bitmap by remember(item.attachmentId) {
        mutableStateOf<Bitmap?>(host?.cachedAttachment(item.attachmentId))
    }
    var failed by remember(item.attachmentId) {
        mutableStateOf(false)
    }
    LaunchedEffect(item.attachmentId) {
        if (bitmap == null && host != null) {
            val bmp = host.readAttachmentBitmap(item)
            if (bmp != null) {
                host.cacheAttachment(item.attachmentId, bmp)
                bitmap = bmp
            } else {
                failed = true
            }
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "图片",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DshRadius.card)),
        )
    } else {
        // 加载中：按 W:H 比例的占位框；失败：错误文案
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(item.width.toFloat() / item.height.toFloat())
                .clip(RoundedCornerShape(DshRadius.card))
                .background(c.codeBlockBg),
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Text("图片加载失败", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = c.accent,
                )
            }
        }
    }
}

// 插话行（对标原生 steering 节点）：样式近似用户气泡，前缀「插话」标记；
// 交互升级（可编辑/撤回）归阶段 3.1 QueueDock。
@Composable
internal fun SteeringRowView(item: ChatItem.SteeringRow) {
    Column(horizontalAlignment = Alignment.End, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "插话",
            style = MaterialTheme.typography.labelSmall,
            color = DshTheme.colors.labelTertiary,
            modifier = Modifier.padding(end = 4.dp),
        )
        UserBubble(text = item.text, modifier = Modifier.widthIn(max = 320.dp))
    }
}

// 单行小记录：图标 + 中文一句话（transcript 记录行的统一最简形态）。 
@Composable
internal fun MiniNoteRow(icon: String, text: String) {
    val c = DshTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(icon, style = MaterialTheme.typography.labelSmall)
        Text(text, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
    }
}

// goal/change → 中文一句话（旧 ChatScreen GoalRow 分支的 when 原样迁入）。 
internal fun goalNoteText(item: ChatItem.GoalRow): String = when (item.operation) {
    "create" -> "创建目标：${item.objective ?: ""}"
    "edit" -> "目标已更新：${item.objective ?: ""}"
    "pause" -> "目标已暂停"
    "resume" -> "目标已恢复"
    "complete" -> "目标已完成"
    "block" -> "目标受阻"
    "clear" -> "目标已清除"
    else -> "目标变更：${item.operation}"
}

// NoteRow 的 nodeKind → 图标（最简形态用字符图标；正式图标映射归阶段 2 渲染器细化）。 
internal fun noteIcon(nodeKind: String): String = when (nodeKind) {
    NodeKeys.MODEL_SELECTION -> "🤖"
    NodeKeys.PERMISSION_PRESET -> "🛡"
    NodeKeys.APPROVAL -> "✋"
    NodeKeys.MODEL_RETRY -> "🔁"
    NodeKeys.IMAGE_OFFLOAD -> "🖼"
    NodeKeys.JOB -> "⚙"
    NodeKeys.SCHEDULE -> "⏰"
    NodeKeys.SUBAGENT_CATALOG -> "🧩"
    else -> "•"
}

// todo 清单卡（todo/write 整表快照）：首行计数「完成 n · 进行 n · 待办 n」，
// 逐条状态点 + 文本；新事件同 key 覆盖旧状态（最新状态单卡）。完整面板归阶段 3.2。
@Composable
internal fun TodoCardView(item: ChatItem.TodoCard) {
    val c = DshTheme.colors
    val done = item.todos.count { it.status == "completed" }
    val doing = item.todos.count { it.status == "in_progress" }
    val pending = item.todos.count { it.status == "pending" }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(c.labelPrimary.copy(alpha = 0.04f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            "清单 · 完成 $done · 进行 $doing · 待办 $pending",
            style = MaterialTheme.typography.labelMedium,
            color = c.labelSecondary,
        )
        item.todos.forEach { t ->
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    when (t.status) {
                        "completed" -> "✓"
                        "in_progress" -> "▶"
                        else -> "○"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when (t.status) {
                        "completed" -> c.accent
                        "in_progress" -> c.labelPrimary
                        else -> c.labelTertiary
                    },
                )
                Text(
                    t.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.status == "completed") c.labelTertiary else c.labelPrimary,
                )
            }
        }
    }
}

// ============================================================================
// 任务 3.8「消息动作栏」（原生 conversation.chat.assistant-actions 槽对应面）：
// 已提交完成的助手消息块底部一行三枚 16dp tertiary 小图标钮——
//  - 复制：最终 text blocks 全文（reasoning 不含），经宿主口写剪贴板；
//  - 👍/👎：messageFeedback/put|delete（👍 直接提交；👎 弹可选理由输入后提交；
//    点已记录的同向评级 = 撤回，已评实心填充）；
//  - 分支：session/fork（atSeq = 该消息 seq），宿主 fork 成功后切新会话。
// streaming 草稿不渲染动作栏（由注册处 if(!streaming) 保证）；宿主未注入或消息 id
// 未捕获到时整行不渲染。
// ============================================================================
@Composable
internal fun AssistantActionsBar(item: ChatItem.Assistant) {
    val host = LocalChatNodeHost.current ?: return
    // 节点 key "a<seq>" → seq → 原生消息 id；任一环节缺失 = 无法定位持久化消息 → 不显示
    val seq = item.key.removePrefix("a").toLongOrNull() ?: return
    val messageId = host.assistantMessageId(seq) ?: return
    val c = DshTheme.colors
    val ratings by host.feedbackRatings.collectAsState()
    val myRating = ratings[messageId]
    // 负向反馈的可选理由输入弹窗（原生 👍/👎 均弹 FeedbackDialog；本端简化登记：仅 👎 弹、
    // 理由可选、空理由 = 原生空草稿直接提交）
    var dislikeNoteOpen by remember { mutableStateOf(false) }
    var dislikeNote by remember { mutableStateOf("") }

    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ActionIcon(DshIcons.Copy, "复制全文") {
            host.copyMessageText(AssistantActionWire.finalTextOf(item.blocks))
        }
        ActionIcon(
            DshIcons.Like, if (myRating == "positive") "撤回赞" else "赞",
            active = myRating == "positive",
        ) { host.submitFeedback(messageId, positive = true, note = null) }
        ActionIcon(
            DshIcons.Dislike, if (myRating == "negative") "撤回踩" else "踩",
            active = myRating == "negative",
        ) {
            if (myRating == "negative") host.submitFeedback(messageId, positive = false, note = null)
            else dislikeNoteOpen = true
        }
        ActionIcon(DshIcons.Fork, "分支会话") { host.forkSession(seq) }
    }

    if (dislikeNoteOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { dislikeNoteOpen = false },
            title = { Text("反馈理由（可选）", style = MaterialTheme.typography.titleSmall) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = dislikeNote,
                    onValueChange = { dislikeNote = it },
                    placeholder = { Text("说说哪里不满意…", style = MaterialTheme.typography.bodySmall) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    dislikeNoteOpen = false
                    host.submitFeedback(messageId, positive = false, note = dislikeNote.ifBlank { null })
                    dislikeNote = ""
                }) { Text("提交") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = {
                    dislikeNoteOpen = false
                    dislikeNote = ""
                }) { Text("取消") }
            },
        )
    }
}

// 动作栏单枚小图标钮：16dp 图标、紧凑点按区、tertiary 色、按下涟漪（Interactive ripple）。
@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, active: Boolean = false, onClick: () -> Unit) {
    val c = DshTheme.colors
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = Modifier.size(28.dp), // 16dp 图标 + 紧凑可点区（触控下限内最紧）
    ) {
        DshIcon(
            icon,
            contentDescription = desc,
            tint = if (active) c.accent else c.labelTertiary,
            size = cloud.chii.dshmobile.ui.icons.IconSize.title, // 16dp
        )
    }
}
