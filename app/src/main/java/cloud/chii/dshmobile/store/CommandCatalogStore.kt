package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * 任务 4.3「动态命令目录」（方案 §5 阶段 4.3 / §3.4 缺陷）：替代写死的 SlashCommand enum。
 *
 * 原生实证（阶段 4.3 wire 核实结论，全部照实落地）：
 *  - commands/list（dsh-commands/lib/typert.remote-client.d.ts:19）：入参 {agentId}（顶层直传），
 *    回值 readonly CommandDescriptor[] = {definitionId?, name, description, input?{hint,attachments?}}
 *    （dsh-commands/src/types.ts:57-66）。wire 上**没有** group / aliases 字段——原生客户端按
 *    definitionId 分组（dsh-client-ui-commands/src/client/presentation.ts + builtin.ts BUILTINS：
 *    goal/plan/feedback → Add 组，compact/permission/export → Commands 组），中文别名走 locale 表
 *    （dsh-commands/src/builtin.ts builtinCommandTokens.zh：目标/计划/反馈/压缩/权限/导出）。
 *    本文件照实客户端折叠，并防御式接受目录下发 group/aliases（未来 wire 扩展）。
 *  - commands/change（dsh-commands/src/types.ts:82-93）：注册表变更事件，**空 payload**，
 *    仅作失效信号；原生 CommandDirectory.invalidateAll() 软失效——旧快照继续可用、后台重拉
 *    （directory.ts:69-71）。安卓照此口径：收到事件即重拉，拉取期间旧列表继续供应。
 *  - skills/list（dsh-api-session-controller/lib/typert.remote-client.d.ts:112 + types.ts:228-240）：
 *    入参 request{sessionId}，回值 {skills:[{path?, name, description, whenToUse?, modelInvocable}]}。
 *    技能**不**走 commands/execute：原生 dsh-client-ui-skill（src/client/index.ts:225-228）选中技能
 *    后落 plain text `/name `，随普通 prompt 发送——宿主预步（dsh-tool-skill）识别行首 /技能名
 *    后注入技能正文。安卓照实：技能项也组装 "/name args" 走 vm.send（普通消息通道），
 *    由宿主同一预步语义承接。
 *  - 同名先判命令：原生命令 source order=1、技能 order=2（各自 index.ts），同名时命令胜出。
 *  - 离线兜底：原生目录 failed 时 '/' 菜单无命令行；安卓按任务要求回退内置六命令
 *    （goal/plan/feedback/compact/permission/export + 中文别名），注释即「离线兜底」。
 */

/** 目录中的一条命令（防御式解析后的安卓侧形态；public：经 AppViewModel 流转发给 Compose UI）。 */
data class CatalogCommand(
    val definitionId: String?,
    val name: String,
    val description: String,
    /** 目录显式下发的分组（原生 wire 无此字段，恒为 null）；null 时按 definitionId/name 折叠。 */
    val group: String? = null,
    /** 目录显式下发的中文别名；null 时内置六命令走 [CommandCatalogLogic.BUILTIN_ZH] 兜底。 */
    val aliases: List<String>? = null,
)

/** 目录中的一条技能（skills/list 折叠；安卓菜单只用 name/description；public 同上）。 */
data class CatalogSkill(val name: String, val description: String)

/**
 * 目录纯逻辑（单测面）：wire 解析、分组折叠、别名兜底、菜单数据组装、过滤。
 * 不持有状态、不触碰 Compose（public：SlashMenuItem 经 Compose 公开参数传递）。
 */
object CommandCatalogLogic {

    /** 菜单分组名（对齐原生 PopupSelectView 的 Add / Commands 两节；技能为安卓新增的 Skills 节）。 */
    const val GROUP_ADD = "Add"
    const val GROUP_COMMANDS = "Commands"
    const val GROUP_SKILLS = "Skills"

    /**
     * 内置六命令 → definitionId（照抄原生 dsh-commands/src/builtin.ts:12-19 的 BUILTINS 表），
     * 用于分组折叠与中文别名兜底的判定。
     */
    val BUILTIN_DEFINITION_IDS: Map<String, String> = mapOf(
        "goal" to "@deepseek-ai/dsh-command-goal",
        "plan" to "@deepseek-ai/dsh-plan-mode",
        "feedback" to "@deepseek-ai/dsh-command-feedback",
        "compact" to "@deepseek-ai/dsh-command-compact",
        "permission" to "@deepseek-ai/dsh-permission-presets",
        "export" to "@deepseek-ai/dsh-session-log-export",
    )

    /** 内置六命令的中文别名（照抄原生 builtin.ts:22-29 builtinCommandTokens.zh）。 */
    val BUILTIN_ZH: Map<String, String> = mapOf(
        "goal" to "目标", "plan" to "计划", "feedback" to "反馈",
        "compact" to "压缩", "permission" to "权限", "export" to "导出",
    )

