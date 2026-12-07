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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

    // 赞踩提交（A7 弹窗对齐）：positive=👍/negative=👎；note 可选详情、category 可选分类
    //（两者均由 FeedbackDialog 收集，renderer 只收最终值；已评级同向点按 = UI 层直撤不弹窗）。
    fun submitFeedback(messageId: String, positive: Boolean, note: String?, category: String? = null)

    // messageId → 已记录评级（"positive"/"negative"，null = 未记录）：驱动已评实心态与撤回。
    val feedbackRatings: kotlinx.coroutines.flow.StateFlow<Map<String, String>>

    // 分支会话：atSeq = 该消息的精确含端事件 seq（null = 最近完成回合前缀）；
    // 宿主 fork 成功后自行走 openChat 通道切新会话。
    fun forkSession(atSeq: Long?)

    // seq → 已提交助手消息的原生 id（null = 尚未捕获到，动作栏不显示）。
    fun assistantMessageId(seq: Long): String?

    // ---- 任务 A2「transcript 卡片化」宿主口扩展（renderer 不持 store/gateway 单例）----

    /** job 输出流当前视图（text 累计 + done 是否终结）；null = 未在关注该任务。 */
    data class JobOutputView(val text: String, val done: Boolean)

    // job/kill（两次点击确认在 JobCardView 内持 StopConfirmGate，宿主只发一次）。
    fun killJob(jobId: String)

    // 开/关该任务的 job/follow 输出流（收起即断流；复用 JobsPanel.JobsFolder 纯逻辑）。
    fun expandJobOutput(jobId: String)
    fun collapseJobOutput(jobId: String)

    // jobId → 输出视图表（text 累计 + done 是否终结）；UI 侧 collectAsState 观察流式追加。
    val jobOutputs: kotlinx.coroutines.flow.StateFlow<Map<String, JobOutputView>>

    // 打开子智能体只读视图（Screen.Subagent；SUBAGENT_CATALOG 卡点行）。
    fun openSubagent(childId: String)

    // 打开定时任务抽屉（ScheduleSheet；SCHEDULE 卡点「查看」）。
    fun openScheduleDrawer()

    // ---- A3「@ 引用 chip」宿主口扩展 ----

    // 跳转到被引用的会话（UserBubble 会话 chip 点击；走既有 openChat 通道）。默认空实现：
    // 仅 ChatScreen 注入真实宿主（其它宿主口消费者不涉会话跳转）。
    fun openSession(sessionId: String) {}

    // ---- A6「计划正文卡」宿主口扩展 ----

    /** 该计划的评审请求是否仍在途（true = 只显评审卡，本卡隐藏去重；评审结束转 false）。 */
    fun hasPendingPlanReview(callId: String): Boolean = false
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
            // 原生 hasAssistantReplyContent 门控：只有"带回复正文"的 assistant 消息才有动作栏。
            // 此前对每个非 streaming 节点都渲染，导致大量只有推理/工具调用、没有正文的步骤
            // 各挂一排「复制 赞 踩 分支」——简洁档下尤其刺眼（截图反馈）。
            if (!item.streaming && hasReplyContent(item.blocks)) AssistantActionsBar(item)
        }
    }
    // tool-call：反馈修复卡 3/B 对齐原生——运行中的工具行呈现为「活动标题 · 实时 detail」
    // （message.stepProcess.* 现在时 + turnProcess.separator「 · 」，简洁档 detail 关闭，
    // 图标走 ic_dsh_* 映射），不再平铺「bash …」原始行；已完成/失败行（含未归属回合的
    // 遗留行）是过程内容：原生里它们永远是 turn-process 组成员（ChatNodeSeat.tsx
    // processMember），折叠时整体隐藏——foldCompletedTurns 生效（简洁/标准档）时不再
    // 渲染独立散行（状态点+bash 之类的绿点行即此泄露口），信息由组标题汇总表达。
    r.register(NodeKeys.TOOL_CALL) { node ->
        val item = payloadOf(node) as ChatItem.ToolResult
        if (item.status == cloud.chii.dshmobile.model.ToolStatus.Running) {
            val act = cloud.chii.dshmobile.domain.processActivityOf(item.name)
            // 运行中散行：detail 跟随 liveProcessDetail（简洁/冗长关，标准/详细开）
            val detailVisible = presentationPolicyOf(collectStepDetail()).liveProcessDetail
            ProcessMemberRow(
                iconRes = processActivityIcon(act),
                title = cloud.chii.dshmobile.domain.processRunningLabel(act),
                detail = if (detailVisible) cloud.chii.dshmobile.domain.liveToolDetail(item.arguments) else "",
                detailVisible = detailVisible,
            )
        }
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
    // ---- A8 决策后的记录类注册（详见 docs/COVERAGE.md「自造节点决策」）----
    // approval（乙：降噪保留）：单条直排；连续多条由 ChatNodeFolder 折叠为 ApprovalGroup 默认折叠
    r.register(NodeKeys.APPROVAL) { node ->
        ApprovalRecordsView(payloadOf(node))
    }
    // goal（乙：降噪保留）：目标变更历史，连续多条 GoalGroup 默认折叠
    r.register(NodeKeys.GOAL) { node ->
        GoalHistoryView(payloadOf(node))
    }
    // model-retry（A2.1 实卡，唯一真缺口，对标原生 RetryNodeView）
    r.register(NodeKeys.MODEL_RETRY) { node ->
        RetryCardView(payloadOf(node) as ChatItem.RetryCard)
    }
    // job：**不在 transcript 渲染**。
    // 原生客户端不消费 job/registered|job/settled 事件（dsh-client-*/src 全仓无消费者），
    // 后台任务只出现在顶栏 job 控件 + jobs 面板里；本端已有 JobsSheet 承担该入口。
    // 此前每个 job 事件都在消息流里落一张「cd … exit 0 · 0s / 展开输出」卡，
    // 一步一个、零信息量（截图反馈）。数据仍由 reducer 折叠进 JobsPanel，只是不占 transcript。
    r.register(NodeKeys.JOB) { _ -> }
    // schedule（A2.4 实卡：规则摘要 + 状态 + 下次触发，点开跳抽屉）
    r.register(NodeKeys.SCHEDULE) { node ->
        ScheduleCardView(payloadOf(node) as ChatItem.ScheduleCard)
    }
    // subagent-catalog（A2.3 实卡：>3 条折叠，点行开子智能体视图）
    r.register(NodeKeys.SUBAGENT_CATALOG) { node ->
        SubagentCatalogCardView(payloadOf(node) as ChatItem.SubagentCatalogCard)
    }
    // turn-tail：任务 4.7「本轮变更文件」折叠卡（reducer 在 turn/end 产出的 DeliverablesCard；
    // 原生为 turn-tail 挂载点承载，安卓改为 reducer 落卡，差异见 ChatItem.DeliverablesCard 注释）
    r.register(NodeKeys.TURN_TAIL) { node ->
        DeliverablesCardView(payloadOf(node) as ChatItem.DeliverablesCard)
    }
    // plan（A6 计划正文卡）：markdown 图标 + 计划标题 + 「查看计划」，点开全屏 sheet 渲染
    // 正文（可滚动可复制）；评审请求在途时隐藏（只显评审卡，去重），评审结束本卡保留留档
    r.register(NodeKeys.PLAN) { node ->
        PlanCardView(payloadOf(node) as ChatItem.PlanCard)
    }
}

