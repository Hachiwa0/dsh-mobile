package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.MuxStream
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.longOrNull

/**
 * 任务 4.4「jobs 底部抽屉」数据面（审计方案 §5 阶段 4.4）。
 *
 * 原生参照（dsh-client-ui-jobs/src/client/JobListAction.tsx）：
 *  - 入口在会话头动作槽 'conversation.session.header.actions'（slot-catalog.ts:2092，
 *    id 'job-list'，图标 IconLayersOutlineRegular）——方案要求的 composer 控制行入口按
 *    「若原生放别处按原生」改为顶栏入口（与原生同位），composer 区不动（约束达成）。
 *  - 数据 = job/list 整集流（watchRows）+ 展开行的 job/follow 输出流（observe）。
 *    手机端口径：抽屉展开才开 list 流、收起即断；行展开才开 follow 流、收起即断
 *    （代际守卫同 SubagentPanel 的轻量流模式）。
 *  - job/kill 两次点击：复用 domain/SubagentLive.kt 的 StopConfirmGate（public，无
 *    internal 限制）， armed 3s 窗口内二次点按才发 job/kill（原生 KILL_ARM_MS = 3_000 同窗）。
 *
 * 与 transcript 行共享数据源（要求 3）：1.3 的 job/registered|settled transcript 行
 * （SessionReducerEvents.onJobRegistered/onJobSettled）与本抽屉都源自同一份宿主 job
 * 台账（dsh-jobs 注册表）；抽屉优先 job/list + follow 实时面，transcript 行保持现状不动。
 *
 * 纯逻辑（[JobLifecycle] / [JobRow] / [JobsFolder]）无 Android 依赖，可直接 JVM 单测。
 */

/** 任务生命周期（dsh-jobs/src/view.ts:23 JobStatus 五态）。 */
enum class JobLifecycle {
    Running, Stopping, Completed, Killed, Failed;

    companion object {
        /** wire status → 枚举；未知值防御回落 Failed（终态，不再当作活任务排序）。 */
        fun fromWire(s: String?): JobLifecycle = when (s) {
            "running" -> Running
            "stopping" -> Stopping
            "completed" -> Completed
            "killed" -> Killed
            "failed" -> Failed
            else -> Failed
        }
    }
}

/** 一行任务（JobView 的手机端投影，只留行渲染需要的字段）。 */
data class JobRow(
    val jobId: String,
    val kind: String?,
    val label: String,
    val status: JobLifecycle,
    /** 活任务进度行（JobView.progress）与终态原因（JobView.detail）共用一行展示位。 */
    val detail: String?,
    val startedAt: Long?,
    val finishedAt: Long?,
    /** 输出环总字节数（JobView.output.total；>0 的已结束行仍可展开看留存输出）。 */
    val outputTotal: Long = 0,
    /** 展开行的输出流累计文本（job/follow output chunks 拼接；仅本端 UI 态，不入 wire）。 */
    val outputText: String = "",
    /** 输出流是否已终结（follow status 帧到达 / 行未展开）。 */
    val followDone: Boolean = true,
) {
    val live: Boolean get() = status == JobLifecycle.Running || status == JobLifecycle.Stopping
}

/**
 * job wire 折叠纯逻辑（对齐原生 JobListAction 的 ordered / dotState 语义）。
 */
object JobsFolder {

    // 严格读取小件（ToolViewData.strictString 同口径：JsonNull/数字不误判为文本）。
    private fun kotlinx.serialization.json.JsonElement?.strictString(): String? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    /** JobView JSON → JobRow；缺 id 防御返回 null（整集替换下直接丢弃坏行）。 */
    fun parseJob(o: JsonObject?): JobRow? {
        val id = o?.get("id")?.strictString() ?: return null
        return JobRow(
            jobId = id,
            kind = o.get("kind")?.strictString(),
            label = o.get("label")?.strictString().orEmpty().ifEmpty { id },
            status = JobLifecycle.fromWire(o.get("status")?.strictString()),
            detail = o.get("detail")?.strictString() ?: o.get("progress")?.strictString(),
            startedAt = (o.get("startedAt") as? JsonPrimitive)?.longOrNull,
            finishedAt = (o.get("finishedAt") as? JsonPrimitive)?.longOrNull,
            outputTotal = ((o.get("output") as? JsonObject)?.get("total") as? JsonPrimitive)?.longOrNull ?: 0,
        )
    }

