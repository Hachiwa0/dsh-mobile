package cloud.chii.dshmobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.share.NativeIntegrations
import cloud.chii.dshmobile.ui.ChatScreen
import cloud.chii.dshmobile.ui.PairScreen
import cloud.chii.dshmobile.ui.SubagentReadOnlyScreen
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 入口 Activity（结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））：
 *  - 未配对 → PairScreen；
 *  - 已配对 → 永远渲染 ChatScreen（以"当前会话"为准；冷启动 booting 期间显示极简 loading
 *    避免白屏闪烁，VM 自动打开最近会话/兜底 newChat 后落进 Chat）；
 *  - 全屏会话列表页已删除（Screen.List 不复存在），目录只存在于 ChatScreen 的半屏左抽屉；
 *  - 子智能体只读视图（Screen.Subagent）覆盖在会话之上，返回即回父会话。
 */
class MainActivity : ComponentActivity() {

    // SavedStateHandle：进程被杀后恢复 screen/sessionId（计划 §8.3）
    private val vm: AppViewModel by viewModels {
        viewModelFactory {
            initializer {
                AppViewModel(
                    get(androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY)!!,
                    createSavedStateHandle(),
                )
            }
        }
    }
    /** A1：POST_NOTIFICATIONS 已请求过标记（每进程一次，不持久化）。 */
    private var notifPermRequested = false

    // U11：App Shortcut / 外链点按的待落地导航（paired 且非 booting 后执行，避免与自动打开竞态）
    private val pendingLaunch = MutableStateFlow<NativeIntegrations.LaunchTarget?>(null)
    // U11：深链配对载荷（dsh://pair?t=…），未配对时传给 PairScreen 自动填入并触发配对
    private val pairDeepLink = MutableStateFlow<NativeIntegrations.PairDeepLink?>(null)

    /** U11：解析进入 intent（快捷方式 extra / 深链），onCreate 与 onNewIntent 共用。 */
    private fun consumeIntent(intent: android.content.Intent?) {
        if (intent == null) return
        parsePairDeepLink(intent)
        pendingLaunch.value = NativeIntegrations.launchTarget(intent) ?: pendingLaunch.value
    }

    private fun parsePairDeepLink(intent: android.content.Intent) {
        val dl = NativeIntegrations.parsePairDeepLink(intent) ?: return
        val url = dl.url
            ?: getSharedPreferences("dsh_mobile", android.content.Context.MODE_PRIVATE)
                .getString("base_url", null)
        pairDeepLink.value = NativeIntegrations.PairDeepLink(url = url, token = dl.token)
    }

    /** A1：回前台清「后台暂停」标记；断线时重新 follow（决策在 KeepAliveController）。 */
    override fun onStart() {
        super.onStart()
        vm.onAppForegrounded()
    }

