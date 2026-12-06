package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.ui.components.ChatNodeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 任务 A2.2「JOB 实卡」的宿主口实现（ChatNodeHost.killJob/expandJobOutput/collapseJobOutput/
 * jobOutput 背后）：transcript 内嵌任务卡专属的轻量 job/follow 控制器。
 *
 * 与 JobsPanel（抽屉）的关系：行折叠/输出流纯逻辑直接复用 [JobsFolder]（同一份纯函数——
 * applyFollowFrame 的 opened/output/status 三帧口径、applyLifecycle 的 registered→settled
 * 状态机），不复制解析代码；差别只在生命周期——抽屉是「抽屉开才拉 list 流」，本控制器是
 * 「卡展开才拉该任务 follow 流、收起即断」（指导书 A2.2），且不依赖抽屉是否打开。
 * gateway/sessionId/scope 注入（同 JobsPanel 约定，AppViewModel 300 行红线零改动）。
 */
class JobTranscriptLive(
    private val gateway: () -> DshGateway?,
    private val sessionId: () -> String?,
    private val scope: CoroutineScope,
) {
    /** jobId → 输出视图（text 累计 / done 终结；与 ChatNodeHost.JobOutputView 对应）。 */
    val outputs = MutableStateFlow<Map<String, ChatNodeHost.JobOutputView>>(emptyMap())

    // 展开中的 follow 流（一次只挂一张卡；收起即断）
    private var followStream: MuxStream? = null
    private var followJobId: String? = null

    @Volatile
    private var gen = 0L

    private val killCalls = mutableMapOf<String, Job>()

    /** 展开卡：开 job/follow 流（旧流先断，代际守卫同 JobsPanel.expandRow）。 */
    fun expand(jobId: String) {
        if (followJobId == jobId) return
        collapse()
        val g = gateway() ?: return
        val myGen = ++gen
        followJobId = jobId
        mark(jobId) { ChatNodeHost.JobOutputView("", false) }
        followStream = g.openStream(
            endpoint = RemoteSpec.JOB_FOLLOW.name,
            args = RemoteSpec.JOB_FOLLOW.wrap(buildJsonObject {
                sessionId()?.let { put("sessionId", it) }
                put("jobId", jobId)
            }),
            onFrame = { el ->
                val f = el as? JsonObject ?: return@openStream
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch // 旧流迟到帧丢弃
                    mark(jobId) { cur ->
                        // 复用 JobsPanel 纯逻辑：opened/output/status 三帧 → 输出累计/终结
                        val row = JobsFolder.applyFollowFrame(
                            JobRow(jobId = jobId, kind = null, label = "", status = JobLifecycle.Running,
                                detail = null, startedAt = null, finishedAt = null,
                                outputText = cur.text, followDone = cur.done),
                            f,
                        )
                        ChatNodeHost.JobOutputView(
                            text = row?.outputText ?: cur.text,
                            done = row?.followDone ?: cur.done,
                        )
                    }
                }
            },
            onEnd = { _ ->
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch
                    mark(jobId) { it.copy(done = true) }
                }
            },
        )
    }

    /** 收起卡：断 follow 流（收起即断流），终结视图。 */
    fun collapse() {
        gen++
        gateway()?.closeStream(followStream)
        followStream = null
        val old = followJobId
        followJobId = null
        if (old != null) mark(old) { it.copy(done = true) }
    }

    /** job/kill 一发即走（两次点击确认由 JobCardView 的 StopConfirmGate 承担）。 */
    fun kill(jobId: String) {
        val g = gateway() ?: return
        val sid = sessionId() ?: return
        killCalls.remove(jobId)?.cancel()
        killCalls[jobId] = scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.JOB_KILL, buildJsonObject {
                    put("sessionId", sid)
                    put("jobId", jobId)
                })
            }
        }
    }

    /** 离开会话/组合时整体断流（MessageList onDispose 调用）。 */
    fun dispose() {
        collapse()
        killCalls.values.forEach { it.cancel() }
        killCalls.clear()
    }

    private fun mark(jobId: String, transform: (ChatNodeHost.JobOutputView) -> ChatNodeHost.JobOutputView) {
        outputs.value = outputs.value + (jobId to transform(outputs.value[jobId] ?: ChatNodeHost.JobOutputView("", true)))
    }
}
