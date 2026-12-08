package cloud.chii.dshmobile.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 本机 UI 偏好（规范 §1 设置页「常规」，native DSH General 页对齐）。
 * 与协议无关的纯本地记忆（SharedPreferences "ui_prefs"），不进 AppViewModel（≤300 行约束）；
 * 在 [install]（DshMobileApp.onCreate）注入 context 后即可全 app 读取。
 *
 * 键一览：
 *  - appearance            外观
 *  - stats_capsule         性能与用量详细程度（原「统计胶囊」，键名保留做现值迁移）
 *  - default_permission    新会话默认权限模式（存 preset id）
 *  - language              语言（存值待渲染：应用内文案当前仅中文）
 *  - ui_font_scale         字号大小（12–20，会话内容字号 = 基准 * 值/14）
 *  - ui_step_detail        工作步骤展示（简洁/标准/详细/冗长，四档见 PresentationPolicy）
 *  - ui_step_collapse      工作步骤收起时机（存值待渲染）
 *  - ui_step_reply_filter  收起后显示的回复（存值待渲染）
 *  - ui_code_view          显示代码工作视图（接工具行原始轨迹）
 *  - ui_busy_send          繁忙时的发送行为（排队/追加/阻止，接 ChatStore 发送路径）
 */
object UiPrefs {

    /** 外观（§1 appearance）：亮 / 暗 / 跟随系统。 */
    enum class Appearance { Light, Dark, System }

    /** 性能与用量详细程度（§1 performance-usage）：完整 / 紧凑（只留 icon+数字）/ 隐藏。 */
    enum class StatsCapsule { Full, Compact, Hidden }

    /** 语言（§1 language）：中文 / English / 跟随系统；存值待渲染（文案当前仅中文）。 */
    enum class Language { Chinese, English, System }

    /**
     * 工作步骤展示（§1 step-detail）：**四档，与原生 transcriptView 一一对应**
     * （`dsh-client-ui-chat/src/client/presentation-policy.ts:29-56`）。
     * 档位语义不是"一个 if"，而是四个独立开关，见 [PresentationPolicy]。
     */
    enum class StepDetail { Concise, Standard, Detailed, Verbose }

    /** 工作步骤收起时机（§1 step-collapse）：回答结束后 / 立即 / 手动；存值待渲染。 */
    enum class StepCollapse { AfterReply, NextInput, Immediate, Manual }

    /** 收起后显示的回复（§1 step-reply-filter）：全部回复 / 仅最终回复 / 仅摘要；存值待渲染。 */
    enum class StepReplyFilter { All, FinalOnly, Summary }

    /** 繁忙时的发送行为（§1 busy-send）：排队发送 / 直接追加 / 阻止。 */
    enum class BusySend { Queue, Append, Block }

    /** 字号大小边界（§1 font-size）：12–20，默认 14。 */
    const val FONT_MIN = 12
    const val FONT_MAX = 20
    const val FONT_DEFAULT = 14

    private const val FILE = "ui_prefs"
    private const val K_APPEARANCE = "appearance"
    private const val K_STATS = "stats_capsule"
    private const val K_DEFAULT_PERMISSION = "default_permission"
    private const val K_LANGUAGE = "language"
    private const val K_FONT_SCALE = "ui_font_scale"
    private const val K_STEP_DETAIL = "ui_step_detail"
    private const val K_STEP_COLLAPSE = "ui_step_collapse"
    private const val K_STEP_REPLY_FILTER = "ui_step_reply_filter"
    private const val K_CODE_VIEW = "ui_code_view"
    private const val K_BUSY_SEND = "ui_busy_send"

    private var prefs: android.content.SharedPreferences? = null

    private val _appearance = MutableStateFlow(Appearance.System)
    val appearance: StateFlow<Appearance> get() = _appearance

    private val _statsCapsule = MutableStateFlow(StatsCapsule.Full)
    val statsCapsule: StateFlow<StatsCapsule> get() = _statsCapsule

    /** 新会话默认权限模式：preset id（空串 = 不预设）。 */
    private val _showContextMeter = MutableStateFlow(true)
    val showContextMeter: StateFlow<Boolean> get() = _showContextMeter
    private val _showPermission = MutableStateFlow(true)
    val showPermission: StateFlow<Boolean> get() = _showPermission
    private val _showModel = MutableStateFlow(true)
    val showModel: StateFlow<Boolean> get() = _showModel

