package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 任务 4.2「@ 引用」：fileReferences/list 拉取 + @ token 语法纯逻辑（单测面）。
 *
 * 原生实证（源码核实 2026-12-06）：
 *  - @ token 语法照抄 dsh-file-reference/src/grammar.ts（activeAtToken，grammar.ts:26-38）：
 *    `@` 只有在行首或空白后才算触发（邮箱 a@b 不触发）；普通 token 到首个空白截止；
 *    `@"` 开引号形态允许路径含空白，到下一个 `"` 截止。安卓手机端输入光标恒在草稿末尾，
 *    cursor 取 line.length（草稿尾部 @词触发菜单）。
 *  - 注入形态照抄 formatFileMention（grammar.ts:48-60）：引用最终就是 **prompt 里的 @路径纯文本**——
 *    原生 dsh-client-ui-reference/src/client/index.ts 的 inputTrigger codec serialize 是恒等
 *    （index.ts:170-172 `serialize: ref => Promise.resolve(ref)`），onPick 产出的 ref 文本
 *    （index.ts:131-148，formatFileMention 结果）原样进 session/prompt 的 content 文本，无独立
 *    引用标记/附件结构；识别语义靠宿主系统提示中的 FILE_REFERENCE_PROMPT 指引
 *    （dsh-file-reference/src/index.ts:18）。规则：目录 = `@路径/`（尾斜杠表目录）；
 *    路径含空白用 `@"路径"` 引号形态；目录且 preserveQuote → `@"路径/`（引号保持开着可继续下钻）；
 *    路径含控制字符或 `"` → 无法安全表示，返回 null。
 *  - 默认动词（方案 §5 阶段 4.2「进入目录为默认、选中次级」）：原生 onPick（client/index.ts:131-148）
 *    目录行 settle = 整体原子引用，drill 动作（Tab/行尾 chevron/面包屑）= 保留下钻文本 + 菜单继续
 *    （`{ text: mention, continue: true }`）。手机端按方案反转：点目录条目 = drill（默认），
 *    长按/行尾图标 = 选中注入（次级）。drill 展开后 query 变成 `路径/`，继续 list 过滤。
 */

/** 候选条目（安卓侧防御式解析后的形态；public：经 AppViewModel 流转发给 Compose UI）。 */
data class FileRefCandidate(val path: String, val isDirectory: Boolean)

/** 草稿末尾活跃的 @ token（对齐原生 ActiveAtToken，grammar.ts:15-19）。 */
data class ActiveAtToken(val prefix: String, val query: String, val quoted: Boolean)

/** @ token 语法 + 注入文本构造（纯函数，单测面；不动 Compose、不持状态）。 */
object FileReferenceLogic {

    /**
     * 提取光标处活跃 @ token（照抄 grammar.ts:26-38 activeAtToken）。
     * `@` 须在行首或空白后（`(?:^|\s)`），普通 token 到首个空白截止，`@"` 开引号形态到 `"` 截止。
     * 手机端无光标操作，调用方传 cursor = draft.length（尾部触发）。
     */
    fun activeAtToken(line: String, cursor: Int = line.length): ActiveAtToken? {
        val before = line.substring(0, cursor.coerceIn(0, line.length))
        // 引号形态：`@"已输入文本` 结尾（空白引导的 @" 开头，引号未闭合）
        val quoted = Regex("""(?:^|\s)(@"([^"]*))$""").find(before)
        if (quoted != null) {
            return ActiveAtToken(prefix = quoted.groupValues[1], query = quoted.groupValues[2], quoted = true)
        }
        // 普通形态：`@` 后到首个空白前的连续非空白（可为空 = 刚敲完 @ 列根目录）
        val plain = Regex("""(?:^|\s)(@([^\s]*))$""").find(before) ?: return null
        return ActiveAtToken(prefix = plain.groupValues[1], query = plain.groupValues[2], quoted = false)
    }

