package cloud.chii.dshmobile.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 本机 UI 偏好（规范 §1 设置页「常规」：外观 + 统计胶囊显示）。
 * 与协议无关的纯本地记忆（SharedPreferences "ui_prefs"），不进 AppViewModel（≤300 行约束）；
 * 在 [install]（DshMobileApp.onCreate）注入 context 后即可全 app 读取。
 */
object UiPrefs {

    /** 外观（§1 appearance）：亮 / 暗 / 跟随系统。 */
    enum class Appearance { Light, Dark, System }

    /** 统计胶囊显示（§1 performance-usage）：完整 / 紧凑（只留 icon+数字）/ 隐藏。 */
    enum class StatsCapsule { Full, Compact, Hidden }

    private const val FILE = "ui_prefs"
    private const val K_APPEARANCE = "appearance"
    private const val K_STATS = "stats_capsule"

    private var prefs: android.content.SharedPreferences? = null

    private val _appearance = MutableStateFlow(Appearance.System)
    val appearance: StateFlow<Appearance> get() = _appearance

    private val _statsCapsule = MutableStateFlow(StatsCapsule.Full)
    val statsCapsule: StateFlow<StatsCapsule> get() = _statsCapsule

    /** 在 Application.onCreate 调用一次；未调用时（如纯 JVM 单测）保持默认值。 */
    fun install(context: Context) {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        _appearance.value = runCatching {
            Appearance.valueOf(p.getString(K_APPEARANCE, Appearance.System.name)!!)
        }.getOrDefault(Appearance.System)
        _statsCapsule.value = runCatching {
            StatsCapsule.valueOf(p.getString(K_STATS, StatsCapsule.Full.name)!!)
        }.getOrDefault(StatsCapsule.Full)
    }

    fun setAppearance(mode: Appearance) {
        _appearance.value = mode
        prefs?.edit()?.putString(K_APPEARANCE, mode.name)?.apply()
    }

    fun setStatsCapsule(mode: StatsCapsule) {
        _statsCapsule.value = mode
        prefs?.edit()?.putString(K_STATS, mode.name)?.apply()
    }
}