    /** 内置六命令的描述文案（离线兜底行用；与旧 SlashCommand enum 的 detail 一致）。 */
    val BUILTIN_DESCRIPTIONS: Map<String, String> = mapOf(
        "goal" to "设定当前会话的目标", "plan" to "让 DSH 先制定执行计划",
        "feedback" to "提交使用反馈", "compact" to "压缩当前会话上下文",
        "permission" to "调整当前会话的权限模式", "export" to "导出当前会话内容",
    )

    /**
     * commands/list 回值 → 目录条目。防御式：根非数组/元素残缺按缺字段跳过；
     * group/aliases 为未来 wire 扩展预留（原生当前不下发，缺省 null）。
     */
    fun parseCommands(root: JsonObject?): List<CatalogCommand> {
        val arr = root?.get("value") as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val group = o.str("group")
            val aliases = (o["aliases"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
                ?.takeIf { it.isNotEmpty() }
            CatalogCommand(
                definitionId = o.str("definitionId"),
                name = name,
                description = o.str("description") ?: "",
                group = group,
                aliases = aliases,
            )
        }
    }

    /** skills/list 回值 {skills:[…]} → 技能条目；防御式（缺 name 跳过）。 */
    fun parseSkills(root: JsonObject?): List<CatalogSkill> {
        val arr = root.obj()?.get("value").obj()?.get("skills") as? kotlinx.serialization.json.JsonArray
            ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CatalogSkill(name = name, description = o.str("description") ?: "")
        }
    }

    /** 分组折叠：目录显式 group 优先；否则按原生口径——goal/plan/feedback → Add，其余 → Commands。 */
    fun groupOf(cmd: CatalogCommand): String = cmd.group ?: run {
        val builtinName = BUILTIN_DEFINITION_IDS.entries
            .firstOrNull { it.value == cmd.definitionId }?.key
        when (builtinName ?: cmd.name.lowercase()) {
            "goal", "plan", "feedback" -> GROUP_ADD
            else -> GROUP_COMMANDS
        }
    }

    /** 中文别名解析：目录下发 aliases 优先；否则内置六命令走 BUILTIN_ZH 硬编码兜底。 */
    fun aliasesOf(cmd: CatalogCommand): List<String> = cmd.aliases
        ?: listOfNotNull(BUILTIN_ZH[cmd.name.lowercase()])

    /**
     * 离线兜底（任务要求）：目录加载失败或为空 → 回退内置六命令
     * （definitionId 带上，保证分组/别名折叠与在线目录一致）。
     */
    fun fallbackCommands(): List<CatalogCommand> = listOf("goal", "plan", "feedback", "compact", "permission", "export")
        .map { name ->
            CatalogCommand(
                definitionId = BUILTIN_DEFINITION_IDS[name],
                name = name,
                description = BUILTIN_DESCRIPTIONS[name] ?: "",
            )
        }

    /** 目录可用性折叠：拉取成功且非空 → 目录；否则兜底（注释即「离线兜底」）。 */
    fun effectiveCommands(commands: List<CatalogCommand>, loaded: Boolean): List<CatalogCommand> =
        if (loaded && commands.isNotEmpty()) commands else fallbackCommands()

    /** 菜单行：kind 区分命令（commands/execute 通道）/ 技能（plain-text prompt 通道）/ 本地特判项。 */
    enum class Kind { Command, Skill, LocalPermission }

    /** 菜单数据模型：name 为无斜杠命令名/技能名（执行时组 "/name args"）。 */
    data class SlashMenuItem(
        val name: String,
        val title: String,
        val detail: String,
        val group: String,
        val kind: Kind,
    )