    /**
     * 选中路径 → 注入文本（照抄 grammar.ts:48-60 formatFileMention；原生行号见类注释）。
     * 目录补尾斜杠；含空白用引号；quoted 目录引号保持开着；无法安全表示返回 null。
     */
    fun formatMention(path: String, isDirectory: Boolean, preserveQuote: Boolean = false): String? {
        val p = if (isDirectory) "$path/" else path
        if (Regex("""[\u0000-\u001f\u007f-\u009f"]""").containsMatchIn(p)) return null
        val quoted = preserveQuote || Regex("""\s""").containsMatchIn(p)
        if (!quoted) return "@$p"
        return if (isDirectory) "@\"$p" else "@\"$p\""
    }

    /**
     * 默认动词「进入目录」（原生 drill，client/index.ts:139-141）：把草稿里的活跃 token 换成
     * 目录 mention（`@路径/`，引号形态保持开），菜单继续过滤（drill 后 query 即新路径）。
     */
    fun applyDrill(draft: String, token: ActiveAtToken, directoryPath: String): String {
        val mention = formatMention(directoryPath, isDirectory = true, preserveQuote = token.quoted) ?: return draft
        return draft.removeSuffix(token.prefix) + mention
    }

    /**
     * 次级动词「选中此项」（原生 settle 注入，client/index.ts:143-148）：把活跃 token 换成
     * 最终引用文本（文件/目录原子引用），菜单关闭（token 消失后不再触发）。
     */
    fun applyPick(draft: String, token: ActiveAtToken, path: String, isDirectory: Boolean): String {
        val mention = formatMention(path, isDirectory, preserveQuote = token.quoted) ?: return draft
        return draft.removeSuffix(token.prefix) + mention
    }

    /** fileReferences/list 回值解析：根 {value:[{path,kind}]} → 候选；防御式（残缺跳过）。 */
    fun parseCandidates(root: JsonObject?): List<FileRefCandidate> {
        val arr = root?.get("value") as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val path = o.str("path")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            FileRefCandidate(path = path, isDirectory = o.str("kind") == "directory")
        }
    }
}

/**
 * @ 文件引用 store：query 防抖 300ms 拉取 fileReferences/list（单飞：新请求取消在途延迟任务），
 * 候选缓存于 [candidates] 供 @ 菜单渲染。会话关闭 reset 清空。
 */
internal class FileReferenceStore(
    private val scope: CoroutineScope,
    private val sessionId: () -> String?,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO, // 单测注入虚拟时间调度器
) {

    /** 最近一次 query 的候选（菜单数据源；query 变更由防抖拉取覆盖）。 */
    val candidates = MutableStateFlow<List<FileRefCandidate>>(emptyList())

    /** 单飞在途任务（防抖窗口内的连续输入只发最后一次 rpc）。 */
    private var job: Job? = null

    /** 窗口内最新 query（窗口到期时只发这个末次输入）。 */
    private var pendingQuery: String? = null

    /**
     * 按 query 拉取候选：300ms 防抖（对齐任务口径），失败静默清空（菜单消失，不打断输入）。
     * 窗口语义为首键锚定的固定 300ms 窗口：窗口内后续输入只更新待发 query，不再重置计时
     * ——300ms 内连击 N 次恰好合并为 1 次末次 rpc（与 FileReferenceStoreTest 虚拟时间口径一致）。
     */
    fun request(query: String) {
        if (job?.isActive == true) {
            // 防抖窗口在途：只记末次 query，窗口到期一并发出
            pendingQuery = query
            return
        }
        pendingQuery = query
        job = scope.launch(ioDispatcher) {
            delay(300) // 防抖窗口：连续敲路径字符只发末次
            val q = pendingQuery
            pendingQuery = null
            val sid = sessionId() ?: return@launch
            runCatching {
                // fileReferences/list：{agentId,query} 顶层直传（NO_WRAP，同 commands/list 信封）
                rpc(RemoteSpec.FILE_REFERENCES_LIST, buildJsonObject {
                    put("agentId", sid)
                    put("query", q)
                })
            }.onSuccess { res -> candidates.value = FileReferenceLogic.parseCandidates(res) }
                .onFailure { candidates.value = emptyList() }
        }
    }

    /** 会话关闭/换代：清候选并取消在途请求（重进会话由输入重新触发）。 */
    fun reset() {
        job?.cancel()
        job = null
        pendingQuery = null
        candidates.value = emptyList()
    }
}
