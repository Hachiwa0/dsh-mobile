package cloud.chii.dshmobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.PendingImage
import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshLayout
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.ConnState
import cloud.chii.dshmobile.domain.ModelSel
import cloud.chii.dshmobile.domain.OlderState
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.UsageView
import cloud.chii.dshmobile.domain.ChatNodeFolder
import cloud.chii.dshmobile.domain.parseApprovalView
import cloud.chii.dshmobile.domain.parseQuestionsView
import cloud.chii.dshmobile.store.StepGrouping
import cloud.chii.dshmobile.store.planReviewLabelsOf
import cloud.chii.dshmobile.store.questionTimedWait
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNodeRenderers
import cloud.chii.dshmobile.model.SendState
import cloud.chii.dshmobile.model.Usage
import cloud.chii.dshmobile.ui.components.ChatNodeHost
import cloud.chii.dshmobile.ui.components.ComposerCard
import cloud.chii.dshmobile.ui.components.ComposerDock
import cloud.chii.dshmobile.ui.components.ComposerStack
import cloud.chii.dshmobile.ui.components.ContextMeter
import cloud.chii.dshmobile.ui.components.GlmDialogRows
import cloud.chii.dshmobile.ui.components.GoalBar
import cloud.chii.dshmobile.ui.components.LiveProcessRail
import cloud.chii.dshmobile.ui.components.LocalChatNodeHost
import cloud.chii.dshmobile.ui.components.PermissionPillState
import cloud.chii.dshmobile.ui.components.QueueDock
import cloud.chii.dshmobile.store.CommandCatalogLogic
import cloud.chii.dshmobile.store.FileReferenceLogic // 任务 4.2：@ token 提取 / 注入文本构造
import cloud.chii.dshmobile.ui.components.TodoDock
import cloud.chii.dshmobile.ui.components.formatTokens
import cloud.chii.dshmobile.ui.components.glmDialogFailed
import cloud.chii.dshmobile.ui.components.installChatNodeRenderers
import cloud.chii.dshmobile.domain.SendPhase
import kotlinx.collections.immutable.PersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

