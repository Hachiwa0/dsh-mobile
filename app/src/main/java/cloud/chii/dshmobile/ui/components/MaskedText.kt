package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.FileRef
import cloud.chii.dshmobile.model.FolderRef
import cloud.chii.dshmobile.model.SessionRef
import kotlinx.coroutines.withTimeoutOrNull

// ============================================================================
// A4 密钥脱敏 + A3 引用 chip 的展示层公共件（只动渲染，wire 不变）：
//  - maskSecrets（domain）产出打码区间 → buildMaskedAnnotated 组 AnnotatedString；
//  - 打码段：等宽 + 底色；UserBubble 长按"显示原文"（本组合存续≈本会话，不持久化）；
//  - 复制路径（动作栏 copyMessageText / DetailSection 复制钮）一律取原文（主动复制=知情）。
// ============================================================================

/** 打码段 SpanStyle：等宽 + 底色（A4 UI 要点）。 */
internal fun maskSpanStyle(bg: Color, fg: Color): SpanStyle = SpanStyle(
    fontFamily = FontFamily.Monospace,
    background = bg,
    color = fg,
)

/** A3 chip 的链接注解说明：compose 1.7 的 Clickable 无 data 参数，chip 身份经 tag="chip:<序号>" 编码，
 *  点击回调按序号回查 chips 列表取 UserRef（升级条件：compose ui ≥1.8 后换 Clickable(data=…)）。 */

/**
 * 组"打码 + chip"的 AnnotatedString（纯函数，供 UserBubble / TriggerLine / DetailSection）：
 *  - [masks]：maskSecrets(text) 的区间，替换为 masked 显示文本并套打码样式；
 *  - [chips]：parseUserRefs(text) 的 span，把原 token 替换为 chip 文本（底色 pill），
 *    chip 内文案超长以省略号截断（Text 无法对 inline 段做 maxLines/ellipsis，此处静态截断替代）；
 *  - [revealed] = true 时跳过打码段（长按"显示原文"），chip 不受影响。
 * 各区间互不重叠（maskSecrets 已合并；chips 与 mask 重叠时 chip 优先）。
 */
internal fun buildMaskedAnnotated(
    text: String,
    masks: List<cloud.chii.dshmobile.domain.MaskedRange>,
    chips: List<cloud.chii.dshmobile.domain.UserRefSpan>,
    maskBg: Color,
    maskFg: Color,
    chipBg: Color,
    chipFg: Color,
    revealed: Boolean,
    onChipClick: LinkInteractionListener,
): AnnotatedString {
    val effectiveMasks = if (revealed) emptyList() else masks
    val builder = AnnotatedString.Builder()
    var cursor = 0
    // 事件序列：chip 与打码区间按 start 排序，chip 内部不再打码
    data class Ev(val start: Int, val end: Int, val chip: cloud.chii.dshmobile.domain.UserRefSpan?, val mask: cloud.chii.dshmobile.domain.MaskedRange?)
    val events = (chips.map { Ev(it.start, it.end, it, null) } + effectiveMasks.map { Ev(it.start, it.end, null, it) })
        .sortedWith(compareBy({ it.start }, { it.chip != null }))
    var i = 0
    while (i < events.size) {
        val e = events[i]
        if (e.start >= e.end) { i++; continue }
        if (e.start < cursor) { i++; continue } // 与上一区间重叠：chip 优先，跳过
        if (e.start > cursor) {
            builder.append(text.substring(cursor, e.start))
            cursor = e.start
        }
        if (e.chip != null) {
            // A3 chip：底色 pill + 可点。compose ui 1.7 的 Clickable 无 data 参数（1.8 起才有），
            // 用 tag = "chip:<序号>" 编码身份；点击回调经注解自身的 listener 触发
            // （1.7 的 material3 Text / BasicText 均未暴露 linkInteractionListener 形参）
            val label = chipLabel(e.chip, e.end - e.start)
            builder.pushLink(
                LinkAnnotation.Clickable(
                    tag = "chip:${chips.indexOf(e.chip)}",
                    styles = TextLinkStyles(
                        SpanStyle(background = chipBg, color = chipFg, fontWeight = FontWeight.Medium),
                    ),
                    linkInteractionListener = onChipClick,
                ),
            )
            builder.append(label)
            builder.pop()
        } else {
            val m = e.mask!!
            builder.pushStyle(maskSpanStyle(maskBg, maskFg))
            builder.append(m.masked)
            builder.pop()
        }
        cursor = e.end
        i++
    }
    if (cursor < text.length) builder.append(text.substring(cursor))
    return builder.toAnnotatedString()
}