// NOTE_ROW_KINDS 已删除：A8 决策后 NoteRow 仅剩 APPROVAL 一类（approval 注册处单独登记），
// 不再有"多 kind 共用一个 emoji 渲染器"的形态；原 noteIcon emoji 映射随之删除
// （指导书 A8 验收：grep MiniNoteRow|noteIcon 应 0 命中，不留定义）。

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
        UserBubble(
            text = item.text,
            modifier = Modifier.widthIn(max = 320.dp),
            // A3：reducer 已解析的 @ 引用（refs 非空才启用 chip 渲染，乐观项同样生效）
            enableRefs = item.refs.isNotEmpty(),
        )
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

// goal/change → 中文一句话（GoalHistoryView 单条/展开明细共用；旧 ChatScreen 分支 when 原样迁入）。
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

// NoteRow 的 emoji 图标映射已删除（A8：transcript 渲染路径禁止 emoji 承载信息）。

// todo 清单卡已删除（A8 丙：TODO 只留 TodoDock + todo_write 工具行，与原生一致——
// 同一份清单不再两处显示；TodoEntry 类型保留，供 GoalTodoStore/TodoDock/工具行使用）。

// ============================================================================
// 任务 3.8「消息动作栏」（原生 conversation.chat.assistant-actions 槽对应面）：
// 已提交完成的助手消息块底部一行三枚 16dp tertiary 小图标钮——
//  - 复制：最终 text blocks 全文（reasoning 不含），经宿主口写剪贴板；
//  - 👍/👎：A7 弹窗对齐——双向均弹同一 FeedbackDialog（标题「提交反馈」+ 分类 chip 组 +
//    详情输入）；已评级再点同向 = 直接撤回（不弹窗，原生 action.*Active 语义）；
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
    // A7：👍/👎 共用 FeedbackDialog（pendingDirection 非空即弹窗；提交时带分类与详情）
    var pendingDirection by remember { mutableStateOf<Boolean?>(null) }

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
        ) {
            // 已评同向 = 直接撤回（原生 action.likeActive；不再弹窗）
            if (myRating == "positive") host.submitFeedback(messageId, positive = true, note = null)
            else pendingDirection = true
        }
        ActionIcon(
            DshIcons.Dislike, if (myRating == "negative") "撤回踩" else "踩",
            active = myRating == "negative",
        ) {
            if (myRating == "negative") host.submitFeedback(messageId, positive = false, note = null)
            else pendingDirection = false
        }
        ActionIcon(DshIcons.Fork, "分支会话") { host.forkSession(seq) }
    }

    pendingDirection?.let { positive ->
        FeedbackDialog(
            positive = positive,
            onDismiss = { pendingDirection = null },
            onSubmit = { note, category ->
                pendingDirection = null
                host.submitFeedback(messageId, positive = positive, note = note, category = category)
            },
        )
    }
}