/**
 * 聊天页（只读，无业务逻辑；结构重构：主页=最近会话，列表=半屏抽屉（对标原生侧栏））：
 *  - 已配对即停在本页（MainActivity 不再有列表分支）；半屏左抽屉承载会话目录（SessionDrawer）；
 *  - 高频状态（items/tail/usage/meta）在叶子组件 collect —— 流式期间只有 StreamingTail 重组；
 *  - 跟随策略：距底 <2 项自动跟随；上滑后出现「↓ 新消息」胶囊；
 *  - 连接状态条：Reconnecting/Offline 时顶部 32dp inline 提示；
 *  - S2 接线：消息流顶部「加载更早」行（§8.3）、composer 上方排队条（§8.2）、
 *    乐观项状态行（发送中/排队中/未送达·点按重试）；
 *  - S3.5：composer 上方审批卡/追问卡一次一张（先审批后追问，§14.1/§14.2）；
 *  - S3.6：composer 左侧「+」选图、附件 rail、消息流图片经 session/attachment 读回（§14.4）；
 *  - StatsDock（fix-dock 契约）停靠在 composer 上方；顶栏只剩 menu + 标题 + 子智能体 chip。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: AppViewModel, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val error by vm.chatError.collectAsStateWithLifecycle()
    val notice by vm.chatNotice.collectAsStateWithLifecycle()
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val catalogState by vm.catalogState.collectAsStateWithLifecycle()
    val selecting by vm.selectingModel.collectAsStateWithLifecycle()
    val conn by vm.connState.collectAsStateWithLifecycle()
    // C1 集成：子智能体 chip（列表行统计）+ 目录弹层（session/projections）
    val subagentChip by vm.subagentChip.collectAsStateWithLifecycle()
    val subagentSheetUi by vm.subagentSheet.collectAsStateWithLifecycle()
    val chatMeta by vm.chatMeta.collectAsStateWithLifecycle()
    // 反馈修复卡 A（0.9.5）：「深度求索中」固定行状态上提到会话宿主层——独立计时组件
    // （DeepDivingStatus.kt）挂在 ComposerZone 上方的固定槽位，与消息流（LazyColumn）
    // 完全两块：不随内容滚动。running 翻转（或切会话）时捕获一次 startTime，同一回合恒定
    val running = chatMeta.running
    var fallbackRunStartMs by remember { mutableStateOf<Long?>(null) }
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // 任务 1.2：进入聊天页前装好 node renderer 注册表（幂等，重复注册只覆盖同名 kind）
    remember { installChatNodeRenderers(); true } // 副作用安装（幂等）；lint：remember 不得返回 Unit

    var showUsageDetail by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showPermissionPicker by remember { mutableStateOf(false) } // A5：斜杠命令 permission → 选择器
    var showJobsSheet by remember { mutableStateOf(false) }
    var showScheduleSheet by remember { mutableStateOf(false) }
    // 任务 4.4「后台任务」抽屉数据面：gateway/sessionId 注入取自 vm；不进 AppViewModel
    // （300 行红线零改动），离开本屏组合即随 remember 丢弃（流句柄由 closeDrawer 显式断）。
    val jobsPanel = remember {
        cloud.chii.dshmobile.store.JobsPanel(
            gateway = { vm.gateway },
            sessionId = { (vm.screen.value as? Screen.Chat)?.sessionId },
            scope = scope,
        )
    }
    val jobsUi by jobsPanel.state.collectAsStateWithLifecycle()
    DisposableEffect(showJobsSheet) {
        // 展开抽屉才拉 job/list 流，收起（关闭弹层 / 离开本屏）即断流（含展开行的 follow 流）
        if (showJobsSheet) jobsPanel.openDrawer() else jobsPanel.closeDrawer()
        onDispose { jobsPanel.closeDrawer() }
    }

    // ---- S3.6 附件：待发送图片（选中即读为 base64 暂存，发送受理后清空）----
    val context = LocalContext.current
    // 审查条目9：当前会话 id 作为草稿/附件的状态 key，切会话（抽屉换会话）不串扰、自动清空
    val sessionId = (vm.screen.collectAsStateWithLifecycle().value as? Screen.Chat)?.sessionId
    val directory by vm.sessions.collectAsStateWithLifecycle()
    val hostPreset = directory.firstOrNull { it.sessionId == sessionId }?.agentPreset
    val pendingImages = remember(sessionId) { mutableStateListOf<PendingImage>() }
    // 反馈修复卡 A（0.9.5）：「深度求索中」固定行的 startTime——running 翻转（或切会话）
    // 时捕获一次，同一回合恒定；计时器组件本身挂在 ComposerZone 上方固定槽位
    LaunchedEffect(running, sessionId) {
        fallbackRunStartMs = if (running) System.currentTimeMillis() else null
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) readPickedImage(context, uri, pendingImages, scope) { msg -> vm.chatNotice.value = msg }
    }

    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it.userMessage); vm.chatError.value = null }
    }
    // 真机反馈：改完权限等操作会弹一条 snackbar —— 原生没有这类提示，全部取消。
    // notice 通道保留（供其它非提示用途读取），但不再自动弹出。
    LaunchedEffect(notice) {
        if (notice != null) vm.chatNotice.value = null
    }
    LaunchedEffect(showModelSheet) { if (showModelSheet) vm.loadCatalog() }

    // 跟随策略（0.9.8 重写，逐条对齐原生 ScrollFollow / use-chat-reading）：
    //
    // 此前两处错：
    //   1) 用 `nearBottom`（布局派生）**无条件**覆盖 following——内容一长高就判 false，
    //      程序化滚动动画进行中也被判 false 并把自身动画取消（LaunchedEffect 键变 → 重启）；
    //   2) 跟随触发键只有「节点数/末条 key/流式块长度」，节点内文本增长（最常见的情况）
    //      不改变这些键 → 根本不触发滚动。
    //
    // 原生口径（use-scroll-follow.ts:90-95 / use-chat-reading.ts:159-190）：
    //   - `sample(metrics, movedByReader)`：**只有读者移动**才重算
    //     `following = nearBottom(metrics)`；原生动画中的位移不算读者移动；
    //   - 内容增长由 viewport 的 ResizeObserver 触发 `reading.onResize()`，
    //     followingTail 时 `followTail()` 贴底（instant），与"谁让它长高"无关。
    //
    // 读者实际拖动和惯性滚动落地时采样跟随意图；布局变化只触发跟随。
    val following = remember(sessionId) { mutableStateOf(true) }
    // C7：IME 动画期间列表被压缩，此时不做锚定判定，settled 后再补
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    var settledImeBottom by remember { mutableStateOf(-1) }
    LaunchedEffect(imeBottom) {
        kotlinx.coroutines.delay(120) // 每帧重启，只有值稳定后才会走到这
        settledImeBottom = imeBottom
    }

    // BackHandler（结构重构）：抽屉开 → 关抽屉；子智能体只读视图的返回由 MainActivity 处理；
    // 其余走系统默认（退出应用）—— 不再有"返回列表"行为（全屏列表页已删除）
    androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    // U6 字号 delta：整个会话宿主（消息流/composer/dock/抽屉）按同一 delta 联动缩放。
    // 数据源复用 UiPrefs.fontSize（与 Markdown.kt 的 LocalChatFontScale 同源，不加新数据流），
    // 此处统一 provide；消费方只读 design.LocalDshFontDelta。
    val fontSizeSetting by cloud.chii.dshmobile.store.UiPrefs.fontSize.collectAsStateWithLifecycle()
    val fontDelta = cloud.chii.dshmobile.design.DshFontDelta.of(fontSizeSetting)
    // U10 两栏判定（唯一分界点，见 design/WindowSizeClass.kt）：Expanded → 常驻栏两栏；
    // Compact/Medium → 现状单栏 + Modal 抽屉。UI 代码里不出现任何两栏相关 dp 阈值。
    val twoPane = cloud.chii.dshmobile.design.isTwoPaneWidth(
        cloud.chii.dshmobile.design.rememberWindowWidthSizeClass(),
    )
    // U10 状态保留策略（与 TwoPaneChatLayout 头注释同口径）：跨布局形态要保留的状态全部
    // 提升到布局分界（TwoPaneChatLayout）之外，形态切换时子树重建也不丢——
    //  1) 输入草稿：rememberSaveable(sessionId)，切会话重置、折叠形态切换/进程重建保留；
    //  2) 滚动位置：下方 listState（rememberLazyListState，带 Saver）；
    //  3) 首屏锚定标记：anchoredForSession（rememberSaveable），避免形态切换后 MessageList
    //     子树重建把 anchored 复位回 false 触发"强行回底"、破坏用户当前阅读位置。
    //  4) 「跟随」意图 following / 待发图片 pendingImages / 各弹层开关本就挂在本层，天然保留。
    val draftInput = rememberSaveable(sessionId) { mutableStateOf("") }
    val anchoredForSession = rememberSaveable(sessionId) { mutableStateOf(false) }
    androidx.compose.runtime.CompositionLocalProvider(
        cloud.chii.dshmobile.design.LocalDshFontDelta provides fontDelta,
    ) {
    // U10：两栏宿主（Expanded 两栏 / 其余单栏 Modal），SessionDrawer 内容 composable 两种形态共用
    TwoPaneChatLayout(
        twoPane = twoPane,
        drawerState = drawerState,
        drawerContent = {
            SessionDrawer(
                vm = vm,
                onOpenSession = { sid ->
                    scope.launch { drawerState.close() } // 两栏形态下 drawerState 恒闭，close 为 no-op
                    vm.openChat(sid)
                },
                onNewSession = {
                    scope.launch { drawerState.close() }
                    vm.newChat()
                },
            )
        },
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = c.bgBase,
            // U4 定案（原「行为不确定」注释作废）：Scaffold 不注入 systemBars，底部 inset 全部
            // 由 ComposerZone 一处显式消费——先 navigationBarsPadding() 吃掉手势条区域，
            // 再 imePadding() 只补 (ime − navbar) 的差值。Compose 的 inset 修饰符消费后，
            // 子树的 imePadding 自动变为 no-op，因此不会双重叠加；键盘收起时剩余高度 =
            // 导航条高度，与无键盘时一致。这条行为是确定性的：消费顺序见 ComposerZone。
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Column {
                    if (conn == ConnState.Offline) {
                        ConnStrip(conn)
                    }
                    // C1 集成（已接线）：顶栏子智能体 chip + 点击开目录弹层；
                    // 顶栏左侧 menu 开半屏抽屉（列表入口唯一）
                ChatTopBar(
                    title = chatMeta.title,
                    hostPreset = hostPreset,
                    conn = conn,
                    dshAddress = vm.gateway?.baseUrl,
                    onRefreshSessions = { vm.refreshSessions() },
                    onForgetPairing = { vm.forgetPairing() }, // 重新配对：forgetPairing → PairScreen
                    subagentChip = subagentChip,
                    onOpenSubagents = { vm.openSubagentSheet() },
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    // U10：两栏形态下抽屉已常驻，顶栏 menu 入口隐藏（列表入口唯一原则保持）
                    showDrawerButton = !twoPane,
                    // 任务 4.4：后台任务入口（原生 JobListAction 同在会话头动作槽 slot
                    // 'conversation.session.header.actions'，slot-catalog.ts:2092；方案原定
                    // composer 控制行按「若原生放别处按原生」改为顶栏，composer 区不动）
                    jobsRunning = jobsUi.rows.count { it.live },
                    onOpenJobs = { showJobsSheet = true },
                    // 任务 4.5：定时任务入口（原生 ScheduleCatalogAction 同在会话头动作槽，
                    // ScheduleCatalogAction.tsx:40 gated by schedule/list 访问；手机端恒显）
                    onOpenSchedule = { showScheduleSheet = true; vm.schedule.refresh() },
                )
                }
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    MessageList(
                        vm = vm,
                        itemsFlow = vm.chatItems,
                        tailFlow = vm.chatTail,
                        listState = listState,
                        sessionKey = sessionId,
                        running = running,
                        following = following.value,
                        onFollowingChange = { following.value = it },
                        // A2.4：SCHEDULE 卡宿主口 → schedule 抽屉（与顶栏入口同一状态/刷新口径）
                        onOpenScheduleDrawer = { showScheduleSheet = true; vm.schedule.refresh() },
                        // U10 状态保留：锚定标记提升（见 ChatScreen 顶部 U10 注释块）
                        anchored = anchoredForSession,
                        modifier = Modifier.weight(1f),
                    )
                    // 反馈修复卡 A（0.9.5）：「深度求索中」固定槽位——在消息流之外、
                    // 输入框上方常驻（running 时），与对话内容滚动无关（对标原生
                    // RunningStatus 独立计时语义；移动端按用户要求固定不随流滚动）
                    if (running) {
                        DeepDivingStatusRow(startTimeMs = chatMeta.runningSinceMs ?: fallbackRunStartMs ?: System.currentTimeMillis())
                    }
                    ComposerZone(
                        vm = vm,
                        sessionKey = sessionId,
                        // U10 状态保留：输入草稿提升到布局分界之外（见顶部 U10 注释块）
                        input = draftInput,
                        pendingImages = pendingImages,
                        onPickImage = {
                            pickImage.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onModelClick = { showModelSheet = true },
                        onOpenPermissionPicker = { showPermissionPicker = true },
                    )
                }
                // 「↓ 新消息」胶囊（§5.4）
                AnimatedVisibility(
                    visible = !following.value,
                    enter = scaleIn(initialScale = 0.8f) + fadeIn(),
                    exit = fadeOut(),
                    // 真机反馈：胶囊应在输入框右上方，不是屏幕底部居中
                    // 真机反馈：要贴在输入框**外侧**右上角（卡片上沿之上），不是卡片内部
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 132.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = c.bgLayer,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
                        shadowElevation = 3.dp,
                        modifier = Modifier.clickable {
                            following.value = true
                            scope.launch {
                                val n = listState.layoutInfo.totalItemsCount
                                if (n > 0) listState.animateScrollToItem(n - 1)
                            }
                        },
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(DshIcons.ChevronDown), null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新消息", style = MaterialTheme.typography.labelSmall, color = c.labelSecondary)
                        }
                    }
                }
            }
        }
    }

    if (showUsageDetail) {
        val usage by vm.chatUsage.collectAsStateWithLifecycle()
        val glm by vm.glmQuota.collectAsStateWithLifecycle()
        val glmLoading by vm.glmLoading.collectAsStateWithLifecycle()
        val glmEnabled by vm.glmExperimentEnabled.collectAsStateWithLifecycle()
        UsageDetailDialog(
            usage = usage.usage,
            contextUsed = usage.used,
            contextWindow = usage.window,
            selection = vm.chatMeta.collectAsStateWithLifecycle().value.selection,
            // A4：GLM 额度收进用量 dialog（实验开关开启时展示；dock 不再常驻 GLM 胶囊）
            glm = if (glmEnabled) glm else null,
            glmLoading = glmEnabled && glmLoading,
            onRefreshGlm = { vm.refreshGlm(force = true) },
            onDismiss = { showUsageDetail = false },
        )
    }

    // 模型选择弹层（S3.5 自 ChatScreen 迁至 ModelPickerSheet.kt，§14.3 完善）
    if (showModelSheet) {
        val meta by vm.chatMeta.collectAsStateWithLifecycle()
        ModelPickerSheet(
            catalog = catalog,
            catalogState = catalogState,
            current = meta.selection,
            selecting = selecting,
            onSelect = { sel -> vm.selectModel(sel) { ok -> if (ok) showModelSheet = false } },
            onRetry = { vm.loadCatalog(force = true) },
            onDismiss = { showModelSheet = false },
        )
    }

    // A5：斜杠命令 permission → 打开权限选择器（复用 PermissionPresetSheet，§2 语义）
    if (showPermissionPicker) {
        val permOptions by vm.permissionOptions.collectAsStateWithLifecycle()
        val permCurrent by vm.permissionCurrent.collectAsStateWithLifecycle()
        val permLoading by vm.permissionLoading.collectAsStateWithLifecycle()
        val permError by vm.permissionError.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { vm.loadPermissions(force = true) }
        PermissionPresetSheet(
            current = permCurrent,
            options = permOptions.orEmpty(),
            loading = permLoading,
            error = permError,
            onSelect = { value ->
                vm.selectPermission(value)
                showPermissionPicker = false
            },
            onDismiss = { showPermissionPicker = false },
        )
    }

    // C1 集成：子智能体目录弹层（session/projections）；点条目进只读视图（Screen.Subagent）
    SubagentSheet(
        sheet = subagentSheetUi,
        onOpen = { childId ->
            val sid = (vm.screen.value as? Screen.Chat)?.sessionId ?: return@SubagentSheet
            vm.openSubagentView(sid, childId)
        },
        onDismiss = { vm.closeSubagentSheet() },
    )

    // 任务 4.4：后台任务抽屉（job/list + job/follow；展开才拉流收起即断，见 ChatScreen 顶部接线）
    if (showJobsSheet) {
        JobsSheet(
            panel = jobsPanel,
            onDismiss = { showJobsSheet = false },
        )
    }
    // 任务 4.5：定时任务抽屉（列表 + 简化四档编辑器；数据面 vm.schedule = ChatStore.schedule）
    if (showScheduleSheet) {
        ScheduleSheet(
            store = vm.schedule,
            onDismiss = { showScheduleSheet = false },
        )
    }
    } // CompositionLocalProvider(LocalDshFontDelta)
}

/** §14.4 发送端允许直接透传的图片 mediaType 白名单（审查条目8）；heic/heif 等一律转码。 */
private val SENDABLE_IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")

