package cloud.chii.dshmobile.data

import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ErrKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 任务 0.3「wire 契约层」：所有 RPC 端点与参数信封形状的唯一声明表。
 *
 * 背景：此前每个调用点人肉 `putJsonObject("request") / putJsonObject("_request")` 包装参数，
 * 端点名字符串散落在 store 层各处。本表把「端点名 → 信封形状」集中声明（信封形状以
 * 既有调用点的实际行为为准，行为不变）：
 *  - typert 描述符要求按参数名包装：多数 session/workspace 端点包在 `request` 里，
 *    `session/list` 包在 `_request` 里（DESIGN-v0.4.md 附录 A）；
 *  - `commands/execute`、`$events/result` 参数顶层直传（无包装）；
 *  - `session/modelCatalog`、`permissionPresets/catalog` 无参数，args 为空对象且不包装。
 *
 * 调用方式：`gateway.rpc(RemoteSpec.SESSION_PAGE, buildJsonObject { …内层参数… })`，
 * 信封由 spec.wrap 统一加壳。端点名只允许出现在本表里。
 */
data class RemoteSpec(val name: String, val wrap: (JsonObject) -> JsonObject) {

    /** 统一入口：包装后再交给底层传输。 */
    fun pack(args: JsonObject): JsonObject = wrap(args)