    /** job/list 帧整集替换（{type:"rows", jobs:[…]} → 排序后的行表；非 rows 帧返回 null）。 */
    fun parseRowsFrame(frame: JsonObject?): List<JobRow>? {
        if (frame?.get("type")?.strictString() != "rows") return null
        val arr = (frame["jobs"] as? kotlinx.serialization.json.JsonArray)
            ?.filterIsInstance<JsonObject>() ?: return null
        return ordered(arr.mapNotNull { parseJob(it) })
    }

    /**
     * 排序（原生 JobListAction.ordered 同口径）：活任务在前按 start 升序；已结束按
     * finish 新→旧，同毫秒回退 start 升序（不依赖宿主 map 迭代序）。
     */
    fun ordered(rows: List<JobRow>): List<JobRow> = rows.sortedWith(
        compareByDescending<JobRow> { it.live }
            .thenBy { if (it.live) it.startedAt ?: 0 else 0 }
            .thenByDescending { (it.finishedAt ?: it.startedAt) ?: 0 }
            .thenBy { it.startedAt ?: 0 },
    )

    /**
     * job/registered|settled 事件折叠（registered→settled 状态机；共享数据源的回退面：
     * job/list 流不可用时抽屉仍能从事件面呈现任务）。registered 无同 id 行 → 落 Running 行；
     * settled 同 id 原位结算为终态行（带 detail）；registered 重复到达幂等（首见即定格）。
     */
    fun applyLifecycle(
        rows: List<JobRow>,
        type: String?,
        d: JsonObject?,
    ): List<JobRow> {
        val id = d?.get("jobId")?.strictString() ?: return rows
        val existing = rows.firstOrNull { it.jobId == id }
        return when (type) {
            "job/registered" -> {
                if (existing != null) return rows // 幂等：已登记不重置（防事件重放）
                rows + JobRow(
                    jobId = id,
                    kind = d.get("kind")?.strictString(),
                    label = d.get("label")?.strictString().orEmpty().ifEmpty { id },
                    status = JobLifecycle.Running,
                    detail = null,
                    startedAt = (d.get("startedAt") as? JsonPrimitive)?.longOrNull,
                    finishedAt = null,
                )
            }
            "job/settled" -> {
                if (existing == null) return rows // registered 缺失（异常流）不落孤行
                val settled = existing.copy(
                    status = JobLifecycle.fromWire(d.get("status")?.strictString()),
                    detail = d.get("detail")?.strictString() ?: existing.detail,
                    finishedAt = (d.get("finishedAt") as? JsonPrimitive)?.longOrNull,
                    followDone = true,
                )
                rows.map { if (it.jobId == id) settled else it }
            }
            else -> rows
        }
    }

    /** follow 帧 → 行增量：opened 锚定 + output 追加文本 + status 结算（纯函数）。 */
    fun applyFollowFrame(row: JobRow?, frame: JsonObject?): JobRow? {
        if (row == null || frame == null) return row
        return when (frame.get("type")?.strictString()) {
            "opened" -> row.copy(outputText = "", followDone = false)
            "output" -> {
                val chunks = (frame["chunks"] as? kotlinx.serialization.json.JsonArray)
                    ?.filterIsInstance<JsonObject>().orEmpty()
                val text = chunks.joinToString("") { it.get("text")?.strictString().orEmpty() }
                row.copy(outputText = row.outputText + text)
            }
            "status" -> row.copy(followDone = true)
            else -> row
        }
    }
}

// typealias 需要顶层；收紧到文件内私有。
private typealias JsonElement0 = kotlinx.serialization.json.JsonElement/**
 * 抽屉控制器（UI 态 + 两条流的生命周期）。gateway/scope/sessionId 全部注入，
 * 便于 Compose 侧 remember 组合与未来单测。
 */
