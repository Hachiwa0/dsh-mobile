package cloud.chii.dshmobile.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import cloud.chii.dshmobile.ui.icons.DshIcons
import androidx.compose.ui.res.painterResource

// ============================================================================
// 纯数据层（无 Compose 依赖，可被 JUnit 直接断言）
// ============================================================================

/**
 * 从 approval/request 载荷提取「命令/参数详情」键值对（任务 3.6）。
 * 线格式事实（dsh-user-approval/src/types.ts:104-113 ApprovalRequestEvent）：载荷只有
 * {toolName, callId?, reason?, displayReason?}——原生 Web 端的详情区是通过 callId 关联
 * 已流式到达的工具行（conversation.approval.detail 子槽），不重复携带参数。安卓的
 * follow 消息流里按 callId 反查工具参数属于 ChatStore 职责（本任务禁改），因此这里
 * 退而求其次：把载荷自身的顶层标量字段按通用 JSON 键值渲染（displayReason 取 en 文本），
 * 与原生「工具自有详情不可用时只显示标题」的信息量对齐。
 * 防御式：JsonNull / 空串 / 嵌套对象一律跳过，绝不抛异常。
 */
internal fun parseApprovalDetail(payload: JsonObject?): List<Pair<String, String>> {
    if (payload == null) return emptyList()
    val rows = mutableListOf<Pair<String, String>>()
    for ((key, v) in payload) {
        val value = when (v) {
            is JsonPrimitive -> if (v is JsonNull) null else v.content
            // displayReason:{en,…} 这类单层对象：取 en 优先，否则第一个字段
            is JsonObject -> v.str("en") ?: v.entries.firstOrNull()?.value?.let {
                (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content
            }
            else -> null
        } ?: continue
        if (value.isBlank()) continue
        rows += key to value
    }
    return rows
}

/**
 * 风险警告判定（任务 3.6，本地启发式）。
 * 线格式事实（已核实，2026-12-06）：approval/request 载荷【没有】danger/destructive 字段——
 * 原生卡片的 warning 是调用方自愿传入的 props（ApprovalCardInput.warning，
 * contract/slots.ts:223），而唯一的调用方 ApprovalPanel.tsx 也不传它；红色警告样式只用于
 * 拒绝按钮 hover。因此无法按"原生判定字段"实现，这里按工具名做保守启发式：
 * 涉及 shell 执行或文件写入/改写的工具一律提示（宁可多警告，不可漏警告）。
 */
internal fun approvalNeedsRiskWarning(toolName: String): Boolean {
    val n = toolName.lowercase()
    return n.contains("bash") || n.contains("terminal") || n.contains("shell") ||
        n.contains("write") || n.contains("edit") || n.contains("patch") ||
        n.contains("remove") || n.contains("delete") || n.contains("exec")
}

/**
 * subject 工具图标映射（任务 3.6；对照 docs/plans/native-ui-spec-20261206.md §3
 * 图标对照表 + 原生 subject.icon 语义，取语义最近的 Material outlined 图标）。
 * 原生 subject.icon 是调用方提供的图片 URL（ApprovalCard.tsx:68-71），安卓无此输入，
 * 改为按 toolName 语义映射，未知工具回退 Extension（"插件工具"）。
 */
internal fun approvalToolIcon(toolName: String): Int {
    val n = toolName.lowercase()
    return when {
        n.contains("bash") || n.contains("terminal") || n.contains("shell") || n.contains("exec") -> DshIcons.Terminal
        n.contains("write") || n.contains("edit") || n.contains("patch") -> DshIcons.Edit
        n.contains("read") -> DshIcons.Doc
        n.contains("grep") || n.contains("search") || n.contains("glob") || n.contains("find") -> DshIcons.Search
        n.contains("web") || n.contains("fetch") || n.contains("http") -> DshIcons.Globe
        n.contains("todo") || n.contains("task") -> DshIcons.Checklist
        n.contains("question") || n.contains("ask") -> DshIcons.Help
        else -> DshIcons.Plugin
    }
}

// ============================================================================
// UI 层
// ============================================================================

/**
 * 审批卡（任务 3.6 升级）：composer 上方条件渲染，但本体改为【全屏 bottom sheet】
 * （方案 §5 行 298："手机端用全屏 sheet 而非行内卡"）。
 *
 * 结构（对照原生 dsh-client-ui-approval/src/client/ApprovalCard.tsx:53-92）：
 *  - 状态条：StateDot + 「等待审批」+ 工具名（:60 + :72-74 headline）；
 *  - subject 图标 + 工具名（:68-71；安卓按 toolName 语义映射 Material 图标）；
 *  - reason/displayReason 文本（:76 description；由 ChatScreen 的 parseApprovalView 给出）；
 *  - 命令/参数详情键值（:77 detail；安卓从载荷自身提取，见 parseApprovalDetail 注释）；
 *  - 风险警告条（红色，本地启发式，见 approvalNeedsRiskWarning 注释）；
 *  - 动作行：拒绝 / 允许一次（:79-89）。
 *
 * 【三动词口径（重要）】任务要求"拒绝/允许一次/始终允许"，但线格式实证【没有】始终允许：
 *  - ApprovalOutcome 封闭联合 = allowed-once | rejected | cancelled | unavailable
 *    （dsh-user-approval/src/types.ts:34），无 "always" 类 outcome；
 *  - 会话级 approval/policy 事件只有 'ask'|'never'（dsh-user-approval/src/index.ts:68），
 *    且仅经 session 日志设置，不暴露给 $events 应答通道；
 *  - 原生共享卡虽有可选 onAlways（ApprovalCard.tsx:86），但唯一调用方 ApprovalPanel.tsx
 *    只接 onAllow/onReject 两动词；ACP 桥也明确"只提供一次性选择、绝不推断持久授权"
 *    （dsh-acp/src/index.ts:158-171）。
 *  若安卓硬造第三 outcome 发上去，服务端会把未知值归一化为 fail-closed 的 'unavailable'
 *  （dsh-user-approval/src/index.ts:314）——静默拒绝，等于欺骗用户。故保持原生实际接线的
 *  两动词；"始终允许"待原生暴露真实通道后再补（登记 COVERAGE 不做 + 理由）。
 *
 * 快捷键（任务 3.6 / 原生 ApprovalCard.tsx:40-52 + index.ts:81-89 固定快捷键）：
 *  Enter = 允许一次、Esc = 拒绝；onPreviewKeyEvent 在按键下发到子控件前拦截。
 *  防冲突：过滤带修饰键与长按重复（原生 :46,:50 同口径）；IME 合成串按键的 keyCode 为
 *  KEYCODE_UNKNOWN(0)，天然落入 else 分支不会误触（对应原生 :50 的 isComposing/229 守卫）。
 *  sheet 场景（Dialog/ModalBottomSheet）内无输入框与斜杠菜单竞争焦点。
 *
 * 关闭语义：ModalBottomSheet 的 onDismissRequest（返回键/下拉/遮罩）按 Esc=拒绝处理，
 * 保证 Host 端 waterfall 不悬挂（原生 Esc 同语义，index.ts:87）。
 *
 * 提交中整卡禁用（§14.1）：busy 时按钮 enabled=false；失败由 VM 回滚（卡片保留可再点）；
 * Host cancel 帧移除（InteractionStore.settle）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalCard(
    toolName: String,
    reasonText: String?,
    busy: Boolean,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    payload: JsonObject? = null,
    modifier: Modifier = Modifier, // 兼容旧调用点（行内卡签名）；sheet 形态下不参与布局
) {
    val c = DshTheme.colors
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = {
            // 返回键/下拉/遮罩 = Esc=拒绝：不回答会让 agent 端永久挂起（见类注释关闭语义）
            if (!busy) onReject()
        },
        sheetState = sheetState,
        containerColor = c.bgLayer,
        shape = RoundedCornerShape(topStart = DshRadius.sheet, topEnd = DshRadius.sheet),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { e ->
                    // 原生口径：仅 KeyDown、无修饰键、非重复键；IME 合成 keyCode=0 不命中
                    if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent false
                    if (!e.nativeKeyEvent.hasNoModifiers()) return@onPreviewKeyEvent false
                    when (e.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (!busy) onAllow()
                            true
                        }
                        KeyEvent.KEYCODE_ESCAPE -> {
                            if (!busy) onReject()
                            true
                        }
                        else -> false
                    }
                }
                .padding(horizontal = 20.dp)
                // 详情可能多行：sheet 内容超屏可滚动（原生 :62-67 data-approval-scroll 同语义）
                .verticalScroll(rememberScrollState()),
        ) {
            // ---- 状态条：StateDot + 等待审批 + 工具名（原生 :60）----
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.done))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "等待审批",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.width(8.dp))
                Text("·", style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = toolName,
                    style = MaterialTheme.typography.labelLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            // ---- subject 图标 + 工具名（原生 :68-71；40px → 安卓 40dp 圆角容器）----
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.bgBase,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(approvalToolIcon(toolName)),
                            contentDescription = null,
                            tint = c.labelSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = toolName,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            // ---- 风险警告条（红色；判定为本地启发式，见 approvalNeedsRiskWarning 注释）----
            if (approvalNeedsRiskWarning(toolName)) {
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DshRadius.sm))
                        .background(c.error.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(
                        painter = painterResource(DshIcons.Warning),
                        contentDescription = null,
                        tint = c.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "风险操作：可能执行命令或修改文件，请确认内容后再允许",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.error,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // ---- reason/displayReason 文本（原生 :76 description）----
            if (!reasonText.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = reasonText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelSecondary,
                )
            }

            // ---- 命令/参数详情键值（原生 :77 detail；安卓通用 JSON 键值口径）----
            val detail = parseApprovalDetail(payload)
            if (detail.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DshRadius.sm))
                        .background(c.bgBase)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        // 单键值区不抢滚动：外层已 verticalScroll，这里只限高兜底
                        .heightIn(max = 220.dp),
                ) {
                    for ((k, v) in detail) {
                        Text(
                            text = k,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelTertiary,
                        )
                        Text(
                            text = v,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelPrimary,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }

            // ---- 动作行：拒绝 / 允许一次（原生 :79-89；拒绝 outline、允许 primary）----
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        onReject()
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (busy) "提交中…" else "拒绝",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (busy) c.labelTertiary else c.labelSecondary,
                    )
                }
                Button(
                    onClick = {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        onAllow()
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "允许一次", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(24.dp))
            // 展开方向的键盘提示（对齐原生固定快捷键注册 index.ts:81-89 的可发现性）
            Spacer(Modifier.height(4.dp))
            Text(
                text = "物理键盘：Enter = 允许一次，Esc = 拒绝",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 审批卡通用兜底（审查条目12）：parseApprovalView 返回 null（缺 toolName 等字段）时渲染——
 * 「等待审批」+ eventId + 允许/拒绝。保持行内形态：载荷都解析失败时再上全屏 sheet 反而
 * 放大恐慌；关键是不渲染会让 agent 端永久挂起等待审批结果。
 */
@Composable
fun GenericApprovalCard(
    eventId: String,
    busy: Boolean,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    // 触感分级（Motion.kt 表）：审批通过/拒绝 = LongPress 确认类
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgLayer,
        border = androidx.compose.foundation.BorderStroke(0.5.dp, c.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.done))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "等待审批",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelTertiary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    // 载荷解析失败：用 eventId 标识这笔待审批
                    text = eventId,
                    style = MaterialTheme.typography.labelLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "工具信息无法解析，请谨慎确认后选择允许或拒绝",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        onReject()
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "拒绝", style = MaterialTheme.typography.labelLarge, color = if (busy) c.labelTertiary else c.labelSecondary)
                }
                Button(
                    onClick = {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        onAllow()
                    },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (busy) "提交中…" else "允许一次", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
