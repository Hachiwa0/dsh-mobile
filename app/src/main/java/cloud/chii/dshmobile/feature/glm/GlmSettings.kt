package cloud.chii.dshmobile.feature.glm

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * T5.1（决策 D-GLM）：GLM 额度为实验功能，默认关闭，代码移出主流程（feature/glm）。
 *  - 开关持久化在 SharedPreferences（"glm_experiment_enabled"，默认 false）；
 *  - 删除启动/初始化路径的 glm-key.json 自动读取：只有开关打开后才读 key 文件
 *    （init 仅在开关已持久化为开时回读；开关打开动作本身也会立即回读 + 刷新）；
 *  - 不删除、不迁移 filesDir/glm-key.json（用户数据原样保留）。
 * 逻辑自 SettingsStore 原样搬移（含 Minor8/Minor9 修复），仅增加开关门控。
 */
internal class GlmSettings(private val ctx: StoreContext) {

    companion object {
        private const val K_ENABLED = "glm_experiment_enabled"
        /** GLM key 持久化文件（filesDir 下，与 session-cache.json 同目录）。 */
        private const val GLM_KEY_FILE = "glm-key.json"
    }

    // ---- 实验功能开关（SharedPreferences，默认关闭）----
    private val prefs get() = ctx.prefs

    /** GLM 额度实验开关（默认 false；A12 验收 = 默认关闭时主界面无 GLM 入口）。 */
    val experimentEnabled = MutableStateFlow(false)

    // ---- GLM 额度（GlmClient 契约不变）----
    val glmQuota = MutableStateFlow<GlmQuotaView?>(null)
    val glmLoading = MutableStateFlow(false)
    /** GLM API key（持久化 filesDir/glm-key.json，session-cache.json 旁）。 */
    val glmKey = MutableStateFlow("")
    private val glmClient = GlmClient()
    private var glmJob: Job? = null
    private var lastGlmFetchAt = 0L

    /**
     * 初始化：读回开关状态；仅当开关已持久化为开时才回读 glm-key.json（用户显式开启过）。
     * 默认（开关关）不触碰 key 文件 —— 启动/初始化路径不再自动读取（T5.1）。
     */
    internal fun init() {
        experimentEnabled.value = prefs.getBoolean(K_ENABLED, false)
        if (experimentEnabled.value) loadGlmKey()
    }

    /** 切换实验开关：打开时刻起恢复读取（key 文件存在则回读并刷新）；关闭即清额度状态。 */
    fun setExperimentEnabled(on: Boolean) {
        prefs.edit().putBoolean(K_ENABLED, on).apply()
        experimentEnabled.value = on
        if (on) {
            loadGlmKey()
            refreshGlm(force = true)
        } else {
            glmJob?.cancel()
            glmQuota.value = null
            glmLoading.value = false
        }
    }

    /** 读回持久化的 GLM key（filesDir/glm-key.json；仅在开关开启后调用，不动文件本身）。 */
    private fun loadGlmKey() {
        runCatching {
            val f = ctx.app.getFileStreamPath(GLM_KEY_FILE)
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
                    ctx.app.openFileOutput(GLM_KEY_FILE, android.content.Context.MODE_PRIVATE)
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
        if (!experimentEnabled.value) return // T5.1：开关关闭一律不拉取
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
}
