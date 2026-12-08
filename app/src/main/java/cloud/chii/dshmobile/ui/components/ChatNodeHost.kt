package cloud.chii.dshmobile.ui.components

import android.graphics.Bitmap
import androidx.compose.runtime.staticCompositionLocalOf
import cloud.chii.dshmobile.model.ChatItem

// 节点宿主动作口（自 NodeRenderers.kt 拆出，文件压回 600 行红线内）。
// renderer 只收 ChatNode，需要回宿主的动作走这里——保持 registry 可脱离 UI 单测。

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