class JobsPanel(
    private val gateway: () -> cloud.chii.dshmobile.data.DshGateway?,
    private val sessionId: () -> String?,
    private val scope: CoroutineScope,
) {
    /** 抽屉 UI 态：行表 + 加载/错误标记。 */
    data class Ui(
        val rows: List<JobRow> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        /** 当前展开输出流的任务 id（null = 无展开行，follow 流必然关闭）。 */
        val expandedJobId: String? = null,
    )

    val state = kotlinx.coroutines.flow.MutableStateFlow(Ui())

    // ---- job/list 整集流（展开抽屉才拉，收起即断；代际守卫同 SubagentPanel）----
    private var listStream: MuxStream? = null
    // ---- job/follow 输出流（行展开才拉，收起即断）----
    private var followStream: MuxStream? = null
    private var followJobId: String? = null

    @Volatile
    private var gen = 0L

    private var killJobs = mutableMapOf<String, Job>()

    /** 展开抽屉：置 loading → 开 job/list 流（首帧即整集真相）。 */
    fun openDrawer() {
        val g = gateway() ?: return
        val sid = sessionId() ?: return
        closeDrawer() // 先断旧流（重开 = 代际 +1）
        val myGen = ++gen
        state.value = Ui(loading = true)
        listStream = g.openStream(
            endpoint = RemoteSpec.JOB_LIST.name,
            args = RemoteSpec.JOB_LIST.wrap(buildJsonObject { put("sessionId", sid) }),
            onFrame = { el ->
                val f = el as? JsonObject ?: return@openStream
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch // 旧流迟到帧丢弃
                    val rows = JobsFolder.parseRowsFrame(f) ?: return@launch
                    state.value = state.value.copy(rows = rows, loading = false, error = null)
                }
            },
            onEnd = { err ->
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch
                    state.value = state.value.copy(
                        loading = false,
                        error = err?.let { "任务列表流中断：$it" },
                    )
                    // 流自然中断不再自动重连（与 SubagentPanel 轻量流同口径）
                }
            },
        )
    }

    /** 收起抽屉：断 list 流 + 断 follow 流（收起即断流）。 */
    fun closeDrawer() {
        gen++
        val g = gateway()
        g?.closeStream(listStream)
        g?.closeStream(followStream)
        listStream = null
        followStream = null
        followJobId = null
        state.value = Ui()
    }

    /** 行展开：开该任务 job/follow 流（收旧行流）；行收起走 [collapseRow]。 */
    fun expandRow(jobId: String) {
        if (followJobId == jobId) return
        collapseRow()
        val g = gateway() ?: return
        val sid = sessionId()
        val myGen = ++gen
        followJobId = jobId
        state.value = state.value.copy(expandedJobId = jobId)
        markRow(jobId) { it.copy(outputText = "", followDone = false) }
        followStream = g.openStream(
            endpoint = RemoteSpec.JOB_FOLLOW.name,
            args = RemoteSpec.JOB_FOLLOW.wrap(buildJsonObject {
                if (sid != null) put("sessionId", sid)
                put("jobId", jobId)
            }),
            onFrame = { el ->
                val f = el as? JsonObject ?: return@openStream
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch
                    markRow(jobId) { JobsFolder.applyFollowFrame(it, f) ?: it }
                }
            },
            onEnd = { _ ->
                scope.launch(Dispatchers.Main) {
                    if (myGen != gen) return@launch
                    markRow(jobId) { it.copy(followDone = true) }
                }
            },
        )
    }

    /** 行收起：断 follow 流（收起即断流），清展开标记。 */
    fun collapseRow() {
        gen++
        gateway()?.closeStream(followStream)
        followStream = null
        val old = followJobId
        followJobId = null
        if (old != null) markRow(old) { it.copy(followDone = true) }
        state.value = state.value.copy(expandedJobId = null)
    }

    /**
     * job/kill（一发即走；两次点击确认由 UI 层持 StopConfirmGate，语义同 SubagentPanel.stopChild）。
     * 回值 outcome（requested / already-finished）不落 UI——行状态由 job/list 整集帧收敛。
     */
    fun kill(jobId: String) {
        val g = gateway() ?: return
        val sid = sessionId() ?: return
        val old = killJobs.remove(jobId)
        old?.cancel()
        killJobs[jobId] = scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.JOB_KILL, buildJsonObject {
                    put("sessionId", sid)
                    put("jobId", jobId)
                })
            }
        }
    }

    /** 行内原位更新（主线程）。 */
    private fun markRow(jobId: String, transform: (JobRow) -> JobRow) {
        val rows = state.value.rows
        val i = rows.indexOfFirst { it.jobId == jobId }
        if (i < 0) return
        state.value = state.value.copy(rows = rows.toMutableList().also { it[i] = transform(rows[i]) })
    }
}
