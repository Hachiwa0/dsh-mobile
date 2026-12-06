package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.SubagentEntryUi
import cloud.chii.dshmobile.SubagentSheetUi
import cloud.chii.dshmobile.SubagentViewUi
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.SessionSummary
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.data.bool
import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.addOlder
import cloud.chii.dshmobile.domain.displayTitle
import cloud.chii.dshmobile.domain.subagentChipOf
import cloud.chii.dshmobile.model.ChatItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * T3.1 搬移：C1 子智能体 chip + 弹层 + 只读视图（SessionListStore 的内部类，
 * 数据全部来自 session/list + session/projections；父会话 follow 流由 ChatStore 持有）。
 * 代码自 AppViewModel 原样搬移，不改行为。
 */
internal class SubagentPanel(
    private val ctx: StoreContext,
    private val sessions: () -> List<SessionSummary>,
    private val chat: ChatStore,
) {

    /** 当前打开会话的子智能体统计 chip（null = 无子会话，chip 隐藏）。 */
    val subagentChip = MutableStateFlow<cloud.chii.dshmobile.domain.SubagentChipState?>(null)
    /** 子智能体弹层数据（null = 关闭）。 */
    val subagentSheet = MutableStateFlow<SubagentSheetUi?>(null)
    /** 子智能体只读视图：消息项（独立 SessionReducer 解析，不改 SessionReducer）。 */
    val subagentViewItems = MutableStateFlow<List<ChatItem>>(emptyList())
    val subagentView = MutableStateFlow(SubagentViewUi())

    internal fun updateChip() {
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId
        subagentChip.value = sid?.let { subagentChipOf(sessions(), it) }
    }

    private var sheetJob: Job? = null

    /** 打开子智能体弹层：session/projections {sessionId} → subagentCatalog（external 跳过）。 */
    fun openSubagentSheet() {
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId ?: return
        sheetJob?.cancel()
        subagentSheet.value = SubagentSheetUi(sid, emptyList(), loading = true)
        sheetJob = ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.SESSION_PROJECTIONS, buildJsonObject {
                    put("sessionId", sid)
                })
            }.onSuccess { res ->
                withContext(Dispatchers.Main) {
                    if ((ctx.screen.value as? Screen.Chat)?.sessionId != sid) return@withContext
                    val v = res["value"].obj()
                    val values = v?.get("values").obj()
                    val catalog = (values?.get("subagentCatalog") as? JsonArray).orEmpty()
                        .filterIsInstance<JsonObject>()
                    val rows = catalog
                        .filter { it.str("mode") != "external" } // external 跳过（catalog.ts）
                        .map { e ->
                            val childId = e.str("id").orEmpty()
                            SubagentEntryUi(
                                sessionId = childId,
                                label = e.str("label"),
                                name = e.str("name"),
                                mode = e.str("mode"),
                                createdAt = e.long("createdAt"),
                                running = sessions()
                                    .firstOrNull { it.sessionId == childId }?.running == true,
                            )
                        }
                    subagentSheet.value = SubagentSheetUi(
                        parentSessionId = sid,
                        entries = rows,
                        loading = false,
                        migrationRequired = v?.str("kind") == "migration-required",
                    )
                }
            }.onFailure {
                withContext(Dispatchers.Main) {
                    if ((ctx.screen.value as? Screen.Chat)?.sessionId == sid) {
                        subagentSheet.value = SubagentSheetUi(sid, emptyList(), loading = false, failed = true)
                    }
                }
            }
        }
    }

    fun closeSubagentSheet() {
        sheetJob?.cancel()
        sheetJob = null
        subagentSheet.value = null
    }

    private var subViewJob: Job? = null

    /**
     * 打开子智能体只读视图（C1/C2）：切 Screen.Subagent（父会话 follow 流保持打开，
     * 返回不丢状态），用 session/page 拉子会话最近 200 条历史，
     * records 走独立 SessionRenderer 实例（SessionReducer(childId).addOlder）解析——
     * 不改 SessionReducer.kt 本身。
     */
    fun openSubagentView(parentId: String, childId: String) {
        val lineage = subagentLineage(parentId, childId) // 先取 lineage（close 后 sheet 置空）
        closeSubagentSheet()
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi(title = lineage, loading = true)
        ctx.screen.value = Screen.Subagent(parentId, childId)
        loadSubagentHistory(parentId, childId)
    }

    /** 标题 lineage（C4 只做一级）：父title › 子label（label ?: name ?: id 短前缀）。 */
    private fun subagentLineage(parentId: String, childId: String): String {
        val parent = sessions().firstOrNull { it.sessionId == parentId }
        val parentTitle = parent?.let { displayTitle(it) } ?: parentId.take(8)
        val child = subagentSheet.value?.entries?.firstOrNull { it.sessionId == childId }
        val childLabel = child?.label ?: child?.name ?: childId.take(8)
        return "$parentTitle › $childLabel"
    }

    private fun loadSubagentHistory(parentId: String, childId: String) {
        val g = ctx.holder.gateway ?: return
        subViewJob?.cancel()
        subViewJob = ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.SESSION_PAGE, buildJsonObject {
                    putJsonObject("address") { put("kind", "session"); put("sessionId", childId) }
                    put("maxMessages", 200)
                })
            }.onSuccess { res ->
                withContext(Dispatchers.Main) {
                    if (ctx.screen.value != Screen.Subagent(parentId, childId)) return@withContext // 已切走
                    // 独立 reducer 实例解析（addOlder 为公开路径；applySnapshot 私有不碰）
                    val r = SessionReducer(childId)
                    val v = res["value"].obj()
                    val records = v?.get("records") as? JsonArray
                    if (records != null) r.addOlder(records, v?.bool("hasMore") ?: false)
                    subagentViewItems.value = r.items()
                    subagentView.value = subagentView.value.copy(loading = false, error = null)
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    if (ctx.screen.value != Screen.Subagent(parentId, childId)) return@withContext
                    subagentView.value = subagentView.value.copy(loading = false, error = classify(e).userMessage)
                }
            }
        }
    }

    /** 返回父会话（不重连：父 follow 流一直在，ChatScreen 状态原样恢复）。 */
    fun closeSubagentView() {
        subViewJob?.cancel()
        subViewJob = null
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi()
        val parent = (ctx.screen.value as? Screen.Subagent)?.parentId ?: return
        // 父流若在只读期间已死（Offline/Idle）→ 走完整重连恢复；否则直接切屏
        if (chat.connState.value == cloud.chii.dshmobile.domain.ConnState.Offline ||
            chat.connState.value == cloud.chii.dshmobile.domain.ConnState.Idle
        ) {
            chat.connect(parent)
        }
        ctx.screen.value = Screen.Chat(parent)
        updateChip()
    }

    /** 解除配对/关闭时清空子智能体相关状态（搜索清空由 SessionListStore 收口）。 */
    internal fun clear() {
        sheetJob?.cancel(); sheetJob = null
        subViewJob?.cancel(); subViewJob = null
        subagentChip.value = null
        subagentSheet.value = null
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi()
    }
}
