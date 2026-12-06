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
import cloud.chii.dshmobile.domain.canContinueSubagent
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
 * T3.1 搬移 + 任务 4.6「子智能体从只读改活」：
 *  - C1 子智能体 chip + 弹层（数据来自 session/list + session/projections）；
 *  - 视图从「session/page 拉 200 条的只读快照」升级为活通道：对子会话 id 直接开
 *    session/follow 流（ChatStore.connect 支持任意会话 id，但会关掉父流丢状态——
 *    故在面板内自持一条轻量 follow：独立 SessionReducer 实例 + 代际守卫，父流不动）；
 *  - 续聊 = session/prompt 发到子会话 id（wire 与主会话完全一致，仅 sessionId 换成子 id）；
 *  - Stop = session/cancel 发到子会话 id（两次点击防误触的纯状态机在 domain/StopConfirmGate，
 *    由 UI 层持有，这里只提供一发即走的 stop）；
 *  - external 子智能体保持只读并显示「外部子智能体」标记（canContinueSubagent 判定）。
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
    /** 子智能体视图：消息项（独立 SessionReducer 解析，活通道 follow 实时刷新）。 */
    val subagentViewItems = MutableStateFlow<List<ChatItem>>(emptyList())
    val subagentView = MutableStateFlow(SubagentViewUi())

    internal fun updateChip() {
        val sid = (ctx.screen.value as? Screen.Chat)?.sessionId
        subagentChip.value = sid?.let { subagentChipOf(sessions(), it) }
    }

    private var sheetJob: Job? = null

    /** 打开子智能体弹层：session/projections {sessionId} → subagentCatalog。 */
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
                    // 任务 4.6：external 不再剔除（原生 catalog.ts 是剔除口径，本端按卡片要求
                    // 改为带 external 标记进列表，行上显示「外部子智能体」），点击进只读视图
                    val rows = catalog
                        .map { e ->
                            val childId = e.str("id").orEmpty()
                            val mode = e.str("mode")
                            SubagentEntryUi(
                                sessionId = childId,
                                label = e.str("label"),
                                name = e.str("name"),
                                mode = mode,
                                createdAt = e.long("createdAt"),
                                running = sessions()
                                    .firstOrNull { it.sessionId == childId }?.running == true,
                                external = mode == "external",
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

    // ---- 任务 4.6：活通道（子会话 session/follow 流 + 独立 reducer）----

    /** 子会话 follow 流（与父会话 ChatStore 流并行，互不影响）。 */
    private var childWs: cloud.chii.dshmobile.data.MuxStream? = null
    /** 子会话独立 reducer 实例（不碰 ChatStore 的 reducer）。 */
    private var childReducer: SessionReducer? = null
    /** 帧收敛协程（主线程，保证 reducer 单线程）。 */
    private var childCollectJob: Job? = null
    /** 流代际守卫：旧流迟到帧/迟到 onEnd 一律丢弃。 */
    @Volatile
    private var childStreamGen = 0L

    /**
     * 打开子智能体视图（4.6 改活）：先算多级 lineage（close 后 sheet 置空），
     * 切 Screen.Subagent 后直接对子会话 id 开 session/follow 活通道——
     * 快照给历史（替代原 session/page 拉 200 条的只读路径），事件实时续。
     */
    fun openSubagentView(parentId: String, childId: String) {
        val crumbs = subagentLineageCrumbs(parentId, childId)
        val entry = subagentSheet.value?.entries?.firstOrNull { it.sessionId == childId }
        val external = entry?.external == true
        val canContinue = canContinueSubagent(external, entry?.mode)
        closeSubagentSheet()
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi(
            title = crumbs.joinToString(" › "),
            crumbs = crumbs,
            external = external,
            canContinue = canContinue,
        )
        ctx.screen.value = Screen.Subagent(parentId, childId)
        connectChild(childId)
    }

    /**
     * 多级面包屑（任务 4.6）：从子会话沿 session/list 的 parentSessionId 链上溯到根，
     * 倒序输出「根 › … › 父 › 子」。节点标题：子会话用 catalog label ?: name ?: id 短前缀，
     * 祖先用 displayTitle ?: id 短前缀；数据不支持的层级自然截断（链缺失即停）。
     */
    private fun subagentLineageCrumbs(parentId: String, childId: String): List<String> {
        val byId = sessions().associateBy { it.sessionId }
        val child = subagentSheet.value?.entries?.firstOrNull { it.sessionId == childId }
        val childLabel = child?.label ?: child?.name
        // 自子向根收集标题，再倒序成根 → 子
        val chain = ArrayList<String>()
        chain.add(childLabel ?: childId.take(8))
        var cur: String? = parentId
        var guard = 0 // 防环/防超深：最多上溯 8 层（实际数据不会更深）
        while (cur != null && guard < 8) {
            guard++
            val s = byId[cur]
            chain.add(s?.let { displayTitle(it) } ?: cur.take(8))
            cur = s?.parentSessionId
        }
        return chain.asReversed()
    }

    /** 打开子会话 follow 流（轻量版 ChatStore.openStream：独立代际 + 主线程收敛）。 */
    private fun connectChild(childId: String) {
        val g = ctx.holder.gateway ?: return
        closeChildStream()
        val gen = ++childStreamGen
        subagentView.value = subagentView.value.copy(loading = true, error = null)
        ctx.scope.launch(Dispatchers.Main) {
            val r = SessionReducer(childId)
            if (gen != childStreamGen) return@launch // 已切走 → 放弃装配
            childReducer = r
            val stream = g.openStream(
                endpoint = RemoteSpec.SESSION_FOLLOW.name,
                args = RemoteSpec.SESSION_FOLLOW.wrap(buildJsonObject {
                    putJsonObject("address") { put("kind", "session"); put("sessionId", childId) }
                    put("assistantStream", true)
                    put("maxMessages", 200) // 维持原只读路径的 200 条深度
                }),
                onFrame = { el ->
                    // 收敛到主线程再进 reducer（与 ChatStore 相同的单线程约定）
                    val f = el as? JsonObject ?: return@openStream
                    ctx.scope.launch(Dispatchers.Main) {
                        if (gen != childStreamGen) return@launch // 旧流迟到帧丢弃
                        val cur = childReducer ?: return@launch
                        runCatching { cur.applyFrame(f) }
                            .onFailure { e ->
                                subagentView.value = subagentView.value.copy(
                                    error = "帧解析失败：${e.message}",
                                )
                            }
                        subagentViewItems.value = cur.items()
                        subagentView.value = subagentView.value.copy(
                            loading = false,
                            running = cur.meta().running,
                        )
                    }
                },
                onEnd = { err ->
                    ctx.scope.launch(Dispatchers.Main) {
                        if (gen != childStreamGen) return@launch
                        if (err != null) {
                            subagentView.value = subagentView.value.copy(
                                loading = false,
                                error = classify(Exception(err)).userMessage,
                            )
                        }
                        // err == null：服务端正常收尾，保留已收内容，不再自动重连
                    }
                },
            )
            if (gen != childStreamGen) {
                g.closeStream(stream)
                return@launch
            }
            childWs = stream
        }
    }

    /**
     * 续聊发送（4.6）：session/prompt wire 与主会话完全一致（requestId/sessionId/mode/
     * clientTimeZone/content），sessionId 换成子会话 id；乐观项不做——follow 活通道的
     * user/message 事件回来即呈现（与原生子会话续聊口径一致）。
     */
    fun sendToChild(text: String) {
        val g = ctx.holder.gateway ?: return
        val view = ctx.screen.value as? Screen.Subagent ?: return
        val childId = view.childId
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                g.rpc(RemoteSpec.SESSION_PROMPT, buildJsonObject {
                    put("requestId", java.util.UUID.randomUUID().toString())
                    put("sessionId", childId)
                    put("mode", "queue")
                    put("clientTimeZone", java.time.ZoneId.systemDefault().id)
                    // content 数组口径与 ChatStore.prompt 一致（[{type:"text",text:…}]）
                    put("content", kotlinx.serialization.json.buildJsonArray {
                        add(kotlinx.serialization.json.buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        })
                    })
                })
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    subagentView.value = subagentView.value.copy(error = classify(e).userMessage)
                }
            }
        }
    }

    /** 停止子会话（session/cancel，wire 同主会话 cancel，sessionId = 子会话 id）。 */
    fun stopChild() {
        val g = ctx.holder.gateway ?: return
        val view = ctx.screen.value as? Screen.Subagent ?: return
        val childId = view.childId
        ctx.scope.launch(Dispatchers.IO) {
            runCatching { g.rpc(RemoteSpec.SESSION_CANCEL, buildJsonObject { put("sessionId", childId) }) }
        }
    }

    /** 关闭子会话活通道（cancel 帧关流 + 排空状态；父会话流不动）。 */
    private fun closeChildStream() {
        childStreamGen++
        ctx.holder.gateway?.closeStream(childWs)
        childWs = null
        childReducer = null
        subagentViewItems.value = emptyList()
        subagentView.value = SubagentViewUi()
    }

    /**
     * 返回父会话（父 follow 流一直在，ChatScreen 状态原样恢复；子活通道随视图关闭）。
     */
    fun closeSubagentView() {
        closeChildStream()
        val parent = (ctx.screen.value as? Screen.Subagent)?.parentId ?: return
        // 父流若在视图期间已死（Offline/Idle）→ 走完整重连恢复；否则直接切屏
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
        closeChildStream()
        subagentChip.value = null
        subagentSheet.value = null
    }
}
