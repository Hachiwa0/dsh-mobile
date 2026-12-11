package cloud.chii.dshmobile.share

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Icon
import android.net.Uri
import cloud.chii.dshmobile.MainActivity
import cloud.chii.dshmobile.data.SessionSummary

/**
 * U11 系统集成工具（平台 API，无新三方库）：
 *  - App Shortcuts：静态（新会话，res/xml/shortcuts.xml）+ 动态（最近 2 个普通会话）；
 *    动态只读 vm.sessions 会话列表投影，不改 store；点按回 MainActivity 用 Intent extra 接住。
 *  - 深链配对：`dsh://pair?t=…`（token，配网关基址用已存 base_url；直连完整 URL 走原粘贴兜底）。
 *  - 分享：ACTION_SEND text/plain 走系统分享 sheet（交付文件卡）。
 */
object NativeIntegrations {

    const val ACTION_NEW_CHAT = "cloud.chii.dshmobile.action.NEW_CHAT"
    const val ACTION_OPEN_SESSION = "cloud.chii.dshmobile.action.OPEN_SESSION"
    const val EXTRA_NEW_CHAT = "extra_new_chat"
    const val EXTRA_SESSION_ID = "extra_session_id"
    const val DEEP_LINK_HOST = "pair"
    const val DEEP_LINK_SCHEME = "dsh"

    /** 配对页深链载荷：url=完整启动 URL（直连）/ 已存网关基址；token=配对令牌。 */
    data class PairDeepLink(val url: String?, val token: String?)

    /** 快捷方式/外链点按后的待落地导航目标（MainActivity 在 paired 且非 booting 后执行）。 */
    sealed interface LaunchTarget {
        data object NewChat : LaunchTarget
        data class OpenSession(val sessionId: String) : LaunchTarget
    }

    /** 解析冷启动/在途 intent 的快捷方式 extra（深链解析走 [parsePairDeepLink]）。 */
    fun launchTarget(intent: Intent?): LaunchTarget? {
        if (intent == null) return null
        val sid = intent.getStringExtra(EXTRA_SESSION_ID)
        if (!sid.isNullOrBlank()) return LaunchTarget.OpenSession(sid)
        if (intent.getBooleanExtra(EXTRA_NEW_CHAT, false) || intent.action == ACTION_NEW_CHAT) {
            return LaunchTarget.NewChat
        }
        return null
    }

    /**
     * 解析 dsh://pair?t=… 深链：token 取 `t` 参数；url 优先 `u` 参数（完整直连 URL），
     * 否则回退已配对的网关基址（SharedPreferences "dsh_mobile"/"base_url"，只读不改 AppViewModel）。
     * 拿不到基址时 token 仍回填 PairScreen，手动补地址为兜底。
     */
    fun parsePairDeepLink(intent: Intent?): PairDeepLink? {
        val data = intent?.data ?: return null
        if (data.scheme != DEEP_LINK_SCHEME || data.host != DEEP_LINK_HOST) return null
        val token = data.getQueryParameter("t")
        if (token.isNullOrBlank()) return null
        val url = data.getQueryParameter("u")
            ?: intent.getStringExtra(EXTRA_BASE_URL)
        return PairDeepLink(url = url, token = token)
    }

    /** 深链也可经点击类 intent 携带完整直连地址（extra 通道，u 参数的备选）。 */
    const val EXTRA_BASE_URL = "extra_base_url"

    /**
     * 动态快捷方式：最近 2 个普通会话（排除 blank/子智能体/归档）。只读调用，不改 store；
     * 系统限流（后台高频 setDynamicShortcuts 会 ThrottlingException）时静默跳过，下次前台再同步。
     */
    fun syncDynamicShortcuts(context: Context, sessions: List<SessionSummary>, archived: Set<String>) {
        val sm = context.getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
        if (sm.isRateLimitingActive) return
        val top = sessions
            .filter { !it.blank && it.origin == null && it.sessionId !in archived }
            .sortedByDescending { it.updatedAt }
            .take(2)
        val infos = top.map { s ->
            val title = s.title?.take(10)?.ifBlank { null } ?: "会话"
            ShortcutInfo.Builder(context, "recent_${s.sessionId}")
                .setShortLabel(title)
                .setLongLabel(s.title ?: "打开会话")
                .setIcon(Icon.createWithResource(context, cloud.chii.dshmobile.R.mipmap.ic_launcher))
                .setIntent(
                    Intent(ACTION_OPEN_SESSION)
                        .setClassName(context, MainActivity::class.java.name)
                        .putExtra(EXTRA_SESSION_ID, s.sessionId)
                )
                .build()
        }
        runCatching { sm.setDynamicShortcuts(infos) } // 限流/异常 → 放弃本轮，不影响主流程
    }

    /** 系统分享 sheet（text/plain）：交付文件卡/纯文本统一入口。 */
    fun shareText(context: Context, text: String, subject: String? = null) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        }
        context.startActivity(Intent.createChooser(send, null))
    }
}