    /** A1：POST_NOTIFICATIONS 运行时请求（每进程一次；拒绝时保活降级为尽力而为，不影响其它功能）。 */
    private fun requestNotifPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return // 33 以下无运行时通知权限
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        if (notifPermRequested) return
        notifPermRequested = true
        runCatching {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 40011)
        } // 用户拒绝 → 通知不展示，前台服务仍运行（尽力保活），设置页有说明行
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeIntent(intent) // U11：快捷方式/深链进入（singleTask 冷启动与 onNewIntent 共用）
        enableEdgeToEdge()
        setContent {
            // §1 设置「外观」：亮 / 暗 / 跟随系统（UiPrefs 持久化，默认跟随系统）
            val appearance by cloud.chii.dshmobile.store.UiPrefs.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance) {
                cloud.chii.dshmobile.store.UiPrefs.Appearance.Light -> false
                cloud.chii.dshmobile.store.UiPrefs.Appearance.Dark -> true
                cloud.chii.dshmobile.store.UiPrefs.Appearance.System -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            DshTheme(darkTheme = dark) {
                Surface(modifier = Modifier.fillMaxSize(), color = DshTheme.colors.bgBase) {
                    val paired by vm.paired.collectAsStateWithLifecycle()
                    val screen by vm.screen.collectAsStateWithLifecycle()
                    val booting by vm.booting.collectAsStateWithLifecycle()
                    val sessionsError by vm.sessionsError.collectAsStateWithLifecycle()
                    // U11：会话列表/归档只读投影 → 动态快捷方式（最近 2 个普通会话）
                    val sessions by vm.sessions.collectAsStateWithLifecycle()
                    val archivedIds by vm.archivedSessionIds.collectAsStateWithLifecycle()

                    // U11：快捷方式/外链点按落地（等 paired 且非 booting，避免与自动打开竞态）
                    val pending by pendingLaunch.collectAsStateWithLifecycle()
                    androidx.compose.runtime.LaunchedEffect(pending, paired, booting) {
                        if (!paired || booting) return@LaunchedEffect
                        when (val p = pending) {
                            is NativeIntegrations.LaunchTarget.OpenSession -> vm.openChat(p.sessionId)
                            NativeIntegrations.LaunchTarget.NewChat -> vm.newChat()
                            null -> return@LaunchedEffect
                        }
                        pendingLaunch.value = null
                    }
                    androidx.compose.runtime.LaunchedEffect(sessions, archivedIds, paired) {
                        if (paired) {
                            NativeIntegrations.syncDynamicShortcuts(applicationContext, sessions, archivedIds)
                        }
                    }

                    when {
                        // U11 深链令牌：collect 观察变化（lint StateFlowValueCalledInComposition）
                        !paired -> PairScreen(vm, deepLink = pairDeepLink.collectAsStateWithLifecycle().value)
                        screen is Screen.Subagent -> {
                            // C1/C2 子智能体只读视图（fix-session 装配）；返回父会话不丢状态
                            BackHandler { vm.closeSubagentView() }
                            val view by vm.subagentView.collectAsStateWithLifecycle()
                            val items by vm.subagentViewItems.collectAsStateWithLifecycle()
                            // C2 收尾：只读视图接上真实图片加载（复用主会话 readAttachmentBitmap + ImageCache）
                            val readAtt: suspend (cloud.chii.dshmobile.model.ChatItem.AttachmentImage) -> android.graphics.Bitmap? = { att ->
                                vm.imageCache.get(att.attachmentId)
                                    ?: vm.readAttachmentBitmap(att)?.also { vm.imageCache.put(att.attachmentId, it) }
                            }
                            SubagentReadOnlyScreen(
                                titleLineage = view.title ?: "子智能体",
                                items = items,
                                loading = view.loading,
                                error = view.error,
                                // 任务 4.6 活化：多级面包屑 / external 标记 / 可续聊 composer / Stop
                                crumbs = view.crumbs,
                                external = view.external,
                                canContinue = view.canContinue,
                                running = view.running,
                                onSend = { vm.sendToSubagent(it) },
                                onStop = { vm.stopSubagent() },
                                readAttachment = readAtt,
                                onClose = { vm.closeSubagentView() },
                            )
                        }
                        screen is Screen.Chat -> {
                            // A1：首次进入会话页请求一次 POST_NOTIFICATIONS（13+；拒绝不崩溃，降级尽力保活）
                            androidx.compose.runtime.LaunchedEffect(Unit) { requestNotifPermissionOnce() }
                            ChatScreen(vm)
                        }
                        booting -> BootSplash()
                        else -> BootFailed(
                            error = sessionsError ?: "暂时无法打开会话",
                            onRetry = { vm.retryBoot() },
                        )
                    }
                }
            }
        }
    }

    /** U11：singleTask 在途点按（快捷方式/深链）经 onNewIntent 进入。 */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }
}

/** 冷启动极简 loading（主页=最近会话）：自动打开落地前的一帧品牌转圈，避免白屏闪烁。 */
@Composable
private fun BootSplash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = DshTheme.colors.brand,
        )
    }
}

/** 冷启动失败兜底（网关不可达且无本地可开会话）：极简错误 + 重试，重试后重新走自动打开。 */
@Composable
private fun BootFailed(error: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = error,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = DshTheme.colors.labelSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onRetry) {
                Text("重试", color = DshTheme.colors.brandPrimary)
            }
        }
    }
}
