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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.PendingImage
import cloud.chii.dshmobile.Screen
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.ConnState
import cloud.chii.dshmobile.domain.InteractionCenter
import cloud.chii.dshmobile.domain.ModelSel
import cloud.chii.dshmobile.domain.OlderState
import cloud.chii.dshmobile.domain.TailState
import cloud.chii.dshmobile.domain.UsageView
import cloud.chii.dshmobile.domain.parseApprovalView
import cloud.chii.dshmobile.domain.parseQuestionsView
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.SendState
import cloud.chii.dshmobile.model.Usage
import cloud.chii.dshmobile.ui.components.AssistantBlock
import cloud.chii.dshmobile.ui.components.CommandRowView
import cloud.chii.dshmobile.ui.components.ComposerCard
import cloud.chii.dshmobile.ui.components.CompactionMarkerRow
import cloud.chii.dshmobile.ui.components.ContextMeter
import cloud.chii.dshmobile.ui.components.LiveProcessRail
import cloud.chii.dshmobile.ui.components.ProcessGroupRow
import cloud.chii.dshmobile.ui.components.StatsDock
import cloud.chii.dshmobile.ui.components.ToolResultRow
import cloud.chii.dshmobile.ui.components.TriggerLine
import cloud.chii.dshmobile.ui.components.UserBubble
import cloud.chii.dshmobile.ui.components.formatTokens
import kotlinx.collections.immutable.PersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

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
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var showUsageDetail by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }

    // ---- S3.6 附件：待发送图片（选中即读为 base64 暂存，发送受理后清空）----
    val context = LocalContext.current
    // 审查条目9：当前会话 id 作为草稿/附件的状态 key，切会话（抽屉换会话）不串扰、自动清空
    val sessionId = (vm.screen.collectAsStateWithLifecycle().value as? Screen.Chat)?.sessionId
    val pendingImages = remember(sessionId) { mutableStateListOf<PendingImage>() }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) readPickedImage(context, uri, pendingImages, scope) { msg -> vm.chatNotice.value = msg }
    }

    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it.userMessage); vm.chatError.value = null }
    }
    LaunchedEffect(notice) {
        notice?.let { snackbar.showSnackbar(it); vm.chatNotice.value = null }
    }
    LaunchedEffect(showModelSheet) { if (showModelSheet) vm.loadCatalog() }

    // 跟随策略：用户在底部附近才自动跟随
    val nearBottom by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            last == null || last.index >= listState.layoutInfo.totalItemsCount - 2
        }
    }
    val following = remember { mutableStateOf(true) }
    LaunchedEffect(nearBottom) { following.value = nearBottom }

    // BackHandler（结构重构）：抽屉开 → 关抽屉；子智能体只读视图的返回由 MainActivity 处理；
    // 其余走系统默认（退出应用）—— 不再有"返回列表"行为（全屏列表页已删除）
    androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            // 半屏抽屉：屏宽 50%，宽屏封顶 420dp；审查修复 Minor14：小屏下限 320dp
            // （360dp 屏 50%=180dp 会把搜索框/徽标挤爆，Material MinimumDrawerWidth=240dp）
            BoxWithConstraints {
                val half = maxWidth * 0.5f
                val drawerWidth = when {
                    half > 420.dp -> 420.dp
                    half < 320.dp -> 320.dp
                    else -> half
                }
                ModalDrawerSheet(
                    modifier = Modifier.width(drawerWidth),
                    drawerContainerColor = c.bgLayer,
                ) {
                    SessionDrawer(
                        vm = vm,
                        onOpenSession = { sid ->
                            scope.launch { drawerState.close() }
                            vm.openChat(sid)
                        },
                        onNewSession = {
                            scope.launch { drawerState.close() }
                            vm.newChat()
                        },
                    )
                }
            }
        },
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = c.bgBase,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Column {
                    if (conn == ConnState.Reconnecting || conn == ConnState.Offline) {
                        ConnStrip(conn)
                    }
                    // C1 集成（已接线）：顶栏子智能体 chip + 点击开目录弹层；
                    // 顶栏左侧 menu 开半屏抽屉（列表入口唯一）
                    ChatTopBar(
                        title = chatMeta.title,
                        subagentChip = subagentChip,
                        onOpenSubagents = { vm.openSubagentSheet() },
                        onOpenDrawer = { scope.launch { drawerState.open() } },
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
                        following = following.value,
                        modifier = Modifier.weight(1f),
                    )
                    ComposerZone(
                        vm = vm,
                        sessionKey = sessionId,
                        pendingImages = pendingImages,
                        onPickImage = {
                            pickImage.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onModelClick = { showModelSheet = true },
                        onUsageDetails = { showUsageDetail = true },
                    )
                }
                // 「↓ 新消息」胶囊（§5.4）
                AnimatedVisibility(
                    visible = !following.value,
                    enter = scaleIn(initialScale = 0.8f) + fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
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
                            Icon(Icons.Default.KeyboardArrowDown, null, tint = c.labelSecondary, modifier = Modifier.size(14.dp))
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
        UsageDetailDialog(
            usage = usage.usage,
            contextUsed = usage.used,
            contextWindow = usage.window,
            selection = vm.chatMeta.collectAsStateWithLifecycle().value.selection,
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

    // C1 集成：子智能体目录弹层（session/projections）；点条目进只读视图（Screen.Subagent）
    SubagentSheet(
        sheet = subagentSheetUi,
        onOpen = { childId ->
            val sid = (vm.screen.value as? Screen.Chat)?.sessionId ?: return@SubagentSheet
            vm.openSubagentView(sid, childId)
        },
        onDismiss = { vm.closeSubagentSheet() },
    )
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
 * composer 区（S2/S3.5/S3.6 接线，自上而下）：
 * 排队条（§8.2）→ 审批卡（§14.1）→ 追问卡（§14.2，与审批卡互斥、一次一张）→
 * 附件 rail（§14.4）→ StatsDock（fix-dock 契约，composer 停靠区；点按开本轮用量明细）→
 * [+ 按钮 | ComposerCard]。
 */
@Composable
private fun ComposerZone(
    vm: AppViewModel,
    sessionKey: String?, // 审查条目9：会话 key 透传给 ComposerBar
    pendingImages: MutableList<PendingImage>,
    onPickImage: () -> Unit,
    onModelClick: () -> Unit,
    onUsageDetails: () -> Unit,
) {
    val queued by vm.queuedCount.collectAsStateWithLifecycle()
    val pendingMap by InteractionCenter.pending.collectAsStateWithLifecycle()
    val busyIds by vm.interactionBusy.collectAsStateWithLifecycle()
    val usage by vm.chatUsage.collectAsStateWithLifecycle()
    val stats by vm.chatStats.collectAsStateWithLifecycle()
    val glm by vm.glmQuota.collectAsStateWithLifecycle()
    val glmLoading by vm.glmLoading.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxWidth()) {
        // §8.2 排队条：rpc 已确认但 follow 未确认的细条提示（不用 dock 卡片）
        if (queued > 0) QueuedBar(queued)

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
            val question = pendingMap.values.firstOrNull { it.kind == "user-questions/request" }
            if (question != null) {
                parseQuestionsView(question.payload)?.let { qv ->
                    QuestionCard(
                        questions = qv.questions,
                        busy = question.eventId in busyIds,
                        onSubmit = { json -> vm.answerQuestions(question.eventId, json) },
                        onCancel = { vm.cancelQuestions(question.eventId) },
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

        // 审查修复 D4（接线缺口）：ContextMeter 上下文圆环——对标原生 composer 区
        // ContextMeter，与 StatsDock 同排；breakdown 投影拿不到传 null（面板降级）
        ContextMeter(
            contextUsed = usage.used,
            contextWindow = usage.window,
            breakdown = null,
            modifier = Modifier.padding(start = 4.dp),
        )

        // StatsDock（fix-dock 契约）：composer 停靠区，对标原生 dock 位置 ——
        // 顶栏不再放 UsageBar（只剩标题）；点 dock 空白处弹本轮用量明细（UsageDetailDialog），
        // dock 内部控件（如 GLM 刷新按钮）自带点击消费，不受外层 clickable 影响
        StatsDock(
            usage = usage.usage,
            contextUsed = usage.used,
            contextWindow = usage.window,
            stats = stats,
            // ContextBreakdownView：会话内投影拿不到，按契约传 null（面板隐藏三段行列表）
            breakdown = null,
            glm = glm,
            glmLoading = glmLoading,
            onRefreshGlm = { vm.refreshGlm() },
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "用量明细") { onUsageDetails() },
        )

        Row(
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            // §14.4：「+」48dp 热区 → Photo Picker 选 1 张图
            AttachButton(onClick = onPickImage)
            ComposerBar(
                vm = vm,
                draftKey = sessionKey, // 审查条目9：草稿以会话为 key，切会话清空/互不串扰
                images = pendingImages.toList(),
                onImagesSent = { pendingImages.clear() }, // 发送受理后清 rail（S3.6）
                onModelClick = onModelClick,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 排队条（§8.2）：N 条消息已入队等待执行。 */
@Composable
private fun QueuedBar(count: Int) {
    val c = DshTheme.colors
    Surface(color = c.accent.copy(alpha = 0.08f), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$count 条消息排队中",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}

/** 「+」附件按钮（§6.2 触控：视觉 20dp 图标，48dp 热区）。 */
@Composable
private fun AttachButton(onClick: () -> Unit) {
    val c = DshTheme.colors
    Box(
        Modifier
            .size(48.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "添加图片" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = c.labelSecondary, modifier = Modifier.size(20.dp))
    }
}

/** Composer（叶子）：只有 running/model 变化时才重组。 */
@Composable
private fun ComposerBar(
    vm: AppViewModel,
    draftKey: String?,
    images: List<PendingImage>,
    onImagesSent: () -> Unit,
    onModelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val meta by vm.chatMeta.collectAsStateWithLifecycle()
    // 审查条目9：输入草稿以会话为 key remember——换会话重置为新草稿，返回时互不串扰
    val input = remember(draftKey) { mutableStateOf("") }
    ComposerCard(
        value = input.value,
        onValueChange = { input.value = it },
        running = meta.running,
        onSend = {
            val text = input.value.trim()
            if (text.isNotEmpty()) {
                vm.send(text, images) // S3.6：图片内联随文本发送（PLAN-05）
                input.value = ""
                onImagesSent()
            }
        },
        onStop = { vm.cancel() },
        modelLabel = meta.model ?: "…",
        onModelClick = onModelClick,
        modifier = modifier.fillMaxWidth(),
    )
}

/** 顶部连接状态条（§8.1：inline，不弹窗）。 */
@Composable
private fun ConnStrip(conn: ConnState) {
    val c = DshTheme.colors
    Surface(
        color = (if (conn == ConnState.Reconnecting) c.accent else c.error).copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = if (conn == ConnState.Reconnecting) "连接中断，正在重连…" else "已断开，请检查网络",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelPrimary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

/**
 * 顶栏（结构重构）：menu（开半屏抽屉，替代原返回键语义）+ 标题 + 子智能体 chip。
 * 对标原生：顶栏只剩标题 —— UsageBar 已移除，用量胶囊停靠在 composer 上方 StatsDock；
 * 返回键语义 = 打开抽屉（移动端"返回=列表"）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    title: String?,
    subagentChip: cloud.chii.dshmobile.domain.SubagentChipState? = null,
    onOpenSubagents: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
) {
    val c = DshTheme.colors
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onOpenDrawer) {
                Icon(Icons.Default.Menu, contentDescription = "打开会话列表", tint = c.labelPrimary)
            }
        },
        title = {
            Text(
                text = title?.ifBlank { null } ?: "会话",
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            // C1：子智能体 chip（对标原生 header actions 的 "{count} subagent"）：
            // 显示「N 个子智能体」，运行中>0 加运行点；无子会话不渲染。
            if (subagentChip != null) {
                val interaction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(DshRadius.pill))
                        .background(c.bgLayer)
                        .clickable(interactionSource = interaction, indication = null, onClick = onOpenSubagents)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (subagentChip.running > 0) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(c.done))
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = "${subagentChip.total} 个子智能体",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (subagentChip.running > 0) c.brand else c.labelSecondary,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bgBase),
    )
}

/** 消息流：只有本组件 collect items；tail 独立叶子组件；顶部为「加载更早」行（§8.3）。 */
@Composable
private fun MessageList(
    vm: AppViewModel,
    itemsFlow: StateFlow<PersistentList<ChatItem>>,
    tailFlow: StateFlow<TailState?>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    sessionKey: String?, // 审查条目10：会话标识，用于重置「已定位」标记
    following: Boolean,
    modifier: Modifier = Modifier,
) {
    val items by itemsFlow.collectAsStateWithLifecycle()
    val olderState by vm.olderState.collectAsStateWithLifecycle()
    val olderAvailable by vm.olderAvailable.collectAsStateWithLifecycle()
    // 审查条目1：尾部锚点加入 tail 增长信号（块数 + 末块长度组合 key）——
    // 只用 lastOrNull()?.key 会在流式增长（同一 Assistant 项追加内容）时漏跟随；
    // 加载更早是头插，不改变尾部锚点，避免把用户拽回底部
    val tail by tailFlow.collectAsStateWithLifecycle()
    val tailAnchor = items.lastOrNull()?.key
    val tailGrowth = tail?.let { t ->
        val last = t.blocks.lastOrNull()
        t.blocks.size to when (last) {
            is cloud.chii.dshmobile.model.ContentBlock.Text -> last.text.length
            is cloud.chii.dshmobile.model.ContentBlock.Reasoning -> last.text.length
            else -> 1
        }
    }
    // 审查条目10：首次进入会话 scrollToItem 直接定位（无动画），后续跟随保持 animateScrollToItem
    var anchored by remember(sessionKey) { mutableStateOf(false) }
    // 列表结构 = older 行 + items + tail 行 → 尾部索引为 items.size + 1
    LaunchedEffect(tailAnchor, tailGrowth, following) {
        if (following && items.isNotEmpty()) {
            val index = items.size + 1
            if (!anchored) {
                listState.scrollToItem(index) // 首次定位：不动画，避免长列表滚动动画穿屏
                anchored = true
            } else {
                listState.animateScrollToItem(index)
            }
        }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "older", contentType = "older") {
            OlderRow(
                available = olderAvailable,
                state = olderState,
                onLoad = { vm.loadOlder() },
            )
        }
        items(items, key = { it.key }, contentType = { it::class.simpleName }) { item ->
            when (item) {
                is ChatItem.User -> UserItem(item, onRetryById = { id -> vm.retryById(id) }) // 审查条目11：opt 项按 id 重试（key 去掉 opt- 前缀）
                is ChatItem.Assistant -> AssistantBlock(blocks = item.blocks, streaming = item.streaming)
                is ChatItem.ToolResult -> ToolResultRow(item = item)
                is ChatItem.AttachmentImage -> AttachmentImageView(item = item, vm = vm) // S3.6
                // ---- B1-B5 新折叠面（对标原生 process group / command / compaction / trigger）----
                is ChatItem.ProcessGroup -> ProcessGroupRow(item)
                is ChatItem.CommandRow -> CommandRowView(item)
                is ChatItem.CompactionMarker -> CompactionMarkerRow(item)
                is ChatItem.TriggerRow -> TriggerLine(item)
                is ChatItem.System -> Text(
                    text = item.text,
                    style = MaterialTheme.typography.labelSmall,
                    color = DshTheme.colors.labelTertiary,
                )
            }
        }
        item(key = "tail", contentType = "tail") {
            StreamingTail(tailFlow)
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
        available && (state == OlderState.Idle || state == OlderState.Done) -> TextButton(
            onClick = onLoad,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("加载更早", style = MaterialTheme.typography.labelMedium, color = c.accent)
        }
    }
}

/**
 * 用户项（S2 §8.2 接线）：opt- 乐观项在气泡下方加状态行——
 * Sending→「发送中…」、Sent→「排队中…」、Failed→ 红色「未送达 · 点按重试」（整项可点重试）。
 * 审查条目11：重试按 id（key 去掉 "opt-" 前缀）而非文本，避免同文本多条乐观项错位。
 */
@Composable
private fun UserItem(item: ChatItem.User, onRetryById: (String) -> Unit) {
    val c = DshTheme.colors
    val failed = item.sendState == SendState.Failed
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = failed) { onRetryById(item.key.removePrefix("opt-")) },
        horizontalAlignment = Alignment.End,
    ) {
        UserBubble(text = item.text, modifier = Modifier.widthIn(max = 320.dp))
        when (item.sendState) {
            SendState.Sending -> StatusLine("发送中…", c.labelTertiary)
            SendState.Sent -> StatusLine("排队中…", c.labelTertiary)
            SendState.Failed -> StatusLine("未送达 · 点按重试", c.error)
            null -> { /* 正式消息：无状态行 */ }
        }
    }
}

@Composable
private fun StatusLine(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier.padding(top = 2.dp, end = 4.dp),
    )
}

/**
 * 图片内存缓存（S3.6 §14.4）：上限 32 张，超限按插入序淘汰最旧。
 * key = attachmentId。
 */
object LruImages {
    private const val CAP = 32
    private val map = LinkedHashMap<String, Bitmap>()

    fun get(attachmentId: String): Bitmap? = synchronized(map) { map[attachmentId] }

    fun put(attachmentId: String, bitmap: Bitmap) = synchronized(map) {
        map[attachmentId] = bitmap
        while (map.size > CAP) {
            val it = map.entries.iterator()
            if (!it.hasNext()) break
            it.next()
            it.remove()
        }
        Unit
    }
}

/**
 * 接收端图片（S3.6 §14.4）：首次进入组合经 vm.readAttachmentBitmap（rpc "session/attachment"）
 * 取 base64 → BitmapFactory → Image；命中 LruImages 直接显示。加载中按 W:H 比例占位，失败显示文案。
 */
@Composable
private fun AttachmentImageView(item: ChatItem.AttachmentImage, vm: AppViewModel) {
    val c = DshTheme.colors
    var bitmap by remember(item.attachmentId) { mutableStateOf<Bitmap?>(LruImages.get(item.attachmentId)) }
    var failed by remember(item.attachmentId) { mutableStateOf(false) }
    LaunchedEffect(item.attachmentId) {
        if (bitmap == null) {
            val bmp = vm.readAttachmentBitmap(item)
            if (bmp != null) {
                LruImages.put(item.attachmentId, bmp)
                bitmap = bmp
            } else {
                failed = true
            }
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "图片",
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DshRadius.card)),
        )
    } else {
        // 加载中：按 W:H 比例的占位框；失败：错误文案
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(item.width.toFloat() / item.height.toFloat())
                .clip(RoundedCornerShape(DshRadius.card))
                .background(c.codeBlockBg),
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Text("图片加载失败", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            } else {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
            }
        }
    }
}

/**
 * 流式草稿（唯一高频重组点）。审查条目2：排空改为循环——
 * LaunchedEffect(t) 只跑一次会在积压较大时冻结在中间长度（旧实现单帧只步进一步）；
 * 现在只要还有积压就持续步进并 withFrameNanos 等下一帧（该组合的 frame clock 下合法），
 * 直到无积压退出；提交（tail → 正式消息项）时已排满整段，不再出现长度跳变。
 * 自适应节奏（§5.5）：显示层每帧最多前进 64 字符（步长 max(4, backlog/8)），
 * 积压 >2000 直接跳到最新；末尾呼吸光标。
 * B1/B2：顶部 LiveProcessRail 活动状态行（对标原生 process group header，150ms 防闪烁+shimmer）；
 * B6：底部「深度求索中 · Xs」运行计时（对标 chat.deepDiving，每秒跳动用本地 tick，不动帧管线）。
 */
@Composable
private fun StreamingTail(tailFlow: StateFlow<TailState?>) {
    val tail by tailFlow.collectAsStateWithLifecycle()
    val t = tail ?: return
    val c = DshTheme.colors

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

    // B6 运行计时：turn/start 起算，运行超 1s 追加「 · Xs」（本地 tick 每秒跳动，不动帧管线）
    var elapsedSeconds by remember { mutableStateOf(0L) }
    LaunchedEffect(t.runningSinceMs) {
        val since = t.runningSinceMs
        if (since == null) return@LaunchedEffect
        while (isActive) {
            kotlinx.coroutines.delay(1000)
            elapsedSeconds = (System.currentTimeMillis() - since) / 1000
        }
    }

    Column(Modifier.fillMaxWidth()) {
        drainTick // 建立状态依赖
        // B1：活动状态行（流式尾部之前，对标原生 process group header）
        LiveProcessRail(tail = t)
        t.blocks.forEachIndexed { i, b ->
            val isLast = i == t.blocks.lastIndex
            when (b) {
                is cloud.chii.dshmobile.model.ContentBlock.Reasoning ->
                    cloud.chii.dshmobile.ui.components.ReasoningDisclosure(
                        text = b.text.take(shown[i] ?: 0),
                        streaming = isLast,
                        modifier = Modifier.padding(top = if (i == 0) 8.dp else 6.dp),
                    )
                is cloud.chii.dshmobile.model.ContentBlock.Text -> Row {
                    Column(Modifier.weight(1f)) {
                        cloud.chii.dshmobile.ui.components.MarkdownText(
                            text = b.text.take(shown[i] ?: 0),
                            modifier = Modifier.padding(top = if (i == 0) 8.dp else 6.dp),
                        )
                    }
                    if (isLast) BreathingCursor(color = c.labelPrimary)
                }
                is cloud.chii.dshmobile.model.ContentBlock.ToolCall ->
                    cloud.chii.dshmobile.ui.components.ToolRow(
                        name = b.name,
                        summary = b.arguments,
                        status = cloud.chii.dshmobile.model.ToolStatus.Running,
                        modifier = Modifier.padding(top = if (i == 0) 8.dp else 6.dp),
                    )
            }
        }
        // B6：「深度求索中」+ 运行超 1s 追加「 · Xs」（elapsedSeconds 驱动每秒重组）
        if (t.runningSinceMs != null) {
            Text(
                text = "深度求索中" + if (elapsedSeconds >= 1) " · ${elapsedSeconds}s" else "",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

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

// ---- 用量明细（本轮用量面板；触发点 = composer 停靠区 StatsDock 点按） ----

@Composable
private fun UsageDetailDialog(
    usage: Usage?,
    contextUsed: Long?,
    contextWindow: Long?,
    selection: ModelSel?,
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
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