/**
 * Photo Picker 结果处理（审查条目8：mediaType 白名单）：
 *  - mime ∈ {png,jpeg,webp,gif} → 原样读字节 → base64（NO_WRAP，admission 要求 canonical base64）暂存；
 *  - mime 为 null → 按解码结果定 mediaType：能解出位图 → 重压缩 JPEG 后按 image/jpeg 暂存；
 *  - 其余（heic/heif/…）→ 解码 Bitmap 后重压缩 JPEG（质量 85）转 base64 暂存；
 *  - 解码/压缩失败 → chatNotice 提示并跳过（不阻塞发送）。
 */
private fun readPickedImage(
    context: Context,
    uri: Uri,
    into: MutableList<PendingImage>,
    scope: CoroutineScope,
    onNotice: (String) -> Unit,
) {
    scope.launch(Dispatchers.IO) {
        val cr = context.contentResolver
        val mime = runCatching { cr.getType(uri) }.getOrNull()
        if (mime != null && mime in SENDABLE_IMAGE_TYPES) {
            val bytes = runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return@launch
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            withContext(Dispatchers.Main) { into.add(PendingImage(mediaType = mime, dataBase64 = b64)) }
            return@launch
        }
        // 白名单外 / 未知 mime：解码 → 重压缩 JPEG（质量 85）转码为可发送格式
        val bytes = runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return@launch
        val jpegB64 = runCatching {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            when {
                bitmap == null -> null // 解码失败（mime null 时按解码结果判定非图片）
                else -> {
                    val out = ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) {
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    } else null
                }
            }
        }.getOrNull()
        if (jpegB64 == null) {
            // 审查条目8：解码/压缩失败 → chatNotice 提示并跳过
            withContext(Dispatchers.Main) { onNotice("该图片格式不受支持，已跳过") }
            return@launch
        }
        withContext(Dispatchers.Main) { into.add(PendingImage(mediaType = "image/jpeg", dataBase64 = jpegB64)) }
    }
}

/**
 * composer 区（S2/S3.5/S3.6 + 规范 §4/§6 接线，自上而下）：
 * 排队条（§8.2）→ 审批卡（§14.1）→ 追问卡（§14.2，与审批卡互斥、一次一张）→
 * 附件 rail（§14.4）→ [ComposerCard（+" 命令/附件菜单、权限 pill、模型·effort pill、发送四态、
 * 斜杠命令菜单）] → ComposerCard **下方**居中 dock（规范 §6：ContextMeter + 活动/用量 pills，
 * gap 12dp、minHeight 22dp；点 pill 开详情 dialog）。
 * 原上方位置的 ContextMeter/StatsDock 调用已移除；输入槽经 ComposerStack（任务 3.5）挂载：
 * Todo→Goal→Queue 栈序预留，本卡挂 queueDock（任务 3.1 QueueDock 真队列，原 QueuedBar 已删）。
 */