    /**
     * 菜单数据组装：目录命令（Add/Commands 组）+ 技能（Skills 组）+ Permission 本地固定项。
     *  - Permission 仍走本地 sheet（权限 pill 同源 permissionPresets/catalog），固定项，
     *    目录里若有同名命令则由本地项顶替（同名先判命令 → 命中本地特判，见 ChatScreen 分流）；
     *  - 技能与命令同名 → 丢弃技能行（原生 order：命令 1、技能 2，先判命令）。
     */
    fun buildMenuItems(commands: List<CatalogCommand>, skills: List<CatalogSkill>): List<SlashMenuItem> {
        // 命令行（保留目录顺序；组序 Add → Commands 由下方按首现排序，对齐原生 groupOptions）
        val commandItems = commands.map { cmd ->
            val zh = aliasesOf(cmd).firstOrNull()
            SlashMenuItem(
                name = cmd.name,
                title = if (zh != null) "$zh /${cmd.name}" else "/${cmd.name}",
                detail = cmd.description,
                group = groupOf(cmd),
                kind = Kind.Command,
            )
        }
        // 技能行：同名（忽略大小写）先判命令 → 丢弃技能
        val commandNames = commands.map { it.name.lowercase() }.toSet()
        val skillItems = skills.filter { it.name.lowercase() !in commandNames }.map { s ->
            SlashMenuItem(
                name = s.name,
                title = "/${s.name}",
                detail = s.description,
                group = GROUP_SKILLS,
                kind = Kind.Skill,
            )
        }
        // Permission 本地固定项（目录 permission 命令被顶替，避免双行）
        val localPermission = SlashMenuItem(
            name = "permission",
            title = "权限 /permission",
            detail = BUILTIN_DESCRIPTIONS["permission"] ?: "",
            group = GROUP_COMMANDS,
            kind = Kind.LocalPermission,
        )
        val all = commandItems.filter { it.name.lowercase() != "permission" } + skillItems + localPermission
        // 分组排序：Add → Commands → Skills（组内保持目录顺序；无 Add/Skills 时自然塌缩）
        val order = listOf(GROUP_ADD, GROUP_COMMANDS, GROUP_SKILLS)
        return all.sortedBy { item -> order.indexOf(item.group).let { if (it < 0) order.size else it } }
    }

    /**
     * query 过滤（纯函数，§9）：title（含中文别名/中文名）或 name contains 匹配（忽略大小写）；
     * 空 query 返回全部。输出保持 [items] 的组序（调用方据此渲染分组标题与高亮索引）。
     */
    fun filterMenuItems(query: String, items: List<SlashMenuItem>): List<SlashMenuItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.filter { it.title.lowercase().contains(q) || it.name.lowercase().contains(q) }
    }
}

/**
 * 命令/技能目录 store：打开会话时拉 commands/list + skills/list（单飞），
 * commands/change 事件软失效重拉（旧快照继续供应，对齐原生 invalidateAll 口径）。
 */
internal class CommandCatalogStore(
    private val scope: CoroutineScope,
    private val sessionId: () -> String?,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO, // 单测注入 Unconfined
) {

    /** 目录命令（原始目录，未折叠兜底；effectiveCommands 在逻辑层折叠）。 */
    val commands = MutableStateFlow<List<CatalogCommand>>(emptyList())

    /** 技能目录。 */
    val skills = MutableStateFlow<List<CatalogSkill>>(emptyList())

    /** 目录是否成功拉取过（false → 菜单走离线兜底六命令）。 */
    val loaded = MutableStateFlow(false)

    /** 单飞在途标记（对齐原生 single-flight：并发触发只发一次 rpc）。 */
    private var inFlight = false

    /**
     * 首次需要时拉目录（打开会话/菜单展开均可触发；单飞）。命令与技能独立拉取，
     * 任一失败不拖垮另一路（原生 ui-skill：「failed fetch must not poison the key」）。
     */
    fun ensureLoaded() {
        if (inFlight) return
        val sid = sessionId() ?: return
        inFlight = true
        scope.launch(ioDispatcher) {
            // commands/list：{agentId} 顶层直传（NO_WRAP，同 goals 域端点信封）
            runCatching {
                rpc(RemoteSpec.COMMANDS_LIST, buildJsonObject { put("agentId", sid) })
            }.onSuccess { res ->
                val parsed = CommandCatalogLogic.parseCommands(res)
                commands.value = parsed
                loaded.value = true // 空目录也是「成功加载」（走目录口径，兜底仍由 effective 折叠）
            }.onFailure {
                loaded.value = false // 拉取失败 → effective 折叠到离线兜底
            }
            // skills/list：{sessionId} 包 request 信封
            runCatching {
                rpc(RemoteSpec.SKILLS_LIST, buildJsonObject { put("sessionId", sid) })
            }.onSuccess { res ->
                skills.value = CommandCatalogLogic.parseSkills(res)
            }.onFailure {
                skills.value = emptyList() // 技能目录失败 → 菜单只出命令（不兜底技能）
            }
            inFlight = false
        }
    }

    /**
     * follow 帧透传入口：commands/change（空 payload）→ 软失效重拉。
     * 拉取完成前旧 commands/skills 继续供应（原生 invalidateAll 软失效口径）。
     */
    fun observeFrame(json: JsonObject) {
        if (json.str("type") != "event") return
        val ev = json["event"].obj() ?: return
        if (ev.str("type") == "commands/change") ensureLoaded()
    }

    /** 会话关闭/换代：目录清空（重进会话由 ensureLoaded 重拉）。 */
    fun reset() {
        commands.value = emptyList()
        skills.value = emptyList()
        loaded.value = false
    }
}
