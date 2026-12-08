package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 任务 3.2/3.3：TodoDock 与 GoalBar 的宿主投影状态（当前 todos 清单 / 当前 goal 对象）。
 *
 * 权威数据链路：与 reducer 相同的 session/follow 帧流（ChatStore.collect 循环透传），
 * 本 store 独立解析 todo/write 与 goal/change 两种事件的 data —— 不改 reducer 行为、
 * golden 断言不变（reducer 的 transcript 卡照旧）。wire 结构（原生 1.3 已核实）：
 *  - todo/write  {todos:[{content,status}]} 整表快照（空表 = 清空，dock 不占位）；
 *  - goal/change 非 clear：{version, operation, goal:{id,revision,objective,phase,…}}
 *    （dsh-goal/src/domain.ts:23-32 GoalSnapshotChangeMeta）；
 *    clear：{operation:'clear', cleared:{id,revision}} → currentGoal 归 null。
 *
 * 快照帧（type=snapshot）里的 records 含历史事件（重连重新 follow 全量重置），
 * 同样按顺序折叠，保证重连后 dock 状态与 reducer 视角一致。
 */

/** 当前 goal 投影（GoalBar 契约）：CAS ref（id+revision）+ 展示字段。 */
data class GoalState(
    val id: String,
    val revision: Long,
    val objective: String,
    /** 持久相位：active/paused/blocked/complete（dsh-goal/src/types.ts:48-53）。 */
    val phase: String,
) {
    /** complete 不再渲染条（原生 GoalBar.tsx：phase==='complete' → return null）。 */
    val visible: Boolean get() = phase != "complete"
}

/**
 * 投影折叠器（纯状态机，单测直接驱动）：observeEvent 按事件序推 currentTodos/currentGoal。
 * 不解析其他事件；未知事件静默跳过（与 reducer 的未识别事件口径一致）。
 */
internal class GoalTodoProjection {

    /** 当前 todo 清单（最新快照整表）；null = 尚未收到任何 todo/write（dock 不占位）。 */
    val currentTodos = MutableStateFlow<List<ChatItem.TodoEntry>?>(null)

    /** 当前 goal；null = 无目标（create 前 / clear 后 / complete 由 visible 过滤）。 */
    val currentGoal = MutableStateFlow<GoalState?>(null)

    /** 单条事件推进：type = 事件名，data = 事件 data 对象。 */
    fun observeEvent(type: String?, d: JsonObject?) {
        when (type) {
            "todo/write" -> currentTodos.value = parseTodos((d?.get("todos") as? JsonArray).orEmpty())
            "turn/start" -> currentTodos.value = null
            "goal/change" -> onGoalChange(d)
        }
    }

    /** Explicit null clears the card; an absent key preserves legacy event replay. */
    fun observeSnapshotValues(values: JsonObject) {
        when (val todos = values["todos"]) {
            JsonNull -> currentTodos.value = null
            is JsonArray -> currentTodos.value = parseTodos(todos)
            else -> Unit
        }
        val goal = values["goal"]
        if (goal == JsonNull) currentGoal.value = null
        else goal.obj()?.get("goal").obj()?.let(::applyGoal)
    }

    private fun parseTodos(arr: List<kotlinx.serialization.json.JsonElement>) = arr.mapNotNull { entry ->
        val todo = entry.obj() ?: return@mapNotNull null
        val content = todo.str("content") ?: return@mapNotNull null
        ChatItem.TodoEntry(content, todo.str("status") ?: "pending")
    }

    /** goal/change：快照型 mutation 取 goal 字段；clear 归 null。 */
    private fun onGoalChange(d: JsonObject?) {
        val op = d?.str("operation") ?: return
        if (op == "clear") {
            currentGoal.value = null
            return
        }
        d["goal"].obj()?.let(::applyGoal)
    }

    private fun applyGoal(g: JsonObject) {
        val id = g.str("id") ?: return
        val revision = (g["revision"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return
        val objective = g.str("objective") ?: return
        currentGoal.value = GoalState(
            id = id,
            revision = revision,
            objective = objective,
            phase = g.str("phase") ?: "active",
        )
    }
}

/**
 * 会话级 Todo/Goal 投影 store：折叠 follow 帧流 + goals 命名空间 CAS 变更（任务 3.3 GoalBar 操作）。
 * rpc 信封与错误口径同 ChatStore（失败抛 GatewayException，由调用方 classify）。
 */
internal class GoalTodoStore(
    private val scope: CoroutineScope,
    private val sessionId: () -> String?,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
) {
    /** 投影状态（TodoDock/GoalBar 数据源）。 */
    val projection = GoalTodoProjection()
    val currentTodos get() = projection.currentTodos
    val currentGoal get() = projection.currentGoal

    /** 遗留操作错误文案（dock 条内红字展示，点击清除；口径同 QueueDock）。 */
    val opError = MutableStateFlow<String?>(null)

    /** follow 帧透传入口：snapshot（折 records）/ event 两型都推进投影。 */
    fun observeFrame(json: JsonObject) {
        when (json.str("type")) {
            "event" -> (json["event"] as? JsonObject)?.let { ev ->
                projection.observeEvent(ev.str("type"), ev["data"].obj())
            }
            "snapshot" -> {
                (json["records"] as? JsonArray).orEmpty().forEach { record ->
                    record.obj()?.get("event").obj()?.let { ev ->
                        projection.observeEvent(ev.str("type"), ev["data"].obj())
                    }
                }
                json["projections"].obj()?.get("values").obj()?.let(projection::observeSnapshotValues)
            }
        }
    }

    /** 会话关闭/重连换代：投影清空（重连由新快照重建）。 */
    fun reset() {
        projection.currentTodos.value = null
        projection.currentGoal.value = null
        opError.value = null
    }

    // ---- GoalBar 三个变更动作（异步落 wire；结果经 onResult 回调回 ChatStore 写 notice/error）----

    /** 编辑目标文本：goals/edit（CAS）。onResult(ok, message) 在主线程外回调。 */
    fun editGoal(objective: String, onResult: (ok: Boolean, msg: String?) -> Unit) = mutate(RemoteSpec.GOALS_EDIT, objective, onResult)

    /** 暂停 / 恢复 / 清除。 */
    fun pauseGoal(onResult: (Boolean, String?) -> Unit) = mutate(RemoteSpec.GOALS_PAUSE, null, onResult)
    fun resumeGoal(onResult: (Boolean, String?) -> Unit) = mutate(RemoteSpec.GOALS_RESUME, null, onResult)
    fun clearGoal(onResult: (Boolean, String?) -> Unit) = mutate(RemoteSpec.GOALS_CLEAR, null, onResult)

    /** 统一 goals 命名空间调用：objective 仅 edit 携带（request{objective}）。 */
    private fun mutate(spec: RemoteSpec, objective: String?, onResult: (Boolean, String?) -> Unit) {
        val g = projection.currentGoal.value
        val sid = sessionId()
        if (g == null || sid == null) {
            onResult(false, "当前没有可操作的目标")
            return
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                rpc(spec, buildJsonObject {
                    put("agentId", sid)
                    putJsonObject("ref") { put("id", g.id); put("revision", g.revision) }
                    if (objective != null) {
                        putJsonObject("request") { put("objective", objective) }
                    }
                })
            }.onSuccess {
                onResult(true, null) // 新投影由随后的 goal/change 事件推进（权威在宿主）
            }.onFailure { e ->
                onResult(false, e.message ?: "目标操作失败")
            }
        }
    }
}