    private val _defaultPermission = MutableStateFlow("")
    val defaultPermission: StateFlow<String> get() = _defaultPermission

    private val _language = MutableStateFlow(Language.Chinese)
    val language: StateFlow<Language> get() = _language

    /** 字号大小（12–20）：会话内容字号 = 基准 * (值 / 14f)。 */
    private val _fontSize = MutableStateFlow(FONT_DEFAULT)
    val fontSize: StateFlow<Int> get() = _fontSize

    private val _stepDetail = MutableStateFlow(StepDetail.Standard)
    val stepDetail: StateFlow<StepDetail> get() = _stepDetail

    private val _stepCollapse = MutableStateFlow(StepCollapse.AfterReply)
    val stepCollapse: StateFlow<StepCollapse> get() = _stepCollapse

    private val _stepReplyFilter = MutableStateFlow(StepReplyFilter.All)
    val stepReplyFilter: StateFlow<StepReplyFilter> get() = _stepReplyFilter

    private val _codeView = MutableStateFlow(false)
    val codeView: StateFlow<Boolean> get() = _codeView

    private val _busySend = MutableStateFlow(BusySend.Queue)
    val busySend: StateFlow<BusySend> get() = _busySend

    /** 在 Application.onCreate 调用一次；未调用时（如纯 JVM 单测）保持默认值。 */
    fun install(context: Context) {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        _appearance.value = enumOrDefault(p, K_APPEARANCE, Appearance.System)
        _statsCapsule.value = enumOrDefault(p, K_STATS, StatsCapsule.Full)
        _showContextMeter.value = runCatching { p.getBoolean("show_context_meter", true) }.getOrDefault(true)
        _showPermission.value = runCatching { p.getBoolean("show_permission", true) }.getOrDefault(true)
        _showModel.value = runCatching { p.getBoolean("show_model", true) }.getOrDefault(true)
        _defaultPermission.value = runCatching { p.getString(K_DEFAULT_PERMISSION, "")!! }.getOrDefault("")
        _language.value = enumOrDefault(p, K_LANGUAGE, Language.Chinese)
        _fontSize.value = runCatching {
            p.getInt(K_FONT_SCALE, FONT_DEFAULT).coerceIn(FONT_MIN, FONT_MAX)
        }.getOrDefault(FONT_DEFAULT)
        _stepDetail.value = enumOrDefault(p, K_STEP_DETAIL, StepDetail.Standard)
        _stepCollapse.value = enumOrDefault(p, K_STEP_COLLAPSE, StepCollapse.AfterReply)
        _stepReplyFilter.value = enumOrDefault(p, K_STEP_REPLY_FILTER, StepReplyFilter.All)
        _codeView.value = runCatching { p.getBoolean(K_CODE_VIEW, false) }.getOrDefault(false)
        _busySend.value = enumOrDefault(p, K_BUSY_SEND, BusySend.Queue)
    }

    /** 枚举键读取兜底：坏值回默认（runCatching 防枚举名漂移崩溃）。 */
    private inline fun <reified T : Enum<T>> enumOrDefault(p: android.content.SharedPreferences, key: String, def: T): T =
        runCatching { p.getString(key, def.name)?.let { enumValueOf<T>(it) } ?: def }.getOrDefault(def)

    private fun put(key: String, value: String) {
        prefs?.edit()?.putString(key, value)?.apply()
    }

    fun setAppearance(mode: Appearance) {
        _appearance.value = mode
        put(K_APPEARANCE, mode.name)
    }

    fun setStatsCapsule(mode: StatsCapsule) {
        _statsCapsule.value = mode
        put(K_STATS, mode.name)
    }

    fun setShowContextMeter(show: Boolean) {
        _showContextMeter.value = show
        prefs?.edit()?.putBoolean("show_context_meter", show)?.apply()
    }

    fun setShowPermission(show: Boolean) {
        _showPermission.value = show
        prefs?.edit()?.putBoolean("show_permission", show)?.apply()
    }

    fun setShowModel(show: Boolean) {
        _showModel.value = show
        prefs?.edit()?.putBoolean("show_model", show)?.apply()
    }