@Composable
private fun ComposerZone(
    vm: AppViewModel,
    sessionKey: String?, // 审查条目9：会话 key 透传给 ComposerBar
    // U10 状态保留：草稿状态由 ChatScreen 主体持有（rememberSaveable），本组件只读写不持有，
    // 折叠/展开形态切换导致子树重建时草稿不丢
    input: androidx.compose.runtime.MutableState<String>,
    pendingImages: MutableList<PendingImage>,
    onPickImage: () -> Unit,
    onModelClick: () -> Unit,
    onOpenPermissionPicker: () -> Unit, // A5：斜杠命令 permission → 权限选择器
) {
    val pendingMap by vm.pendingInteractions.collectAsStateWithLifecycle()
    val busyIds by vm.interactionBusy.collectAsStateWithLifecycle()
    val usage by vm.chatUsage.collectAsStateWithLifecycle()
    val stats by vm.chatStats.collectAsStateWithLifecycle()
    val breakdown by vm.chatBreakdown.collectAsStateWithLifecycle()
    val statsSource by vm.chatStatsSource.collectAsStateWithLifecycle() // U7：来源标记
    // 任务 3.1 真队列：QueueDock 镜像与失败文案（原 QueuedBar 只读条已删）
    val queueItems by vm.queuedItems.collectAsStateWithLifecycle()
    val queueError by vm.queueError.collectAsStateWithLifecycle()
    // 任务 3.2/3.3：TodoDock / GoalBar 数据源（宿主投影，follow 事件流折叠）
    val currentTodos by vm.currentTodos.collectAsStateWithLifecycle()
    val currentGoal by vm.currentGoal.collectAsStateWithLifecycle()

    // U4 定案：composer 区底部 inset 的唯一消费点。navigationBars 先消费（含手势条区域）
    // → imePadding 只补 (ime − navbar) 差值；键盘收起只剩导航条高度，无跳变。
    // 子级（ComposerBar / PlanActiveBar / dock 行）的 imePadding 因 inset 已被本层消费，
    // 全部退化为 no-op，不会双重叠加——「新消息」胶囊随 composer 整体上移，不会被键盘遮挡。
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // 任务 3.5：composer 上方栈式容器，三 slot 齐挂，栈序定死 Todo→Goal→Queue
        ComposerStack(
            todoDock = { TodoDock(todos = currentTodos) },
            goalBar = {
                GoalBar(
                    goal = currentGoal,
                    onEdit = vm::goalEdit,
                    onPause = vm::goalPause,
                    onResume = vm::goalResume,
                    onClear = vm::goalClear,
                )
            },
            queueDock = {
                QueueDock(
                    items = queueItems,
                    error = queueError,
                    onEdit = vm::queueEdit,
                    onRemove = vm::queueRemove,
                    onSteer = vm::queueSteer,
                    onDismissError = vm::queueDismissError,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            },
        )

        // §14.1/§14.2：一次一张，先审批后追问（全局 pending，切会话不丢）
        val approval = pendingMap.values.firstOrNull { it.kind == "approval/request" }
        if (approval != null) {
            val v = parseApprovalView(approval.payload)
            if (v != null) {
                ApprovalCard(
                    toolName = v.toolName,
                    reasonText = v.reasonText,
                    busy = approval.eventId in busyIds,
                    onAllow = { vm.answerApproval(approval.eventId, true) },
                    onReject = { vm.answerApproval(approval.eventId, false) },
                    // 任务 3.6：透传原始载荷给审批卡（命令/参数详情键值提取用）
                    payload = approval.payload,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            } else {
                // 审查条目12：解析失败（缺 toolName 等）兜底渲染通用卡（等待审批 + eventId +
                // 允许/拒绝）——不渲染会让 agent 端永久挂起等审批
                GenericApprovalCard(
                    eventId = approval.eventId,
                    busy = approval.eventId in busyIds,
                    onAllow = { vm.answerApproval(approval.eventId, true) },
                    onReject = { vm.answerApproval(approval.eventId, false) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        } else {
            // 任务 3.7：QuestionComposer 接管（全屏 sheet + 草稿持久 + 计划评审并入）
            val question = pendingMap.values.firstOrNull { it.kind == "user-questions/request" }
            if (question != null) {
                val qv = parseQuestionsView(question.payload)
                if (qv != null) {
                    // 草稿 prune（对齐原生 draft-store.prune）：只保留仍在待交互层的 eventId，
                    // 提交/取消成功（settle）后草稿随事件一并清除；提交失败卡片仍在，草稿保留
                    LaunchedEffect(pendingMap.keys) {
                        cloud.chii.dshmobile.store.QuestionDraftStore.prune(pendingMap.keys)
                    }
                    QuestionComposer(
                        eventId = question.eventId,
                        questions = qv.questions,
                        busy = question.eventId in busyIds,
                        onSubmit = { json -> vm.answerQuestions(question.eventId, json) },
                        onCancel = { vm.cancelQuestions(question.eventId) },
                        // 任务 3.4 第 3 点并入：intent=plan-review → 评审条（approve/decline 标签按名应答）
                        planReview = planReviewLabelsOf(question.payload),
                        timedWait = questionTimedWait(question.payload),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }

        // §14.4 附件 rail：待发送缩略图 + 移除角标
        AttachmentRail(
            images = pendingImages.toList(),
            onRemove = { i -> pendingImages.removeAt(i) },
        )

        // 用户反馈修复卡 1：计划模式开启态独立状态条（ComposerStack 之外、composer 卡紧上方，
        // 仅 planActive||pending 时渲染；原生 PlanModeControl.tsx 口径——开启才显示、整行点击退出）
        val planActiveBar by vm.planModeActive.collectAsStateWithLifecycle()
        val planPendingBar by vm.planModePending.collectAsStateWithLifecycle()
        if (planActiveBar || planPendingBar) {
            cloud.chii.dshmobile.ui.components.PlanActiveBar(
                active = planActiveBar,
                pending = planPendingBar,
                onExit = { vm.setPlanMode(false) }, // wire = commands/execute '/plan off'（ChatStore.setPlanMode）
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .imePadding(),
            )
        }

        ComposerBar(
            vm = vm,
            // U10 状态保留：草稿为提升状态（ChatScreen 主体 rememberSaveable(sessionId)），
            // 切会话重置、形态切换保留（原 remember(draftKey) 本地持有的口径由提升键等价承载）
            input = input,
            images = pendingImages.toList(),
            onImagesSent = { pendingImages.clear() }, // 发送受理后清 rail（S3.6）
            onModelClick = onModelClick,
            onPickImage = onPickImage,
            onOpenPermissionPicker = onOpenPermissionPicker,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )

        // 规范 §6：composer 卡片下方居中 dock（ContextMeter + 活动/用量 pills，gap 12/minHeight 22）；
        // §1 设置「统计胶囊」：Hidden → pills 不渲染（user 12-06 反馈：ContextMeter 环保留）；
        // Compact → pills 只留 icon+数字（由 ComposerDock 尊重）
        val capsule by cloud.chii.dshmobile.store.UiPrefs.statsCapsule.collectAsStateWithLifecycle()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val showContext by cloud.chii.dshmobile.store.UiPrefs.showContextMeter.collectAsStateWithLifecycle()
            ComposerDock(
                usage = usage.usage,
                contextUsed = usage.used,
                contextWindow = usage.window,
                stats = stats,
                statsSource = statsSource,
                breakdown = breakdown,
                capsule = capsule,
                showContext = showContext,
            )
        }
    }
}

/** 排队条（§8.2）：已删除（任务 3.1 升级为 ui/components/QueueDock.kt 真队列 dock）。 */

/** 「+」附件按钮：已并入 ComposerCard 的 AddCommandButton（规范 §4，附件/命令合一入口）。 */

/**
 * Composer（叶子）：只有 running/sendPhase/meta/permission 变化时才重组。
 * 规范 §4/§5/§9 装配：
 *  - 模型 pill 文案 "{模型} · {effort名|默认}"（U+00B7 分隔，§5；effort id 经目录映射显示名）；
 *  - 权限 pill 状态来自 SettingsStore 投影，展开时触发目录加载（§2）；
 *  - 斜杠命令：全部走 commands/execute 通道（ChatStore.send 的 "/" 分流）；permission→选择器。
 */
@Composable
private fun ComposerBar(
    vm: AppViewModel,
    // U10 状态保留：草稿提升（MutableState 来自 ChatScreen 主体，rememberSaveable(sessionId)）
    input: androidx.compose.runtime.MutableState<String>,
    images: List<PendingImage>,
    onImagesSent: () -> Unit,
    onModelClick: () -> Unit,
    onPickImage: () -> Unit,
    onOpenPermissionPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val meta by vm.chatMeta.collectAsStateWithLifecycle()
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val phase by vm.sendPhase.collectAsStateWithLifecycle()
    // 任务 4.3「动态命令目录」：菜单数据源（目录命令 + 技能；离线兜底折叠在 CommandCatalogLogic）
    val slashCommands by vm.slashCommands.collectAsStateWithLifecycle()
    val slashSkills by vm.slashSkills.collectAsStateWithLifecycle()
    val slashMenuItems = remember(slashCommands, slashSkills) {
        CommandCatalogLogic.buildMenuItems(slashCommands, slashSkills)
    }
    val permOptions by vm.permissionOptions.collectAsStateWithLifecycle()
    val permCurrent by vm.permissionCurrent.collectAsStateWithLifecycle()
    val permLoading by vm.permissionLoading.collectAsStateWithLifecycle()
    val permError by vm.permissionError.collectAsStateWithLifecycle()
    // 任务 3.4「计划模式」：placeholder 状态源（宿主 plan/mode 回执为准；chip/开关 wire 已移至
    // ComposerZone 的 PlanActiveBar——用户反馈修复卡 1）
    val planActive by vm.planModeActive.collectAsStateWithLifecycle()
    // ModelSelect.tsx:125-137,395-400: catalog display name, and effort only when available.
    val catalogState by vm.catalogState.collectAsStateWithLifecycle()
    val modelLabel = remember(meta.selection, catalog, catalogState) {
        val sel = meta.selection ?: catalog?.default
        val selectedModel = catalog?.groups.orEmpty()
            .firstOrNull { it.id == sel?.provider }
            ?.models?.firstOrNull { it.id == sel?.model }
        val model = selectedModel?.name ?: if (catalogState == cloud.chii.dshmobile.domain.CatalogState.Loading) {
            "正在加载模型…"
        } else {
            "请选择模型"
        }
        val effortName = selectedModel?.let { choice ->
            val effective = sel?.effort ?: choice.defaultEffort
            when {
                effective != null -> choice.efforts.firstOrNull { it.id == effective }?.name ?: effective
                choice.efforts.isNotEmpty() -> "Default"
                else -> null
            }
        }
        if (effortName == null) model else "$model · $effortName"
    }
    // 审查条目9：草稿状态已提升（U10，见 ChatScreen 顶部注释块）——以会话为 key 的
    // rememberSaveable 在 ChatScreen 主体持有，切会话重置、折叠形态切换/进程重建均保留
    // 任务 4.2「@ 引用」：草稿尾 @token 触发菜单；query 变化经 VM 调 fileReferences/list
    // （300ms 防抖在 FileReferenceStore.request，连续输入只发末次 rpc）。候选流随重组刷新。
    val mentionCandidates by vm.fileRefCandidates.collectAsStateWithLifecycle()
    val mentionToken = FileReferenceLogic.activeAtToken(input.value)
    LaunchedEffect(mentionToken?.query) {
        val tok = mentionToken ?: return@LaunchedEffect
        vm.queryFileReferences(tok.query)
    }
    val showPermission by cloud.chii.dshmobile.store.UiPrefs.showPermission.collectAsStateWithLifecycle()
    val showModel by cloud.chii.dshmobile.store.UiPrefs.showModel.collectAsStateWithLifecycle()
    ComposerCard(
        showPermission = showPermission,
        showModel = showModel,
        value = input.value,
        onValueChange = { input.value = it },
        running = meta.running,
        sending = phase == SendPhase.Sending,
        canRetry = phase == SendPhase.Failed,
        onRetry = {
            // 重试末条未送达乐观项（按 id 定位，同消息列表点按重试口径）
            vm.chatItems.value.lastOrNull { it is ChatItem.User && it.sendState == SendState.Failed }
                ?.let { vm.retryById(it.key.removePrefix("opt-")) }
        },
        onSend = {
            val text = input.value.trim()
            if (text.isNotEmpty()) {
                vm.send(text, images) // S3.6：图片内联随文本发送（PLAN-05）；"/" 纯文本自动分流命令
                input.value = ""
                onImagesSent()
            }
        },
        onStop = { vm.cancel() },
        modelLabel = modelLabel,
        onModelClick = onModelClick,
        permission = PermissionPillState(
            current = permCurrent,
            options = permOptions.orEmpty(),
            loading = permLoading,
            error = permError,
        ),
        onPermissionSelect = { vm.selectPermission(it) },
        onPermissionOpen = { vm.loadPermissions() },
        onPickImage = onPickImage,
        // 任务 3.4「计划模式」：chip 开关 wire = commands/execute '/plan[ off]'（ChatStore.setPlanMode）
        // 用户反馈修复卡 1：计划模式开关 wire 移至 ComposerZone 的 PlanActiveBar（整行点击退出）
        planActive = planActive,
        // 任务 4.3：斜杠菜单数据（目录命令 + 技能 + Permission 本地固定项）传入 Composer
        menuItems = slashMenuItems,
        onSlashCommand = { cmd ->
            // 任务 4.3：统一分流——命令走 commands/execute（send 的 "/" 分流），本地特判项除外；
            // 剥掉 "/query" 前缀，保留草稿里命令后的参数（"输入 /goal xxx + 回车选中" → line=/goal xxx）
            val draft = input.value.trim()
            val args = draft.substringAfter(' ', "").trim()
            val line = "/" + cmd.name + if (args.isEmpty()) "" else " " + args
            when (cmd.kind) {
                // 本地特判：Permission 仍走本地权限 sheet（permission pill 同源 permissionPresets/catalog）
                CommandCatalogLogic.Kind.LocalPermission -> onOpenPermissionPicker()
                // 技能（原生 ui-skill 语义）：选中技能 = 落 plain text "/name args" 随普通消息发送，
                // 宿主预步（dsh-tool-skill）识别行首 /技能名后注入技能正文；send 的 "/" 分流先走
                // commands/execute，宿主 admission miss（技能非命令）回退普通 prompt——与原生等价
                CommandCatalogLogic.Kind.Skill -> { vm.send(line); input.value = "" }
                // 命令：统一 commands/execute 通道（含目录动态命令，不再限定内置六条）
                CommandCatalogLogic.Kind.Command -> { vm.send(line); input.value = "" }
            }
        },
        // 任务 4.2：@ 菜单数据 + 动词接线（默认动词=进入目录 drill；次级=选中此项注入引用文本，
        // 注入构造 FileReferenceLogic.applyDrill/applyPick，对照原生 grammar.ts formatFileMention）
        mentionItems = mentionCandidates,
        onMentionDrill = { cand ->
            val tok = FileReferenceLogic.activeAtToken(input.value) ?: return@ComposerCard
            input.value = FileReferenceLogic.applyDrill(input.value, tok, cand.path) // @词展开为目录路径，菜单继续过滤
        },
        onMentionPick = { cand ->
            val tok = FileReferenceLogic.activeAtToken(input.value) ?: return@ComposerCard
            input.value = FileReferenceLogic.applyPick(input.value, tok, cand.path, cand.isDirectory) // token 换成 @引用文本
        },
        modifier = modifier.fillMaxWidth(),
    )
}

/** 顶部连接状态细条（§8：仅 Disconnected/Offline 时保留；Reconnecting 由 ConnectionChip 表达）。 */
@Composable
private fun ConnStrip(conn: ConnState) {
    val c = DshTheme.colors
    Surface(
        color = (if (conn == ConnState.Reconnecting) c.accent else c.error).copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // C2b：状态行前缀图标——重连=WarningAmber、断开=WarningAmber（16dp，随文本色）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Icon(
                painterResource(DshIcons.Warning), // U2：原生警告三角（原 WarningAmber）
                contentDescription = null,
                tint = if (conn == ConnState.Reconnecting) c.accent else c.error,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (conn == ConnState.Reconnecting) "连接中断，正在重连…" else "已断开，请检查网络",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelPrimary,
            )
        }
    }
}

/**
 * 顶栏（§8 重样式）：menu（开半屏抽屉）+ 标题 14sp/weight500 + 右上 headerUtilities
 * （修复 0.9.0 反馈：子智能体 chip 与 ConnectionChip 移入标题区右对齐，actions 只留图标。）
 * ConnStrip 仅 Disconnected（Offline）时保留细条（Reconnecting 交给 ConnectionChip 表达）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    title: String?,
    hostPreset: String?,
    conn: ConnState,
    dshAddress: String?,
    onRefreshSessions: () -> Unit,
    onForgetPairing: () -> Unit,
    subagentChip: cloud.chii.dshmobile.domain.SubagentChipState? = null,
    onOpenSubagents: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    // U10：两栏形态下抽屉常驻，menu 入口不渲染（false → navigationIcon 为空）
    showDrawerButton: Boolean = true,
    jobsRunning: Int = 0, // 任务 4.4：运行中后台任务数（>0 入口点染品牌色）
    onOpenJobs: () -> Unit = {},
    onOpenSchedule: () -> Unit = {}, // 任务 4.5：定时任务入口（原生 ScheduleCatalogAction 同槽位）
) {
    val c = DshTheme.colors
    TopAppBar(
        navigationIcon = {
            if (showDrawerButton) {
                IconButton(onClick = onOpenDrawer) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(cloud.chii.dshmobile.R.drawable.ic_dsh_panel_left),
                        contentDescription = "打开会话列表",
                        tint = c.labelPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        },
        title = {
            // 修复（用户反馈 0.9.0）：子智能体 chip 与 ConnectionChip 移入标题区（右对齐），
            // actions 只留图标按钮——原布局 4 元素挤 actions，窄屏裁掉连接胶囊文字。
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChatHeaderTitle(
                    title = title,
                    hostPreset = hostPreset,
                    subagents = subagentChip,
                    onOpenSubagents = onOpenSubagents,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                ConnectionChip(conn, dshAddress, onRefreshSessions, onForgetPairing)
            }
        },
        actions = {
            // 任务 4.4：后台任务入口（原生 JobListAction，IconLayersOutlineRegular → DshIcons.Jobs；
            // 运行中 >0 时图标点染品牌色作轻提示）
            IconButton(onClick = onOpenJobs) {
                Icon(
                    painterResource(cloud.chii.dshmobile.ui.icons.DshIcons.Jobs),
                    contentDescription = "后台任务",
                    tint = if (jobsRunning > 0) c.brand else c.labelPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            // 任务 4.5：定时任务入口（时钟图标，原生 SessionScheduleCatalog 同在会话头动作槽）
            IconButton(onClick = onOpenSchedule) {
                Icon(
                    painterResource(cloud.chii.dshmobile.ui.icons.DshIcons.ScheduleClock),
                    contentDescription = "定时任务",
                    tint = c.labelPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bgBase),
    )
}

/**
 * ConnectionChip（§8）：8dp 状态点 + 12sp「已连接 / 重连中… / 已断开」，
 * 色 = labelTertiary / warn / error；点按弹连接设置对话框。
 */
@Composable
private fun ConnectionChip(
    conn: ConnState,
    dshAddress: String?,
    onRefreshSessions: () -> Unit,
    onForgetPairing: () -> Unit,
) {
    val c = DshTheme.colors
    var showDialog by remember { mutableStateOf(false) }
    val (dot, label, color) = when (conn) {
        ConnState.Live, ConnState.Idle -> Triple(true, "已连接", c.labelTertiary)
        ConnState.Connecting, ConnState.Reconnecting -> Triple(false, "重连中…", c.warn)
        ConnState.Offline -> Triple(false, "已断开", c.error)
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(DshRadius.pill))
            .background(c.bgLayer)
            .clickable(interactionSource = interaction, indication = null) { showDialog = true }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (dot) color else color.copy(alpha = 0.6f)),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, color = color, maxLines = 1)
    }
    if (showDialog) {
        ConnectionSettingsDialog(
            dshAddress = dshAddress,
            onRefresh = { showDialog = false; onRefreshSessions() },
            onForgetPairing = { showDialog = false; onForgetPairing() },
            onDismiss = { showDialog = false },
        )
    }
}

/** 连接设置对话框（§8）：当前 DSH 地址 + 重新配对（forgetPairing）+ 刷新（refreshSessions）。 */
@Composable
private fun ConnectionSettingsDialog(
    dshAddress: String?,
    onRefresh: () -> Unit,
    onForgetPairing: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("连接设置", color = c.labelPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("当前 DSH 地址", style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
                Text(
                    dshAddress ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) { Text("刷新", color = c.brandPrimary) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                TextButton(onClick = onForgetPairing) { Text("重新配对", color = c.error) }
                TextButton(onClick = onDismiss) { Text("关闭", color = c.labelSecondary) }
            }
        },
        containerColor = c.bgLayer,
    )
}

/** 消息流（任务 1.2 起节点驱动）：只有本组件 collect items；tail 独立叶子组件；顶部为「加载更早」行（§8.3）。 */
@Composable
private fun MessageList(
    vm: AppViewModel,
    itemsFlow: StateFlow<PersistentList<ChatItem>>,
    tailFlow: StateFlow<TailState?>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    sessionKey: String?, // 审查条目10：会话标识，用于重置「已定位」标记
    running: Boolean,
    following: Boolean,
    // U10 状态保留：首屏锚定标记提升到 ChatScreen 主体（rememberSaveable(sessionId)），
    // 形态切换重建本子树时不会复位回 false 而强行回底（否则破坏用户当前滚动位置）
    anchored: androidx.compose.runtime.MutableState<Boolean>,
    onFollowingChange: (Boolean) -> Unit = {}, // 滚动落地时回报跟随意图（读者移动才改）
    onOpenScheduleDrawer: () -> Unit = {}, // A2.4：SCHEDULE 卡「查看」→ schedule 抽屉（宿主口）
    modifier: Modifier = Modifier,
) {
    val items by itemsFlow.collectAsStateWithLifecycle()
    // 展示策略（原生 presentation-policy）：stepGrouping 决定投影层是否做过程分组——
    // `none`（冗长档）不分组，推理块与工具行保持平铺；其余档分组，推理段进组。
    val stepDetailMode by cloud.chii.dshmobile.store.UiPrefs.stepDetail.collectAsStateWithLifecycle()
    val stepGrouping = cloud.chii.dshmobile.store.presentationPolicyOf(stepDetailMode).stepGrouping
    val collapseTiming by cloud.chii.dshmobile.store.UiPrefs.stepCollapse.collectAsStateWithLifecycle()
    // 任务 1.2：渲染数据源切到节点流——由 ChatNodeFolder 纯投影派生 ChatNode 序列
    //（与 SessionReducer.nodes 是同一投影函数；此处直接从 items 投影是因为 store 层乐观项
    // （opt- 发送中/排队/未送达）只存在于 chatItems，且 store 层本卡冻结——reducer 把乐观项
    // 收编进自身后，这里可无缝换成直读 reducer.nodes，分派逻辑零改动）
    val nodes = remember(items, stepGrouping, running, collapseTiming) {
        // running 决定轨迹末尾那一段过程组是否"已结算"（组头实时活动语 vs 活动摘要）
        ChatNodeFolder.project(
            items,
            groupProcess = stepGrouping != StepGrouping.None,
            running = running,
            deferLatestCompleted = collapseTiming == cloud.chii.dshmobile.store.UiPrefs.StepCollapse.NextInput,
            historyGrouping = stepGrouping == StepGrouping.History,
        )
    }
    val olderState by vm.olderState.collectAsStateWithLifecycle()
    val olderAvailable by vm.olderAvailable.collectAsStateWithLifecycle()
    val olderCursor by vm.olderCursor.collectAsStateWithLifecycle()
    val tail by tailFlow.collectAsStateWithLifecycle()
    // 0.9.5：「深度求索中」状态已上提至会话宿主层（固定槽位），本组件不再 collect running
    // U10：anchored 提升为参数（原 `remember(sessionKey)` 本地标记已移到 ChatScreen 主体）
    // C7：IME inset 动画期间跳过锚定（列表被压缩会瞬时抖动 → 跳顶），动画稳定后补一次定位到底
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    var settledIme by remember { mutableStateOf(-1) }
    LaunchedEffect(imeBottom) {
        kotlinx.coroutines.delay(120) // 每帧重启，只有值稳定后才提交并触发下方锚定
        settledIme = imeBottom
    }
    val followThresholdPx = with(LocalDensity.current) { 24.dp.toPx() }
    fun nearBottomNow(): Boolean {
        if (!listState.canScrollForward) return true
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return false
        return last.index == info.totalItemsCount - 1 &&
            last.offset + last.size + info.afterContentPadding - info.viewportEndOffset <= followThresholdPx
    }
    val followChanged by androidx.compose.runtime.rememberUpdatedState(onFollowingChange)
    // ScrollFollow.sample updates intent only for reader motion. Drag and its inertial scroll
    // arrive through nested scroll, while LazyListState positioning and layout changes do not.
    val readerScroll = remember(listState, sessionKey, followThresholdPx) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            private var readerMoved = false

            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (consumed.y != 0f && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) {
                    readerMoved = true
                    followChanged(nearBottomNow())
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPostFling(
                consumed: androidx.compose.ui.unit.Velocity,
                available: androidx.compose.ui.unit.Velocity,
            ): androidx.compose.ui.unit.Velocity {
                if (readerMoved) followChanged(nearBottomNow())
                readerMoved = false
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    // ---- 2) 首次进入会话锚定到底（保护逻辑不变：等行挂齐 + 落地校验 + 重试）----
    LaunchedEffect(sessionKey, settledIme, nodes.size) {
        // nodes.size 入键：会话历史晚到（先空后到）时锚定仍能触发；anchored 后本 effect 立即返回
        if (anchored.value || nodes.isEmpty() || imeBottom != settledIme) return@LaunchedEffect
        val index = nodes.size + 1
        var wait = 0
        while (listState.layoutInfo.totalItemsCount != nodes.size + 2 && wait++ < 50) {
            kotlinx.coroutines.delay(20)
        }
        var tries = 0
        while (tries++ < 10) {
            listState.scrollToItem(index)
            kotlinx.coroutines.delay(60) // 等一帧布局落地（项目帧纪律：不用 withFrameNanos，用 delay）
            val li = listState.layoutInfo
            val lastVisible = li.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (li.totalItemsCount > 0 && index < li.totalItemsCount && lastVisible >= li.totalItemsCount - 1) break
        }
        anchored.value = true
    }
    // ---- 3) 内容增长跟随（原生 viewport ResizeObserver → reading.onResize → followTail）----
    // 布局一变就检查：只要意图仍是跟随且不在底部，立即贴底（instant，同原生 followTail 默认）。
    // 这一步覆盖"同一节点内文本变长"——旧实现只盯节点数与流式块长度，恰好漏掉最常见的情况。
    LaunchedEffect(sessionKey, following, anchored.value) {
        if (!following || !anchored.value) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            Triple(
                listState.isScrollInProgress,
                info.viewportEndOffset,
                info.totalItemsCount to info.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) },
            )
        }.collect { (scrolling) ->
            if (!scrolling && listState.canScrollForward) {
                val lastIndex = listState.layoutInfo.totalItemsCount - 1
                if (lastIndex >= 0) {
                    listState.scrollToItem(lastIndex)
                    val layout = listState.layoutInfo
                    val last = layout.visibleItemsInfo.lastOrNull { it.index == lastIndex }
                    if (last != null && listState.canScrollForward) {
                        val remaining = last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset
                        listState.scrollBy(remaining.coerceAtLeast(0).toFloat())
                    }
                }
            }
        }
    }
    // 自动加载更早（原生 useChatNavigation：滚到历史边缘就 loadOlder，没有"点按钮"这一步）。
    // 头插会改变索引，加载前记下当前首个可见项（key+偏移），落地后按 key 还原阅读位置。
    var olderAnchor by remember(sessionKey) { mutableStateOf<Pair<String, Int>?>(null) }
    // Observe the viewport itself: an items-only effect cannot see a reader scrolling to the top.
    // Restart when beforeSeq advances even if the page has no renderable items.
    var lastAutoLoadCursor by remember(sessionKey) { mutableStateOf(-1L) }
    LaunchedEffect(listState, sessionKey, olderCursor, olderState, olderAvailable, anchored.value, olderAnchor) {
        if (!olderAvailable || (olderState != OlderState.Idle && olderState != OlderState.Done) || !anchored.value) {
            return@LaunchedEffect
        }
        snapshotFlow { !listState.canScrollBackward }.collect { atTop ->
            if (!atTop) {
                // A fresh reader return to the top may retry a failed request at the same cursor.
                lastAutoLoadCursor = -1L
                return@collect
            }
            if (!shouldRequestOlder(olderAvailable, olderState, anchored.value, atTop,
                    olderAnchor != null, olderCursor, lastAutoLoadCursor)) return@collect
            lastAutoLoadCursor = olderCursor
            olderAnchor = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key != "older" }
                ?.let { v -> (v.key as? String)?.let { k -> k to v.offset } }
            vm.loadOlder()
        }
    }
    // 重连会把 items 重建：锚定标记复位，否则新内容到齐后不再定位，表现为"滚动不稳"。
    LaunchedEffect(items.isEmpty(), sessionKey) {
        if (items.isEmpty()) {
            anchored.value = false
            olderAnchor = null
            lastAutoLoadCursor = -1L
        }
    }
    LaunchedEffect(nodes.size, olderCursor) {
        val anchor = olderAnchor ?: return@LaunchedEffect
        val index = nodes.indexOfFirst { it.key == anchor.first }
        if (index >= 0) {
            listState.scrollToItem(index + 1, -anchor.second)
        }
        olderAnchor = null
    }
    LaunchedEffect(olderState) {
        if (olderState == OlderState.Idle || olderState == OlderState.Exhausted) olderAnchor = null
    }
    // 任务 A2.2：JOB 卡的 job/follow / job/kill 宿主口实现（复用 JobsPanel.JobsFolder 纯逻辑；
    // 卡展开才拉流、收起即断；离开本组合随 remember 丢弃并断流，AppViewModel 零改动）
    val listScope = rememberCoroutineScope()
    val jobLive = remember(vm) {
        cloud.chii.dshmobile.store.JobTranscriptLive(
            gateway = { vm.gateway },
            sessionId = { sessionKey },
            scope = listScope,
        )
    }
    androidx.compose.runtime.DisposableEffect(jobLive) { onDispose { jobLive.dispose() } }
    // 任务 1.2：renderer 宿主口（user 乐观项重试 / attachment-image 读回经 vm 动作）
    // 任务 3.8：追加消息动作栏三口（复制=本地剪贴板；赞踩/分支=vm 转发）
    // 任务 A2：追加 JOB 停止/输出流、SUBAGENT 视图、SCHEDULE 抽屉口（renderer 不持单例）
    val host = remember(vm) {
        object : ChatNodeHost {
            override fun retryUserById(id: String) = vm.retryById(id)
            override suspend fun readAttachmentBitmap(att: ChatItem.AttachmentImage) = vm.readAttachmentBitmap(att)
            override fun cachedAttachment(attachmentId: String) = vm.imageCache.get(attachmentId)
            override fun cacheAttachment(attachmentId: String, bitmap: Bitmap) = vm.imageCache.put(attachmentId, bitmap)
            override fun copyMessageText(text: String) = vm.copyMessageText(text)
            // A7：赞踩提交带分类（FeedbackDialog 收集；撤回传 null）
            override fun submitFeedback(messageId: String, positive: Boolean, note: String?, category: String?) =
                vm.submitFeedback(messageId, positive, note, category)
            override val feedbackRatings = vm.feedbackRatings
            override fun forkSession(atSeq: Long?) = vm.forkSession(atSeq)
            override fun assistantMessageId(seq: Long) = vm.assistantMessageId(seq)
            override fun killJob(jobId: String) = jobLive.kill(jobId)
            override fun expandJobOutput(jobId: String) = jobLive.expand(jobId)
            override fun collapseJobOutput(jobId: String) = jobLive.collapse()
            override val jobOutputs = jobLive.outputs
            override fun openSubagent(childId: String) {
                val sid = (vm.screen.value as? Screen.Chat)?.sessionId ?: return
                vm.openSubagentView(sid, childId) // 与 SubagentSheet.onOpen 同口径（Screen.Subagent 只读视图）
            }
            override fun openScheduleDrawer() = onOpenScheduleDrawer()
            // A3：用户气泡里的会话引用 chip → 走既有 openChat 通道切会话
            override fun openSession(sessionId: String) = vm.openChat(sessionId)
            // A6 去重口：该计划（callId）的评审请求是否仍在途——在途只显评审卡、计划卡隐藏
            override fun hasPendingPlanReview(callId: String): Boolean =
                vm.pendingInteractions.value.values.any {
                    it.kind == "user-questions/request" &&
                        cloud.chii.dshmobile.store.planReviewCallIdOf(it.payload) == callId
                }
        }
    }
    CompositionLocalProvider(LocalChatNodeHost provides host) {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxWidth().nestedScroll(readerScroll),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = DshLayout.CONTENT_HORIZONTAL, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "older", contentType = "older") {
                OlderRow(
                    available = olderAvailable,
                    state = olderState,
                    onLoad = { vm.loadOlder() },
                )
            }
            // 节点驱动分派：key 直接做 LazyColumn key，渲染全部委托 registry（视觉零回归：
            // 各 kind 注册的 renderer 与旧 when 分支体调用同一 composable、同一参数）
            items(nodes, key = { it.key }, contentType = { it.kind }) { node ->
                ChatNodeRenderers.registry.get(node.kind).Render(node)
            }
            item(key = "tail", contentType = "tail") {
                // 0.9.5：流式内容留在列表尾槽；「深度求索中」已上移至 ComposerZone
                // 上方固定槽位（与消息流解耦、不随内容滚动），此处不再挂载
                StreamingTail(
                    tailFlow = tailFlow,
                    // 末尾若已是运行中的过程组，它的组头就是那一行实时活动语
                    showLiveRail = !(nodes.lastOrNull()?.let { n ->
                        n.kind == cloud.chii.dshmobile.model.NodeKeys.PROCESS_GROUP &&
                            (n.payload as? cloud.chii.dshmobile.model.ChatItem.ProcessGroup)?.closed == false
                    } ?: false),
                )
            }
        }
    }
}