/** chip 显示文案：文件/目录 = basename，会话 = mention label；超过可用 token 长度 1.5 倍时截断（防溢出）。 */
private fun chipLabel(span: cloud.chii.dshmobile.domain.UserRefSpan, tokenLength: Int): String {
    var label = span.label
    val budget = maxOf(tokenLength, 16) // 引用原文通常比 basename 长；下限 16 保证长路径也能缩成 basename
    if (label.length > budget) label = label.take(budget - 1) + "…"
    return label
}

/** 纯打码（无 chip）的 AnnotatedString 快捷入口：供 TriggerLine / DetailSection。 */
internal fun maskedAnnotated(text: String, maskBg: Color, maskFg: Color): AnnotatedString =
    buildMaskedAnnotated(
        text,
        cloud.chii.dshmobile.domain.maskSecrets(text),
        emptyList(),
        maskBg, maskFg, maskBg, maskFg,
        revealed = false,
        onChipClick = LinkInteractionListener { },
    )

/**
 * 用户消息：右对齐气泡，宽 ≤ 82%（DSH MessageItem.module.css:3-21：userRow align-end，气泡 min(70.2%, 82%)）。
 * S3 形态保持；A4：正文密钥打码 + 长按"显示原文"；A3：[enableRefs] 时把 @ 引用渲染为可点 chip
 * （session→宿主口 openChat；file/folder→复制路径——workspaceFiles 系端点维持不做的降级口径，
 * 升级条件 = COVERAGE 登记的 workspaceFiles/read 可用时接只读预览页）。
 */
@Composable
fun UserBubble(text: String, modifier: Modifier = Modifier, enableRefs: Boolean = false) {
    val c = DshTheme.colors
    val host = LocalChatNodeHost.current
    // A4：长按显示原文——remember 状态随组合存续（≈本会话），不持久化（要点 3）
    var revealed by remember { mutableStateOf(false) }
    val chips = if (enableRefs) remember(text) { cloud.chii.dshmobile.domain.parseUserRefs(text) } else emptyList()
    // A3 chip 点击回调（不许无反应）：session→openChat；file/folder→复制路径（降级口径）；
    // chip 身份 = tag "chip:<序号>"（compose 1.7 Clickable 无 data，见 buildMaskedAnnotated 注释）
    val onChipClick = remember(host, chips) {
        LinkInteractionListener { link ->
            val idx = (link as? LinkAnnotation.Clickable)?.tag?.removePrefix("chip:")?.toIntOrNull()
                ?: return@LinkInteractionListener
            val ref = chips.getOrNull(idx)?.ref ?: return@LinkInteractionListener
            when (ref) {
                is SessionRef -> host?.openSession(ref.sessionId)
                is FileRef -> host?.copyMessageText(ref.path)
                is FolderRef -> host?.copyMessageText(ref.path)
            }
        }
    }
    val annotated = remember(text, revealed, chips, onChipClick, c.accent, c.labelPrimary, c.codeBlockBg) {
        buildMaskedAnnotated(
            text = text,
            masks = cloud.chii.dshmobile.domain.maskSecrets(text),
            chips = chips,
            maskBg = c.codeBlockBg,
            maskFg = c.labelPrimary,
            chipBg = c.codeBlockBg,
            chipFg = c.accent,
            revealed = revealed,
            onChipClick = onChipClick,
        )
    }
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Surface(
            modifier = Modifier.widthIn(max = maxWidth * 0.82f),
            color = c.userBubble,
            shape = RoundedCornerShape(DshRadius.bubble), // 审查条目14：气泡圆角统一走 DshRadius.bubble（18dp）
        ) {
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyLarge.chatScaled(), // §1 字号大小：会话正文随字号设置缩放
                color = c.labelPrimary,
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .revealSecretsOnLongPress { revealed = true },
            )
        }
    }
}

/**
 * 非消费式长按检测（与 AssistantBlock 同款口径，审查条目6）：全程不消费事件，
 * 不影响气泡外层点按（乐观项重试）；长按超时未抬起且未滚动/被子级消费 → 触发 [onLongPress]。
 */
internal fun Modifier.revealSecretsOnLongPress(onLongPress: () -> Unit): Modifier =
    this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val endedNormally = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var ended = false
                while (!ended) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    ended = change == null || !change.pressed || change.isConsumed
                }
                true
            }
            if (endedNormally == null) onLongPress()
        }
    }