    companion object {
        /** 顶层直传（无包装）的端点用：恒等包装。 */
        private val NO_WRAP: (JsonObject) -> JsonObject = { it }

        /** 按参数名包一层信封（如 request / _request），内层键保持原样。 */
        private fun wrappedIn(key: String): (JsonObject) -> JsonObject = { args ->
            buildJsonObject { putJsonObject(key) { args.forEach { (k, v) -> put(k, v) } } }
        }

        // ---- 会话目录 / 元信息 ----

        /** session/list：args 包 `_request`（配对验证与会话列表共用；现状传空对象）。 */
        val SESSION_LIST = RemoteSpec("session/list", wrappedIn("_request"))

        /** session/search：args 包 `request`（{query}）。 */
        val SESSION_SEARCH = RemoteSpec("session/search", wrappedIn("request"))

        /** session/rename：args 包 `request`（{sessionId,title}）。 */
        val SESSION_RENAME = RemoteSpec("session/rename", wrappedIn("request"))

        /** session/create：args 包 `request`（{sessionId?}，可复用既有会话）。 */
        val SESSION_CREATE = RemoteSpec("session/create", wrappedIn("request"))

        // ---- 单会话操作 ----

        /** session/cancel：args 包 `request`（{sessionId}）。 */
        val SESSION_CANCEL = RemoteSpec("session/cancel", wrappedIn("request"))

        /** session/state：args 包 `request`（{sessionId}）。 */
        val SESSION_STATE = RemoteSpec("session/state", wrappedIn("request"))

        /** session/projections：args 包 `request`（{sessionId}）。 */
        val SESSION_PROJECTIONS = RemoteSpec("session/projections", wrappedIn("request"))

        /** session/page：args 包 `request`（{address,maxMessages,turnWindow?,beforeSeq?}）。 */
        val SESSION_PAGE = RemoteSpec("session/page", wrappedIn("request"))

        /** session/attachment：args 包 `request`（{sessionId,attachment{…}}）。 */
        val SESSION_ATTACHMENT = RemoteSpec("session/attachment", wrappedIn("request"))

        /** session/prompt：args 包 `request`（{requestId,sessionId,mode,clientTimeZone,content[]}）。 */
        val SESSION_PROMPT = RemoteSpec("session/prompt", wrappedIn("request"))

        /** session/selectModel：args 包 `request`（{sessionId,provider,model,reasoningEffort?}）。 */
        val SESSION_SELECT_MODEL = RemoteSpec("session/selectModel", wrappedIn("request"))

        /**
         * session/updateQueue：args 包 `request`（{sessionId,itemId,action}，任务 3.1 真队列）。
         * 原生签名（dsh-api-session-controller/src/types.ts:354-360 + index.ts:509）：
         * action = {kind:"edit",content:[{type:"text",text}]} | {kind:"remove"} | {kind:"steer"}；
         * 回值 {accepted:true}。
         */
        val SESSION_UPDATE_QUEUE = RemoteSpec("session/updateQueue", wrappedIn("request"))

        /** session/modelCatalog：无参数端点（现状传空对象且不包装）。 */
        val SESSION_MODEL_CATALOG = RemoteSpec("session/modelCatalog", NO_WRAP)

        /**
         * session/fork（任务 3.8「消息动作栏·分支」）：args 包 `request`
         * （{sessionId, atSeq?, allowMigration?}，dsh-api-session-controller/src/index.ts:448 +
         * types.ts:310-317）。atSeq 缺省选最近完成回合前缀；回值 {sessionId} = 新会话 id。
         */
        val SESSION_FORK = RemoteSpec("session/fork", wrappedIn("request"))

        // ---- 消息反馈（任务 3.8；独立 typert rpc，非 $events 通道）----
        // 原生 wire 基准：dsh-message-feedback/src/index.ts 的 MessageFeedbackService
        // （TypertRemoteService，命名空间 'messageFeedback'，index.ts:113）+ 调用方
        // dsh-client-ui-message-feedback/src/client/controller.ts:190-216。

        /** messageFeedback/list：args 包 `request`（{sessionId}），回值 {items:[{messageId,rating,note?,version,…}]}。 */
        val MESSAGE_FEEDBACK_LIST = RemoteSpec("messageFeedback/list", wrappedIn("request"))

        /** messageFeedback/put：args 包 `request`（{sessionId,messageId,rating,note?,ifVersion}）。 */
        val MESSAGE_FEEDBACK_PUT = RemoteSpec("messageFeedback/put", wrappedIn("request"))

        /** messageFeedback/delete：args 包 `request`（{sessionId,messageId,ifVersion}）——撤回已记录评级。 */
        val MESSAGE_FEEDBACK_DELETE = RemoteSpec("messageFeedback/delete", wrappedIn("request"))

        // ---- workspace 归置（回值带 pinned/archived 全量集合）----

        /** workspace/pinSession：args 包 `request`（{sessionId}）。 */
        val WORKSPACE_PIN_SESSION = RemoteSpec("workspace/pinSession", wrappedIn("request"))

        /** workspace/unpinSession：args 包 `request`（{sessionId}）。 */
        val WORKSPACE_UNPIN_SESSION = RemoteSpec("workspace/unpinSession", wrappedIn("request"))

        /** workspace/archiveSession：args 包 `request`（{sessionId}）。 */
        val WORKSPACE_ARCHIVE_SESSION = RemoteSpec("workspace/archiveSession", wrappedIn("request"))

        /** workspace/unarchiveSession：args 包 `request`（{sessionId}）。 */
        val WORKSPACE_UNARCHIVE_SESSION = RemoteSpec("workspace/unarchiveSession", wrappedIn("request"))

        // ---- 其他 ----

        // ---- 命令目录 / 技能目录（任务 4.3「动态命令目录」）----
        // 原生 wire 基准（源码核实，非 golden 实抓）：
        //  - commands/list（dsh-commands/lib/typert.remote-client.d.ts:19）：
        //    TypertRemoteMethod<{ agentId: SessionId }, readonly CommandDescriptor[]>，
        //    agent 参数 wire 名 agentId（lookup 型，顶层直传）→ 信封 NO_WRAP，与 goals/* 同款；
        //    回值元素 {definitionId?, name, description, input?{hint, attachments?}} —— 注意原生
        //    CommandDescriptor（dsh-commands/src/types.ts:57-66）wire 上**没有** group/aliases 字段，
        //    分组（Add/Commands）与中文别名（目标/计划/反馈/压缩/权限/导出）都是客户端按
        //    definitionId（dsh-commands/src/builtin.ts BUILTINS）+ locale 表自行折叠的。
        //  - skills/list（dsh-api-session-controller/lib/typert.remote-client.d.ts:112）：
        //    TypertRemoteMethod<{ request: SkillListRequest }, SkillListValue> —— 参数包 `request`
        //    信封；回值 {skills:[{path?, name, description, whenToUse?, modelInvocable}]}
        //    （dsh-api-session-controller/src/types.ts:228-240）。
        //  - commands/change：宿主注册表事件，mode emit、**空 payload**
        //    （dsh-commands/src/types.ts:82-93 'commands/change'(): void），仅作失效信号 → 目录重拉。

        /** commands/list：args 顶层直传（{agentId}），回值 CommandDescriptor[]（见上注释）。 */
        val COMMANDS_LIST = RemoteSpec("commands/list", NO_WRAP)

        /** skills/list：args 包 `request`（{sessionId}），回值 {skills:[…]}（见上注释）。 */
        val SKILLS_LIST = RemoteSpec("skills/list", wrappedIn("request"))

        /** commands/execute：参数顶层直传（{agentId,line,submittedAttachments[]}）。 */
        val COMMANDS_EXECUTE = RemoteSpec("commands/execute", NO_WRAP)

        /** $events/result：交互应答，参数顶层直传（{clientId,eventId,outcome}）。 */
        val EVENTS_RESULT = RemoteSpec("\$events/result", NO_WRAP)

        /** permissionPresets/catalog：无参数端点（现状传空对象且不包装）。 */
        val PERMISSION_PRESETS_CATALOG = RemoteSpec("permissionPresets/catalog", NO_WRAP)

        // ---- jobs 后台任务（任务 4.4，原生参照 dsh-api-job-controller/src/index.ts）----
        // 原生 wire 基准（源码核实 2026-12-06，命名空间 'job'，JobController constructor 第二参）：
        //  - job/list（index.ts:76，@Remote({mode:'stream'})）：args {sessionId}（JobListRequest，
        //    types.ts:19-21）→ 信封 wrappedIn("request")；帧 JobListFrame {type:"rows",
        //    jobs:[JobView...]}（types.ts:29-33，整集替换语义）；行模型 JobView
        //    （dsh-jobs/src/view.ts:70-131：id/kind/label/owner?/status/progress?/detail?/
        //    startedAt/finishedAt?/output{total,earliest}）。
        //  - job/follow（index.ts:91，stream）：args {sessionId?, jobId, from?}（JobFollowRequest，
        //    types.ts:64-80）；帧 opened{job,from} / output{chunks,next,lossy?} / status{job}
        //    （types.ts:83-112）。手机端「展开行才开 follow 拉输出流，收起即断」。
        //  - job/kill（index.ts:109，unary）：args {sessionId, jobId}（JobKillRequest）→
        //    JobKillValue {outcome:"requested"|"already-finished"}；未知/不可见 job 抛
        //    'job/not-found'（index.ts:117）。

        /** job/list：会话可见任务整集流（stream），args 包 `request`（{sessionId}）。 */
        val JOB_LIST = RemoteSpec("job/list", wrappedIn("request"))

        /** job/follow：单任务输出观察流（stream），args 包 `request`（{sessionId?, jobId, from?}）。 */
        val JOB_FOLLOW = RemoteSpec("job/follow", wrappedIn("request"))

        /** job/kill：人工停止（unary），args 包 `request`（{sessionId, jobId}）。 */
        val JOB_KILL = RemoteSpec("job/kill", wrappedIn("request"))

        // ---- @ 文件引用（任务 4.2，原生参照 dsh-api-session-controller/src/file-references.ts）----
        // 原生 wire 基准（源码核实 2026-12-06）：
        //  - 端点 fileReferences/list（file-references.ts:34-39 @Remote，命名空间 'fileReferences'，
        //    第二参 'sessionFileReferences'）；生成描述符 lib/typert.remote-client.d.ts:86：
        //    TypertRemoteMethod<{ agentId: SessionId, query: string }, FileReferenceCandidate[]>——
        //    agent 参数 wire 名 agentId（lookup 型，按会话身份解析，顶层直传）→ 信封 NO_WRAP，
        //    与 commands/list 同款；query = `@` 或 `@"` 之后的路径前缀文本。
        //  - 回值 FileReferenceCandidate[]（dsh-file-reference/src/types.ts:8-14）：
        //    { path: string, kind: "file" | "directory" }，纯路径候选，目录条目保持补全继续下钻。

        /** fileReferences/list：args 顶层直传（{agentId,query}），回值 FileReferenceCandidate[]（见上注释）。 */
        val FILE_REFERENCES_LIST = RemoteSpec("fileReferences/list", NO_WRAP)

        // ---- schedule 定时任务（任务 4.5，原生参照 dsh-schedule/src/index.ts ScheduleService，
        //      TypertRemoteService，命名空间 'schedule'，index.ts:223）----
        // wire 基准（源码核实 2026-12-06）：
        //  - schedule/catalog（index.ts:440 @Remote）：无参数（原生 catalog()），回值
        //    ScheduleCatalogEntry[]（types.ts:452-476：结构化 record 按 kind 分型 + status/
        //    target/updatedAt；列表 wire 不是 rrule 字符串）→ 信封 NO_WRAP（空对象）。
        //  - schedule/create（index.ts:362）：args 包 `request`（{title,prompt,timing}）；
        //    guided 四档 timing 统一 {kind:"rrule", rrule:"DTSTART…\nRRULE:…"}（原生编辑器
        //    dsh-client-ui-schedule editor-timing.ts timingFromDraft:189-203 同口径）。
        //  - schedule/edit（index.ts:536）：args 包 `request`
        //    （{id, action:"update", patch:{title?,prompt?,timing?}, expectedUpdatedAt?} |
        //     {id, action:"delete", expectedUpdatedAt?}；types.ts:545-564）。
        //  - schedule/run（index.ts:494）：args 包 `request`（{id}）= 立即运行，不消耗
        //    下一次计划触发；回值 code=schedule_execution_pending 表示已有执行占位。

        /** schedule/catalog：宿主定时任务全量清单（无参数端点，空对象且不包装）。 */
        val SCHEDULE_CATALOG = RemoteSpec("schedule/catalog", NO_WRAP)

        /** schedule/create：新建任务，args 包 `request`（{title,prompt,timing}）。 */
        val SCHEDULE_CREATE = RemoteSpec("schedule/create", wrappedIn("request"))

        /** schedule/edit：更新/删除（action=update|delete），args 包 `request`。 */
        val SCHEDULE_EDIT = RemoteSpec("schedule/edit", wrappedIn("request"))

        /** schedule/run：立即运行一次，args 包 `request`（{id}）。 */
        val SCHEDULE_RUN = RemoteSpec("schedule/run", wrappedIn("request"))

        // ---- goal 域（任务 3.3 GoalBar，原生参照 dsh-goal/lib/typert.remote-client.js）----        // typert 描述符：agent 参数 wire 名 agentId（lookup 型，顶层直传），ref/request 均
        // source:'json' 按参数名顶层直传 —— 信封与 commands/execute 同为 NO_WRAP。

        /** goals/edit：CAS 改目标文本（{agentId, ref{id,revision}, request{objective}}）。 */
        val GOALS_EDIT = RemoteSpec("goals/edit", NO_WRAP)

        /** goals/pause：CAS 暂停（{agentId, ref{id,revision}}）。 */
        val GOALS_PAUSE = RemoteSpec("goals/pause", NO_WRAP)

        /** goals/resume：CAS 恢复（{agentId, ref{id,revision}}）。 */
        val GOALS_RESUME = RemoteSpec("goals/resume", NO_WRAP)

        /** goals/clear：CAS 清除目标（{agentId, ref{id,revision}}）。 */
        val GOALS_CLEAR = RemoteSpec("goals/clear", NO_WRAP)

        // ---- mux 流端点（openStream 用；信封规则与 unary 一致）----

        /** session/follow：会话消息流，args 包 `request`（{address,assistantStream,maxMessages}）。 */
        val SESSION_FOLLOW = RemoteSpec("session/follow", wrappedIn("request"))

        /** workspace/follow：目录分组流，无参数（现有调用点传空对象且不包装）。 */
        val WORKSPACE_FOLLOW = RemoteSpec("workspace/follow", NO_WRAP)

        /**
         * session/control：宿主级投影控制流（openStream 用，任务 3.1 队列镜像）。
         * 无参数端点（原生 @Remote({mode:'stream'}) control 只带 signal，index.ts:630）。
         * 帧：baseline{value.projections[<sid>].values} / projection{sessionId,seq,changes[{key,val}]}，
         * 队列取 key="inbox" 的投影值 {'next-turn':[{id,placement,content[]}]}（types.ts:595-604）。
         */
        val SESSION_CONTROL = RemoteSpec("session/control", NO_WRAP)

        /**
         * session/observeState：会话被动状态全量替换流（openStream 用，指导书 B4）。
         * 原生 wire 基准（dsh-api-session-controller/src/index.ts:586 @Remote({mode:'stream'})）：
         * args 包 `request`（SessionStateRequest = {sessionId}，types.ts:624-626），
         * 与 session/follow 同款信封；帧 item value 即完整 SessionState 对象
         * （state/controller.ts:45-48 逐帧 yield 全量替换，首帧即当前值）：
         * {cursor,active,running,queue,pendingInput:["approval"|"question"|"other"]}。
         */
        val SESSION_OBSERVE_STATE = RemoteSpec("session/observeState", wrappedIn("request"))

        /** $events：交互事件流，args 为空对象且不包装。 */
        val EVENTS_STREAM = RemoteSpec("\$events", NO_WRAP)
    }
}

/**
 * 服务端 error payload 的结构化分型（任务 0.3）：先按 JSON 解析 raw，
 * 取 `error.code` / `error.message` 字段映射 ErrKind；解析不出结构化字段时返回 null，
 * 由调用方回退到既有正则 classify（行为兼容）。
 */
fun classifyServerPayload(raw: String): AppError? {
    val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    val err = obj["error"] as? JsonObject ?: return null
    val code = (err["code"] as? JsonPrimitive)?.contentOrNull ?: return null
    val msg = (err["message"] as? JsonPrimitive)?.contentOrNull ?: raw
    return AppError(kindByCode(code), msg)
}

/** code → ErrKind（与 AppViewModelModels.classify 的 GatewayException 分支规则一致）。 */
private fun kindByCode(code: String): ErrKind = when {
    code == "gateway/unauthorized" -> ErrKind.Unauthorized
    code.startsWith("gateway/input") -> ErrKind.Protocol
    code.contains("rate") || code.contains("busy") -> ErrKind.RateLimited
    else -> ErrKind.Server
}
