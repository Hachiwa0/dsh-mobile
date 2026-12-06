package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.StoreContext
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.parsePermissionCatalog
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.feature.glm.GlmSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * T3.1 搬移：设置（SettingsStore）—— 权限预设（permission-presets）。
 * T5.1（决策 D-GLM）：GLM key/额度逻辑移至 feature/glm/GlmSettings（实验功能，默认关闭），
 * 本类仅持有实例供 AppViewModel 转发，不再包含 GLM 实现。
 * 代码自 AppViewModel 原样搬移，不改行为；斜杠命令分流经构造参数指向 ChatStore.executeCommand。
 */
internal class SettingsStore(
    private val ctx: StoreContext,
    /** /permission 命令分流执行（原 AppViewModel.executeCommand）。 */
    private val executeCommand: (String) -> Unit,
) {

    // ---- GLM 额度（T5.1：实验功能，实现在 feature/glm，默认关闭）----
    val glm = GlmSettings(ctx)
    val glmQuota get() = glm.glmQuota
    val glmLoading get() = glm.glmLoading
    val glmKey get() = glm.glmKey
    val glmExperimentEnabled get() = glm.experimentEnabled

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
            runCatching { g.rpc(RemoteSpec.PERMISSION_PRESETS_CATALOG, buildJsonObject { }) }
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

    /**
     * 新会话创建后应用默认权限模式（设置 default_permission，存 preset id）：
     * 复用 [selectPermission]（/permission 命令通道）；预设为空串则不动作；
     * 失败静默（session/list 刷新后以投影 permissions.currentValue 为准）。
     */
    fun applyDefaultPermission() {
        val v = UiPrefs.defaultPermission.value
        if (v.isNotBlank()) runCatching { selectPermission(v) }
    }
}
