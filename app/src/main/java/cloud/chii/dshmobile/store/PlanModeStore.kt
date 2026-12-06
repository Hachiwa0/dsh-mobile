package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 任务 3.4「计划模式」：composer 计划 chip 的状态源（store 层，不动 domain/ 与 reducer）。
 *
 * 原生实证（阶段 3.4 wire 核实结论，全部照实落地）：
 *  - 状态：`plan` 投影 {active, pending}（dsh-plan-mode/src/types.ts PlanProjection）。
 *    active = 最后一条 plan/mode 事件记录的开关；pending = 已记录的 /plan 选择目标态
 *    尚未落到 active（原生 chip 用 `pending ? !active : active` 折叠宿主值，不客户端乐观）。
 *  - 事件：plan/mode {active:boolean}（1.3 已核实的 wire，快照 records 亦含历史事件）。
 *  - 开关 wire：commands/execute 通道（dsh-client-ui-plan/src/client/index.ts:121-124
 *    exitPlanMode = ctx.remote.commands.execute(sessionId, '/plan off', [])）；
 *    开启 = '/plan'（dsh-plan-mode/src/index.ts:143：`args.trim() !== 'off'` 即 wanted on，
 *    即 /plan 与 /plan on 等价、/plan off 关闭——照实采用 '/plan' 与 '/plan off' 两条线）。
 *  - 安卓口径：本端点按后**乐观置 pending**，收到宿主回执事件（plan/mode）后以事件值为准
 *    并清 pending（任务要求「本端开关后收到宿主回执事件为准」）。
 */
internal class PlanModeProjection {

    /** plan/mode 记录的计划模式开关（宿主权威；快照折叠历史后与 reducer 视角一致）。 */
    val active = MutableStateFlow(false)

    /** 本端已发出 /plan 选择但宿主回执未到（chip 禁用防抖；宿主事件到达即清）。 */
    val pending = MutableStateFlow(false)

    /** chip 有效目标态（原生折叠口径 `pending ? !active : active`）。 */
    val effective: Boolean get() = if (pending.value) !active.value else active.value

    /** 单条事件推进（type=事件名，data=事件 data 对象）；非 plan/mode 静默跳过。 */
    fun observeEvent(type: String?, d: JsonObject?) {
        if (type != "plan/mode") return
        // wire 严谨：active 必须是 JSON 布尔（booleanOrNull；字符串 "true" 拒收）
        val v = (d?.get("active") as? kotlinx.serialization.json.JsonPrimitive)
            ?.takeIf { !it.isString }?.booleanOrNull ?: return
        active.value = v
        pending.value = false // 宿主回执为准：任何 plan/mode 事件落地即代表选择已结算
    }

    /** 本端发起开关（乐观 pending；wire 失败由调用方回滚）。 */
    fun requestToggle(on: Boolean) {
        if (active.value == on) return
        pending.value = true
    }

    /** wire 失败回滚：撤销乐观 pending（chip 回到宿主已记录状态）。 */
    fun rollback() {
        pending.value = false
    }

    /** 会话关闭/换代：全量复位（重连由快照重建）。 */
    fun reset() {
        active.value = false
        pending.value = false
    }
}

/**
 * 计划模式 store：折叠 follow 帧流（event + snapshot records，同 GoalTodoStore 口径），
 * 开关走 commands/execute（信封 NO_WRAP：{agentId,line,submittedAttachments[]}）。
 */
internal class PlanModeStore(
    private val scope: CoroutineScope,
    private val sessionId: () -> String?,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
) {

    val projection = PlanModeProjection()
    val active get() = projection.active
    val pending get() = projection.pending

    /** follow 帧透传入口：snapshot（折 records）/ event 两型都推进投影。 */
    fun observeFrame(json: JsonObject) {
        when (json.str("type")) {
            "event" -> (json["event"] as? JsonObject)?.let { ev ->
                projection.observeEvent(ev.str("type"), ev["data"].obj())
            }
            "snapshot" -> (json["records"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { r ->
                (r as? JsonObject)?.get("event").obj()?.let { ev ->
                    projection.observeEvent(ev.str("type"), ev["data"].obj())
                }
            }
        }
    }

    /** 会话关闭/重连换代：投影清空（重连由新快照重建）。 */
    fun reset() = projection.reset()

    /**
     * 开关计划模式：乐观 pending → commands/execute('/plan' | '/plan off')；
     * 成功后等宿主 plan/mode 回执事件收敛（onResult 仅用于失败回滚/提示）。
     * wire 纯函数 [planCommandLine] 供单测断言字面量。
     */
    fun toggle(on: Boolean, onResult: (ok: Boolean, msg: String?) -> Unit) {
        val sid = sessionId()
        if (sid == null) {
            onResult(false, "当前没有打开的会话")
            return
        }
        projection.requestToggle(on)
        scope.launch(Dispatchers.IO) {
            runCatching {
                rpc(RemoteSpec.COMMANDS_EXECUTE, buildJsonObject {
                    put("agentId", sid)
                    put("line", planCommandLine(on))
                    put("submittedAttachments", buildJsonArray { })
                })
            }.onSuccess { res ->
                // 命令层 error（如 plan-mode 未组装）→ 回滚乐观 pending 并提示
                val r = res["value"].obj()?.get("result").obj()
                if (r?.str("kind") == "error") {
                    scope.launch(Dispatchers.Main) { projection.rollback() }
                    onResult(false, r.str("text") ?: "计划模式切换失败")
                } else {
                    onResult(true, null) // 权威状态由随后的 plan/mode 事件推进
                }
            }.onFailure { e ->
                scope.launch(Dispatchers.Main) { projection.rollback() }
                onResult(false, e.message ?: "计划模式切换失败")
            }
        }
    }
}

/** /plan 开关命令行（wire 字面量唯一组包点，单测断言用）。 */
internal fun planCommandLine(on: Boolean): String = if (on) "/plan" else "/plan off"