/**
 * 「加载更早」行（S2 §8.3）：olderAvailable && state∈{Idle,Done} → 按钮；Loading → 进度；
 * Exhausted → 「没有更早了」；其余（无更早历史）不显示。
 */
@Composable
private fun OlderRow(available: Boolean, state: OlderState, onLoad: () -> Unit) {
    val c = DshTheme.colors
    // 真机反馈：不要「加载更早」按钮——滚到顶自动加载（见 MessageList 的 canScrollBackward 观察器）。
    // 这一行只保留两件事：加载中转圈、彻底没有更早时一行灰字。
    when {
        state == OlderState.Loading -> Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = c.accent)
            Spacer(Modifier.width(8.dp))
            Text("加载更早…", style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
        }
        state == OlderState.Exhausted -> Text(
            text = "没有更早了",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        // 自动加载态：Idle/Done 且还有更早 → 什么都不显示（滚动到底部边缘即触发）
        else -> Unit
    }
}

/**
 * 流式草稿（唯一高频重组点）。审查条目2：排空改为循环——
 * LaunchedEffect(t) 只跑一次会在积压较大时冻结在中间长度（旧实现单帧只步进一步）；
 * 现在只要还有积压就持续步进并 withFrameNanos 等下一帧（该组合的 frame clock 下合法），
 * 直到无积压退出；提交（tail → 正式消息项）时已排满整段，不再出现长度跳变。
 * 自适应节奏（§5.5）：显示层每帧最多前进 64 字符（步长 max(4, backlog/8)），
 * 积压 >2000 直接跳到最新；末尾呼吸光标。
 * B1：顶部 LiveProcessRail 活动状态行（对标原生 process group header，150ms 防闪烁+shimmer）。
 * 反馈修复卡 3/B：运行中的工具不再平铺 ToolRow——运行组统一由 LiveProcessRail 表达
 * （「活动标题 · 实时 detail」，简洁档 detail 关闭，原生 liveProcessDetail 口径），
 * tail 的 tool 块只作为活动行数据源，不落可见行。
 */
