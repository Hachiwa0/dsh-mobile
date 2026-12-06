package cloud.chii.dshmobile

import android.app.Application
import android.content.SharedPreferences
import cloud.chii.dshmobile.data.DshGateway
import cloud.chii.dshmobile.domain.AppError
import cloud.chii.dshmobile.domain.ErrKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json

/**
 * T3.1 拆分搬移：原 AppViewModel.kt 内的顶层类型（UI 以同包名直接引用，挪到同包新文件零改动）
 * 与 Store 共享装配上下文（AppViewModel 手动组装，不引入新 DI）。
 */

/**
 * 屏幕路由（结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））：
 * 全屏会话列表页已删除 —— 已配对即永远渲染 ChatScreen（以"当前会话"为准），
 * 会话目录只以半屏左抽屉（ui/SessionDrawer.kt）存在；剩 Chat 与 Pair 两种。
 */
sealed interface Screen {
    data class Chat(val sessionId: String) : Screen

    /** 子智能体只读视图（C1/C2）：parentId 用于返回父会话（follow 流保持打开，不丢状态）。 */
    data class Subagent(val parentId: String, val childId: String) : Screen
    data object Pair : Screen
}

/**
 * 待发送图片（S3.6 §14.4，PLAN-05 prompt 图片内联）：Photo Picker 选中的图片
 * 读为 base64 后暂存；发送时以 {type:"image",mediaType,data,name?} 前插进 content。
 */
data class PendingImage(
    val mediaType: String,
    val dataBase64: String,
    val name: String? = null,
)

/** —— C1 子智能体可见性（fix-session；数据全部来自 session/list + session/projections）—— */

/** 底部弹层里的一行：catalog 条目 + session/list 对齐出的 running。 */
data class SubagentEntryUi(
    val sessionId: String,
    /** 标题 = label ?: name ?: id 短前缀（catalog.ts；external 已跳过） */
    val label: String?,
    val name: String?,
    /** one-shot | continuable | unknown（external 不在列） */
    val mode: String?,
    val createdAt: Long?,
    val running: Boolean,
    // 任务 4.6：external 子智能体不再从弹层剔除，改为带标记进列表（保持只读，不可续聊）
    val external: Boolean = false,
)

/** 子智能体弹层数据（SubagentSheetContent 消费）。 */
data class SubagentSheetUi(
    val parentSessionId: String,
    val entries: List<SubagentEntryUi>,
    val loading: Boolean,
    /** session/projections 返回 migration-required */
    val migrationRequired: Boolean = false,
    /** rpc 失败（静默降级为空态 + 失败条） */
    val failed: Boolean = false,
)

/**
 * 子智能体视图状态（任务 4.6 从只读改活；Screen.Subagent 消费）。
 */
data class SubagentViewUi(
    val title: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    // 任务 4.6：多级面包屑（根 → … → 当前子会话；数据 = session/list parentSessionId 链 +
    // catalog label；做到实际数据支持的层级，链不完整时以 id 短前缀兜底）
    val crumbs: List<String> = emptyList(),
    /** external 子智能体 = 不可续聊，保留只读并显示「外部子智能体」标记 */
    val external: Boolean = false,
    /** 可续聊（external=false 且 mode=continuable，见 canContinueSubagent）→ 显示 composer */
    val canContinue: Boolean = false,
    /** 子会话运行中（follow meta）→ 显示 Stop 按钮 */
    val running: Boolean = false,
)

/** 搜索视图（SearchOutcome + loading 位；null = 未在搜索）。 */
data class SearchView(
    val rows: List<cloud.chii.dshmobile.domain.SearchRow>,
    val hasMore: Boolean,
    val loading: Boolean,
)

/** gateway 引用 holder：Store 通过它读写当前网关（AppViewModel 仍是对外唯一 owner）。 */
internal class GatewayHolder {
    @Volatile
    var gateway: DshGateway? = null
}

/**
 * Store 装配上下文（T3.1）：scope/prefs/json/gateway holder 与两条全局导航流。
 * screen/booting 仍是 AppViewModel 持有的同一 StateFlow 实例，Store 只引用不改 owner。
 */
internal class StoreContext(
    val app: Application,
    val scope: CoroutineScope,
    val prefs: SharedPreferences,
    val json: Json,
    val holder: GatewayHolder,
    val screen: MutableStateFlow<Screen>,
    val booting: MutableStateFlow<Boolean>,
)

/** 错误分型（原 AppViewModel 私有 helper，搬为同包 internal 供各 Store 复用；逻辑不变）。 */
internal fun classify(e: Throwable): AppError {
    if (e is cloud.chii.dshmobile.data.GatewayException) {
        return when {
            e.code == "gateway/unauthorized" -> AppError(ErrKind.Unauthorized, e.message ?: "")
            e.code?.startsWith("gateway/input") == true -> AppError(ErrKind.Protocol, e.message ?: "")
            e.code?.contains("rate") == true || e.code?.contains("busy") == true ->
                AppError(ErrKind.RateLimited, e.message ?: "")
            e.code != null -> AppError(ErrKind.Server, e.message ?: "")
            else -> AppError(ErrKind.Unknown, e.message ?: "")
        }
    }
    val msg = e.message.orEmpty()
    return when {
        // fix：流 error 帧透传的 code（"gateway/…" 前缀）同样分型
        msg.startsWith("gateway/unauthorized") ->
            AppError(ErrKind.Unauthorized, msg.substringAfter(": ", "").ifBlank { msg })
        msg.startsWith("gateway/") -> AppError(ErrKind.Protocol, msg)
        msg.contains("Unable to resolve", true) || msg.contains("timeout", true) ||
            msg.contains("Failed to connect", true) || msg.contains("Network", true) ->
            AppError(ErrKind.Offline, msg)
        else -> AppError(ErrKind.Unknown, msg)
    }
}