/**
 * A7 反馈弹窗（原生 dsh-client-ui-message-feedback FeedbackDialog 对应面）：
 * 标题「提交反馈」（dialog.title）+ 分类 chip 组（category.* zh 词典，含「其他」）+
 * 详情输入（dialog.hint 提示；UTF-8 字节上限 8192 = 宿主 maxNoteBytes，超限显示
 * 「描述太长，请缩短后再提交」且不提交）。提交/取消关闭弹窗；提交结果由 store 层
 * 经 chatNotice/chatError 可见反馈（成功「感谢你的反馈」/失败「反馈保存失败」/
 * 冲突「这条反馈已在别处改动，已显示最新状态」）。
 */
@Composable
private fun FeedbackDialog(
    positive: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (note: String?, category: String?) -> Unit,
) {
    val c = DshTheme.colors
    var category by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    // 超限判定（原生 note-too-large → error.noteTooLarge 同款文案）：实时提示且闸住提交
    val tooLarge = AssistantActionWire.noteTooLarge(note.ifBlank { null })
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("提交反馈", style = MaterialTheme.typography.titleSmall) },
        text = {
            Column {
                Text(
                    "反馈分类",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.height(6.dp))
                // 分类 chip 组：单选（原生 dialog.categories；key 为 wire 值）
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryChips(
                        entries = AssistantActionWire.FEEDBACK_CATEGORIES.take(4),
                        selected = category,
                        onSelect = { category = if (category == it) null else it },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CategoryChips(
                        entries = AssistantActionWire.FEEDBACK_CATEGORIES.drop(4),
                        selected = category,
                        onSelect = { category = if (category == it) null else it },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "反馈详情",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.height(4.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    placeholder = { Text("说说哪里不满意…", style = MaterialTheme.typography.bodySmall) },
                    supportingText = {
                        if (tooLarge) {
                            // 原生 error.noteTooLarge 同款文案
                            Text("描述太长，请缩短后再提交", style = MaterialTheme.typography.labelSmall, color = c.error)
                        }
                    },
                    isError = tooLarge,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    // 原生 dialog.hint：提交内容含当前对话日志
                    "填写详情以帮助我们改进体验，提交内容会包括当前对话的日志",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = { onSubmit(note.trim().ifBlank { null }, category) },
                enabled = !tooLarge, // 超限不提交（原生提交闸同款）
            ) { Text("提交") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

// 分类 chip 单行（FeedbackDialog 内部件）：选中 accent 实底，未选描边灰字。
@Composable
private fun CategoryChips(
    entries: List<Pair<String, String>>,
    selected: String?,
    onSelect: (String) -> Unit,
) {
    val c = DshTheme.colors
    entries.forEach { (key, label) ->
        val active = selected == key
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) c.onBrandPrimary else c.labelSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(DshRadius.pill))
                .background(if (active) c.brandPrimary else c.bgBase)
                .clickable { onSelect(key) }
                .padding(horizontal = 10.dp, vertical = 5.dp),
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

/**
 * 组合内读取「工作步骤展示」档位（供非参数化的注册器 lambda 使用）。
 * 独立成函数是为了让 [NodeRenderers] 内部的读取点只有一处。
 */
@androidx.compose.runtime.Composable
private fun collectStepDetail(): cloud.chii.dshmobile.store.UiPrefs.StepDetail =
    cloud.chii.dshmobile.store.UiPrefs.stepDetail.collectAsStateWithLifecycle().value

@androidx.compose.runtime.Composable
private fun presentationPolicyOf(
    mode: cloud.chii.dshmobile.store.UiPrefs.StepDetail,
): cloud.chii.dshmobile.store.PresentationPolicy =
    cloud.chii.dshmobile.store.presentationPolicyOf(mode)

/**
 * 「有回复正文」判定——对标原生 `hasAssistantReplyContent`（`contract/assistant-content.ts`）。
 *
 * 只有含非空 Text 块的 assistant 消息才算"回复"，才配拥有动作栏；
 * 纯推理 / 纯工具调用的步骤不算。原生据此把动作栏挂在回复上，而不是每个 step 上。
 */
internal fun hasReplyContent(blocks: List<cloud.chii.dshmobile.model.ContentBlock>): Boolean =
    blocks.any { it is cloud.chii.dshmobile.model.ContentBlock.Text && it.text.isNotBlank() }