@Composable
private fun StreamingTail(tailFlow: StateFlow<TailState?>, showLiveRail: Boolean = true) {
    val tail by tailFlow.collectAsStateWithLifecycle()
    val t = tail ?: return
    val c = DshTheme.colors
    // 展示策略：collapsed 档（简洁/标准）推理段属组成员，流式期间不逐字外露。
    val policy = cloud.chii.dshmobile.store.presentationPolicyOf(
        cloud.chii.dshmobile.store.UiPrefs.stepDetail.collectAsStateWithLifecycle().value,
    )

    // 排空状态：每块的已显示长度 + 快照状态计数（驱动重组）；跨 effect 重启保留
    val shown = remember { mutableMapOf<Int, Int>() }
    var drainTick by remember { mutableStateOf(0) }

    LaunchedEffect(t) {
        while (isActive) {
            var dirty = false
            t.blocks.forEachIndexed { i, b ->
                val target = blockShownTarget(b)
                val cur = shown[i] ?: 0
                if (target > cur) {
                    val backlog = target - cur
                    val step = if (backlog > 2000) target else minOf(64, maxOf(4, backlog / 8))
                    shown[i] = cur + step
                    dirty = true
                }
            }
            if (!dirty) break // 审查条目2：无积压 → 退出循环
            drainTick++
            withFrameNanos { } // 审查条目2：帧闸节流，逐帧步进排空
        }
    }

    Column(Modifier.fillMaxWidth()) {
        drainTick // 建立状态依赖
        // B1：活动状态行（流式尾部之前，对标原生 process group header；运行中工具
        // 的「活动标题 · detail」即本行，简洁档 detail 关闭）
        // 运行中的过程组（投影层合成，闭包未结束）本身已经有一行组头实时活动语——
        // 原生只有这一个「正在xxx」行（ChatGroupSeat.tsx:116-128），这里不能再来一条。
        if (showLiveRail) LiveProcessRail(tail = t)
        t.blocks.forEachIndexed { i, b ->
            val isLast = i == t.blocks.lastIndex
            when (b) {
                is cloud.chii.dshmobile.model.ContentBlock.Reasoning ->
                    // 原生：推理段是过程组成员，组体在 collapsed 档（简洁/标准）收起——
                    // 运行中屏上只剩组头一行活动语（ChatGroupSeat.tsx:148-151 grouped +
                    // body 收起）。detailed（history，开放回合平铺）/ verbose（none）才逐字流出。
                    if (policy.stepGrouping != StepGrouping.Collapsed) {
                        cloud.chii.dshmobile.ui.components.ReasoningDisclosure(
                            text = b.text.take(shown[i] ?: 0),
                            streaming = isLast,
                            modifier = Modifier.padding(top = if (i == 0) 8.dp else 6.dp),
                        )
                    }
                is cloud.chii.dshmobile.model.ContentBlock.Text -> Row {
                    Column(Modifier.weight(1f)) {
                        cloud.chii.dshmobile.ui.components.MarkdownText(
                            text = b.text.take(shown[i] ?: 0),
                            modifier = Modifier.padding(top = if (i == 0) 8.dp else 6.dp),
                        )
                    }
                    if (isLast) BreathingCursor(color = c.labelPrimary)
                }
                // 反馈修复卡 3/B：tool 块不再渲染平铺 ToolRow（运行组统一由上方
                // LiveProcessRail 表达；工具行成员关系按回合归属，回合结束折进
                // ProcessGroup，展开才可见）
                is cloud.chii.dshmobile.model.ContentBlock.ToolCall -> Unit
            }
        }
    }
}

