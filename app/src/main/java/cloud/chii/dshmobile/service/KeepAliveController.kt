package cloud.chii.dshmobile.service

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.domain.ConnState
import cloud.chii.dshmobile.domain.liveProcessOf
import cloud.chii.dshmobile.store.ChatStore
import cloud.chii.dshmobile.store.InteractionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * A1 保活协调器（App 级单例，由 AppViewModel 装配）：
 * 观察 ChatStore.chatMeta.running / QueueStore 队列 / InteractionStore.pending，
 * 按 [KeepAlivePolicy.shouldRun] 启停 [SessionKeepAliveService]。
 * VM 只保留装配与一行前台钩子（≤300 行约束），启停决策不进 VM。
 */
internal class KeepAliveController(
    private val context: Context,
    private val chatStore: ChatStore,
    private val interactions: InteractionStore,
    private val scope: CoroutineScope,
    private val screen: MutableStateFlow<Screen>,
) {

    /** 通知渲染数据（service 订阅；从 service 拿不到 compose 状态，故由这里投影）。 */
    data class KeepAliveState(
        val sessionId: String = "",
        val title: String = "",
        val activity: String = "",
        val running: Boolean = false,
        val elapsedMs: Long = 0,
    )

    companion object {
        /** service / 前台钩子访问入口（App 进程内唯一实例）。 */
        @Volatile
        var instance: KeepAliveController? = null
            private set
    }

    private val _state = MutableStateFlow(KeepAliveState())
    val state: StateFlow<KeepAliveState> get() = _state

    private var serviceUp = false
    private var startedElapsedMs = 0L
    private var userDismissed = false // 划掉通知 = 本会话后台暂停；回前台清除并重新 follow
    private var seqAtOffline = -1 // Offline 时本地 chatItems 行数快照（最简「尾 seq」替代）

    init {
        instance = this
        observeWork()
        observeConnForRecovery()
    }

    /** 核心：工作信号组合 → policy 判定 → 启/停前台服务。 */
    private fun observeWork() {
        scope.launch {
            combine(
                chatStore.chatMeta,
                chatStore.queue.items,
                interactions.pending,
            ) { meta, queue, pending ->
                Triple(meta, queue.size, pending.size)
            }.collect { (meta, queued, pending) ->
                val run = KeepAlivePolicy.shouldRun(meta.running, queued, pending, userDismissed)
                if (run) {
                    if (!serviceUp) startService()
                    refreshActivity(meta.running)
                } else if (serviceUp) {
                    stopService()
                }
            }
        }
        // 活动文案低频刷新：chatTail 变化时重算 liveProcessOf 产物
        scope.launch {
            chatStore.chatTail.collect { if (serviceUp) refreshActivity(chatStore.chatMeta.value.running) }
        }
    }

    /** 进程回收恢复（指导书 A1.4）：Offline → Live 转换时对比本地快照，断流期间有补齐就提示一句。 */
    private fun observeConnForRecovery() {
        scope.launch {
            chatStore.connState.collect { st ->
                when (st) {
                    ConnState.Offline -> seqAtOffline = chatStore.chatItems.value.size
                    // 依赖说明：回前台重连后 reducer 走 snapshot 全量重置（session/page 兜底由
                    // ChatStore.connect + follow 承担）；这里只做最简「发生了什么」提示。
                    ConnState.Live -> {
                        if (seqAtOffline >= 0 && chatStore.chatItems.value.size != seqAtOffline) {
                            chatStore.chatNotice.value = "连接已恢复，期间进度已从宿主补齐"
                        }
                        seqAtOffline = -1
                    }
                    else -> {}
                }
            }
        }
    }

    private fun startService() {
        serviceUp = true
        startedElapsedMs = SystemClock.elapsedRealtime()
        val meta = chatStore.chatMeta.value
        _state.value = KeepAliveState(
            sessionId = currentSessionId(),
            title = meta.title ?: "会话",
            activity = activityText(),
            running = meta.running,
            elapsedMs = 0,
        )
        runCatching {
            context.startForegroundService(
                Intent(context, SessionKeepAliveService::class.java)
            )
        }
    }

    private fun stopService() {
        serviceUp = false
        context.stopService(Intent(context, SessionKeepAliveService::class.java))
        _state.value = KeepAliveState()
    }

    /** 通知文案：复用 domain liveProcessOf（工具行 → 类别+detail；拿不到就退化「回合运行中」）。 */
    private fun activityText(): String {
        val tail = chatStore.chatTail.value ?: return "回合运行中"
        return liveProcessOf(tail.runningToolName, tail.runningToolArgsSoFar, tail.lastReasoningTail)
            .title.ifBlank { "回合运行中" }
    }

    private fun refreshActivity(running: Boolean) {
        val s = _state.value
        if (s.sessionId.isBlank()) return
        _state.value = s.copy(
            activity = activityText(),
            running = running,
            elapsedMs = SystemClock.elapsedRealtime() - startedElapsedMs,
        )
    }

    private fun currentSessionId(): String = (screen.value as? Screen.Chat)?.sessionId ?: ""

    /** 通知栏「停止」：经现有 ChatStore.cancel 路径（session/cancel），只取消当前正在跑的会话。 */
    fun stopFromNotification() {
        if (currentSessionId().isNotBlank() && currentSessionId() == _state.value.sessionId) {
            chatStore.cancel()
        }
        // 若已切到别的会话（service 记录的会话非当前屏），放弃本地 cancel：
        // 回合归该会话屏管辖，保活仅随当前屏会话联动（policy 下轮自然收敛）
        stopService()
    }

    /** 划掉通知（deleteIntent）：记 userDismissed=true 暂停本会话后台保活；回前台由 [onAppForegrounded] 清除。 */
    fun onDismissed() {
        userDismissed = true
        stopService()
    }

    /** MainActivity.onStart 前台钩子：清除「后台暂停」标记，Offline 时重新 follow（connect 幂等重建流）。 */
    fun onAppForegrounded() {
        if (userDismissed) {
            userDismissed = false
            val meta = chatStore.chatMeta.value
            val queued = chatStore.queue.items.value.size
            val pending = interactions.pending.value.size
            if (KeepAlivePolicy.shouldRun(meta.running, queued, pending, false) && !serviceUp) {
                startService() // policy 重新放行 → 立即恢复前台状态
            }
        }
        // 断线回前台：重新 follow（openChat/connect 路径；snapshot 全量补齐进度）
        if (chatStore.connState.value == ConnState.Offline) {
            val sid = currentSessionId()
            if (sid.isNotBlank()) chatStore.connect(sid)
        }
    }
}
