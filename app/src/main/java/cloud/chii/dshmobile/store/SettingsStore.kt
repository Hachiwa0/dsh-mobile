package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.data.GlmClient
import cloud.chii.dshmobile.data.GlmQuotaView
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.data.parseGlmQuota
import cloud.chii.dshmobile.data.parsePermissionCatalog
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * T3.1 搬移：设置（SettingsStore）—— GLM key/额度、权限预设（permission-presets）。
 * 代码自 AppViewModel 原样搬移，不改行为；斜杠命令分流经构造参数指向 ChatStore.executeCommand。
 */
internal class SettingsStore(
    private val ctx: StoreContext,
    /** /permission 命令分流执行（原 AppViewModel.executeCommand）。 */
    private val executeCommand: (String) -> Unit,
) {

    // ---- GLM 额度（GlmClient 契约：quota/parseGlmQuota 由并行代理交付）----
    val glmQuota = MutableStateFlow<GlmQuotaView?>(null)
    val glmLoading = MutableStateFlow(false)
    /** GLM API key（持久化 filesDir/glm-key.json，session-cache.json 旁）。 */
    val glmKey = MutableStateFlow("")
    private val glmClient = GlmClient()
    private var glmJob: Job? = null
    private var lastGlmFetchAt = 0L

    /** GLM key 持久化文件（filesDir 下，与 session-cache.json 同目录）。 */
    private val glmKeyFile = "glm-key.json"

    /** 启动时读回持久化的 GLM key（filesDir/glm-key.json，session-cache.json 旁）。 */
    internal fun loadGlmKey() {
        runCatching {
            val f = ctx.app.getFileStreamPath(glmKeyFile)
            if (f.exists()) {
                val o = ctx.json.decodeFromString(JsonObject.serializer(), f.readText())
                glmKey.value = o.str("glmKey").orEmpty()
            }
        }
    }

    /** 保存 GLM key（持久化 + 清旧额度；非空立即后台刷新）。 */
    fun setGlmKey(key: String) {
        val k = key.trim()
        val changed = k != glmKey.value
        glmKey.value = k
        if (changed) {
            // 审查修复 Minor8：文件 IO 挪 IO 线程；key 未变不重写
            ctx.scope.launch(Dispatchers.IO) {
                runCatching {
                    val body = buildJsonObject { put("glmKey", k) }
                    ctx.app.openFileOutput(glmKeyFile, android.content.Context.MODE_PRIVATE)
                        .use { it.write(ctx.json.encodeToString(JsonObject.serializer(), body).toByteArray()) }
                }
            }
        }
        if (k.isNotEmpty()) refreshGlm(force = true) else {
            glmJob?.cancel()
            glmQuota.value = null
            glmLoading.value = false
        }
    }

    /** GLM 额度刷新（IO；审查修复 Minor9：单 Job 去重 + 30s 节流；失败保留旧值静默降级）。 */
    fun refreshGlm(force: Boolean = false) {
        val key = glmKey.value
        if (key.isBlank()) {
            glmJob?.cancel()
            glmQuota.value = null
            glmLoading.value = false
            return
        }
        if (glmJob?.isActive == true && !force) return // 在途去重
        val now = System.currentTimeMillis()
        if (!force && now - lastGlmFetchAt < 30_000L) return // 节流：30s 内不重复拉
        glmJob?.cancel()
        glmLoading.value = true
        glmJob = ctx.scope.launch(Dispatchers.IO) {
            val view = runCatching { parseGlmQuota(glmClient.quota(key) ?: return@runCatching null) }.getOrNull()
            lastGlmFetchAt = System.currentTimeMillis()
            withContext(Dispatchers.Main) {
                if (view != null) glmQuota.value = view // 失败保留旧值（网络抖动不打成"GLM —"）
                glmLoading.value = false
            }
        }
    }

    // ---- 权限预设（对标原生 permission-presets）----

    /** permissionPresets/catalog 解析结果（null = 尚未加载）。 */
    val permissionOptions = MutableStateFlow<List<PresetOptionUi>?>(null)
    /** 当前会话权限模式（session/list 投影 permissions.currentValue）。 */
    val permissionCurrent = MutableStateFlow<String?>(null)
    val permissionLoading = MutableStateFlow(false)
    /** 目录加载失败文案（Sheet 内静默展示，不进 chatError）。 */
    val permissionError = MutableStateFlow<String?>(null)
    private var permissionsLoaded = false

    /**
     * 权限目录加载（permissionPresets/catalog，空 args）：打开抽屉时触发，一次即可，
     * 失败静默（错误文案进 [permissionError] 由 Sheet 渲染，不弹全局 snackbar）。
     */
    fun loadPermissions(force: Boolean = false) {
        if (permissionsLoaded && !force) return
        val g = ctx.holder.gateway ?: return
        permissionsLoaded = true
        permissionLoading.value = true
        ctx.scope.launch(Dispatchers.IO) {
            runCatching { g.rpc("permissionPresets/catalog", buildJsonObject { }) }
                .onSuccess { res ->
                    val options = res["value"].obj()?.let(::parsePermissionCatalog).orEmpty()
                    withContext(Dispatchers.Main) {
                        permissionOptions.value = options
                        permissionLoading.value = false
                    }
                }
                .onFailure {
                    withContext(Dispatchers.Main) {
                        permissionLoading.value = false
                        permissionsLoaded = false // 审查修复 Minor10：失败回滚，允许重试
                        permissionError.value = "权限目录加载失败"
                    }
                }
        }
    }

    /**
     * 选择权限模式：/permission 命令分流执行（executeCommand，agentId=当前会话）；
     * current 乐观回显，session/list 刷新后以投影 permissions.currentValue 为准。
     */
    fun selectPermission(value: String) {
        if (value.isBlank()) return
        permissionCurrent.value = value
        executeCommand("/permission $value")
    }

    /** 解除配对（forgetPairing）：目录加载状态复位，下次配对重新加载。 */
    internal fun resetForUnpair() {
        permissionsLoaded = false
        permissionOptions.value = null
    }
}