// 「深度求索中」运行计时行与 formatElapsed 已外迁 ui/DeepDivingStatus.kt（反馈修复卡 A：
// 独立计时组件，与消息渲染解耦；同包引用零改动）。

/** 流式块的目标显示长度：文本/思考按字符数；工具行不参与排空（Int.MAX_VALUE 直接放满）。 */
private fun blockShownTarget(b: cloud.chii.dshmobile.model.ContentBlock): Int = when (b) {
    is cloud.chii.dshmobile.model.ContentBlock.Text -> b.text.length
    is cloud.chii.dshmobile.model.ContentBlock.Reasoning -> b.text.length
    else -> Int.MAX_VALUE
}

/** 呼吸光标（1.2s 循环 alpha；不依赖 animation-core 扩展，协程循环即可）。 */
@Composable
private fun BreathingCursor(color: androidx.compose.ui.graphics.Color) {
    var alpha by remember { mutableStateOf(1f) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(600)
            alpha = 0.15f
            kotlinx.coroutines.delay(600)
            alpha = 1f
        }
    }
    Text("▍", color = color.copy(alpha = alpha), style = MaterialTheme.typography.bodyLarge)
}

// ---- 用量明细（本轮用量面板；触发点 = composer 下方 dock 的用量 pill + GLM 额度收进此处） ----