    fun setDefaultPermission(presetId: String) {
        _defaultPermission.value = presetId
        put(K_DEFAULT_PERMISSION, presetId)
    }

    fun setLanguage(mode: Language) {
        _language.value = mode
        put(K_LANGUAGE, mode.name)
    }

    fun setFontSize(size: Int) {
        val v = size.coerceIn(FONT_MIN, FONT_MAX)
        _fontSize.value = v
        prefs?.edit()?.putInt(K_FONT_SCALE, v)?.apply()
    }

    fun setStepDetail(mode: StepDetail) {
        _stepDetail.value = mode
        put(K_STEP_DETAIL, mode.name)
    }

    fun setStepCollapse(mode: StepCollapse) {
        _stepCollapse.value = mode
        put(K_STEP_COLLAPSE, mode.name)
    }

    fun setStepReplyFilter(mode: StepReplyFilter) {
        _stepReplyFilter.value = mode
        put(K_STEP_REPLY_FILTER, mode.name)
    }

    fun setCodeView(on: Boolean) {
        _codeView.value = on
        prefs?.edit()?.putBoolean(K_CODE_VIEW, on)?.apply()
    }

    fun setBusySend(mode: BusySend) {
        _busySend.value = mode
        put(K_BUSY_SEND, mode.name)
    }
}

/** 工作步骤分组形态（对标原生 `stepGrouping`）。 */
enum class StepGrouping {
    /** 所有回合都可折叠成组头。 */
    Collapsed,

    /** 仅历史回合分组，当前回合平铺。 */
    History,

    /** 不分组。 */
    None,
}

/**
 * 展示策略——**逐字段照抄原生 `ChatPresentationPolicy`**
 * （`dsh-client-ui-chat/src/client/presentation-policy.ts:8-19, 29-56`）。
 *
 * 历史教训：本端曾把"简洁档"实现成散落在各处的 `if (mode != Concise)`，
 * 结果分组标题里的 detail 漏了门控、推理行首行预览完全没门控 —— 简洁档仍能看到
 * 不该出现的内容。改成四个显式开关后，"哪一档关什么"只有这一处定义。
 */
data class PresentationPolicy(
    /** 正常完成的回合是否把过程行折进整个回合的控制条下。 */
    val foldCompletedTurns: Boolean,
    /** 可折叠的组头：全部回合 / 仅历史 / 不分。 */
    val stepGrouping: StepGrouping,
    /** 组标题里是否显示正在运行的命令、路径、查询或推理 detail。 */
    val liveProcessDetail: Boolean,
    /** 已结算的推理行是否在「思考」标题旁预览首行。 */
    val settledReasoningPreview: Boolean,
)

/**
 * 档位 → 策略（纯函数，供单测）。四行取值与原生 `POLICIES` 完全一致：
 *
 * | mode     | foldCompletedTurns | stepGrouping | liveProcessDetail | settledReasoningPreview |
 * |----------|--------------------|--------------|-------------------|-------------------------|
 * | concise  | true               | Collapsed    | **false**         | **false**               |
 * | standard | true               | Collapsed    | true              | true                    |
 * | detailed | true               | History      | true              | true                    |
 * | verbose  | **false**          | **None**     | **false**         | true                    |
 */
fun presentationPolicyOf(mode: UiPrefs.StepDetail): PresentationPolicy = when (mode) {
    UiPrefs.StepDetail.Concise -> PresentationPolicy(
        foldCompletedTurns = true,
        stepGrouping = StepGrouping.Collapsed,
        liveProcessDetail = false,
        settledReasoningPreview = false,
    )
    UiPrefs.StepDetail.Standard -> PresentationPolicy(
        foldCompletedTurns = true,
        stepGrouping = StepGrouping.Collapsed,
        liveProcessDetail = true,
        settledReasoningPreview = true,
    )
    UiPrefs.StepDetail.Detailed -> PresentationPolicy(
        foldCompletedTurns = true,
        stepGrouping = StepGrouping.History,
        liveProcessDetail = true,
        settledReasoningPreview = true,
    )
    UiPrefs.StepDetail.Verbose -> PresentationPolicy(
        foldCompletedTurns = false,
        stepGrouping = StepGrouping.None,
        liveProcessDetail = false,
        settledReasoningPreview = true,
    )
}
