package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.classify
import cloud.chii.dshmobile.data.CatalogUi
import cloud.chii.dshmobile.data.parseCatalog
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.domain.CatalogState
import cloud.chii.dshmobile.domain.ModelSel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * T3.1 搬移：模型目录（ModelCatalogStore）—— catalog 加载/选择（§14.3）。
 * 代码自 AppViewModel 原样搬移，不改行为；选择落地经 [ChatStore.applyModelSelection]。
 */
internal class ModelCatalogStore(
    private val ctx: StoreContext,
    private val chat: ChatStore,
) {

    val catalog = MutableStateFlow<CatalogUi?>(null)
    /** 模型目录加载状态（§14.3：加载中/失败 strip 由 ModelPickerSheet 渲染）。 */
    val catalogState = MutableStateFlow(CatalogState.Idle)
    /** 选择提交中的模型（§14.3：对应行勾 → 行内 spinner，选择期间禁发新选择）。 */
    val selectingModel = MutableStateFlow<ModelSel?>(null)

    /** 目录加载（§14.3）：状态机驱动 ModelPickerSheet 的加载中/失败 strip；失败不进 chatError（strip 内重试）。 */
    fun loadCatalog(force: Boolean = false) {
        val g = ctx.holder.gateway ?: return
        if (!force && catalog.value != null) return
        catalogState.value = CatalogState.Loading
        ctx.scope.launch(Dispatchers.IO) {
            runCatching {
                val res = g.rpc("session/modelCatalog", buildJsonObject { })
                res["value"].obj()?.let(::parseCatalog)
            }.onSuccess { c ->
                if (c != null) catalog.value = c
                catalogState.value = if (c != null) CatalogState.Ready else CatalogState.Error
            }.onFailure { _ ->
                catalogState.value = CatalogState.Error
            }
        }
    }

    /** selectModel（§14.3）：提交中 selectingModel 驱动行内 spinner；成功后本地立即生效。 */
    fun selectModel(sel: ModelSel, onDone: (Boolean) -> Unit) {
        val g = ctx.holder.gateway ?: return
        val sid = (ctx.screen.value as? cloud.chii.dshmobile.Screen.Chat)?.sessionId ?: return
        if (selectingModel.value != null) return // 提交中禁止并发选择
        selectingModel.value = sel
        ctx.scope.launch(Dispatchers.IO) {
            var ok = false
            runCatching {
                g.rpc(
                    "session/selectModel",
                    buildJsonObject {
                        putJsonObject("request") {
                            put("sessionId", sid)
                            put("provider", sel.provider)
                            put("model", sel.model)
                            if (!sel.effort.isNullOrBlank()) put("reasoningEffort", sel.effort)
                        }
                    },
                )
                ok = true
            }.onFailure { e ->
                withContext(Dispatchers.Main) { chat.chatError.value = classify(e) } // 选择被拒走 toast/snackbar（§14.3）
            }
            if (ok) withContext(Dispatchers.Main) {
                chat.applyModelSelection(sel)
            }
            withContext(Dispatchers.Main) { selectingModel.value = null }
            // fix：onDone 是 UI 回调（关 sheet/提示），收敛主线程
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }
}