@Composable
private fun UsageDetailDialog(
    usage: Usage?,
    contextUsed: Long?,
    contextWindow: Long?,
    selection: ModelSel?,
    glm: cloud.chii.dshmobile.feature.glm.GlmQuotaView? = null, // A4：GLM 额度收进用量 dialog（非 null 展示）
    glmLoading: Boolean = false,
    onRefreshGlm: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            // A4：GLM 额度读取失败时提供重试入口（glmDialogFailed 判定）
            if (glm != null && glmDialogFailed(glm, glmLoading)) {
                TextButton(onClick = onRefreshGlm) { Text("重新读取", color = c.accent) }
            }
        },
        title = { Text("用量明细", color = c.labelPrimary) },
        containerColor = c.bgLayer,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val hit = usage?.cacheHitPercent
                DetailRow("缓存命中率", hit?.let { "%.1f%%".format(Locale.US, it) } ?: "—")
                DetailRow("未缓存输入", usage?.let { formatTokens(it.uncachedInput) } ?: "—")
                DetailRow("缓存读取", usage?.let { formatTokens(it.cacheRead) } ?: "—")
                DetailRow("缓存写入", usage?.let { formatTokens(it.cacheWrite) } ?: "—")
                DetailRow("累计 prompt", usage?.let { formatTokens(it.promptTokens) } ?: "—")
                DetailRow("累计输出", usage?.let { formatTokens(it.output) } ?: "—")
                DetailRow("累计总计", usage?.let { formatTokens(it.totalTokens) } ?: "—")
                HorizontalDivider(color = c.border)
                val ratio = contextUsed?.let { u -> contextWindow?.takeIf { it > 0 }?.let { u.toDouble() / it } }
                DetailRow(
                    "上下文占用",
                    if (contextUsed != null) {
                        "${formatTokens(contextUsed)}" + (contextWindow?.let { " / ${formatTokens(it)}" } ?: "") +
                            (ratio?.let { "（%.0f%%）".format(Locale.US, it * 100) } ?: "")
                    } else "—",
                )
                if (ratio != null) {
                    LinearProgressIndicator(
                        progress = { ratio.toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = if (ratio > 0.85) c.error else c.accent,
                        trackColor = c.border,
                    )
                }
                DetailRow("上下文窗口", contextWindow?.let { formatTokens(it) } ?: "—")
                HorizontalDivider(color = c.border)
                DetailRow("当前模型", selection?.let { s -> s.model + (s.effort?.let { " · $it" } ?: "") } ?: "—")
                selection?.provider?.takeIf { it.isNotBlank() }?.let { DetailRow("提供商", it) }
                // A4：GLM 额度明细收进用量 dialog（§6 ④；实验开关开启时 glm 非 null）
                if (glm != null) {
                    HorizontalDivider(color = c.border)
                    GlmDialogRows(glm = glm, glmLoading = glmLoading, onRetry = onRefreshGlm)
                }
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    val c = DshTheme.colors
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
    }
}

