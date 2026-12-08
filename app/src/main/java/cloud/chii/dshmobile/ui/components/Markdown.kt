package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.store.UiPrefs

/**
 * 会话内容字号缩放（设置页「字号大小」，§1 font-size）：本地组合量，
 * 由 MarkdownText / UserBubble 等会话内容入口按 UiPrefs.fontSize 提供（值 = size/14f）。
 * 仅影响会话消息正文，不影响 composer / 设置页等系统 UI。
 */
val LocalChatFontScale = androidx.compose.runtime.compositionLocalOf { 1f }

/** 按会话字号缩放调整 TextStyle（fontSize/lineHeight 等比；1f 时原样返回）。 */
@Composable
internal fun TextStyle.chatScaled(): TextStyle {
    val s = LocalChatFontScale.current
    return if (s == 1f) this else copy(fontSize = fontSize * s, lineHeight = lineHeight * s)
}

/**
 * Markdown 全量渲染（修改计划-v2 S3「渲染保真」）。
 * 相对 S1 骨架新增：有序列表、嵌套无序（两级缩进）、块引用（>）、分隔线（---）、
 * 表格（| a | b |，简单网格 + 横向滚动）、链接可点击（LocalUriHandler.openUri）。
 * 保留 S1 已有：代码块标题栏+复制、行内 code/bold。
 * 说明：语法高亮按 S3 结论明确砍掉，代码块保持 mono 纯文本降级。
 */

// ===================== 解析层 =====================

/** 解析产物：代码块 / 标题 / 无序·有序列表 / 块引用 / 分隔线 / 表格 / 段落。 */
internal sealed interface MdBlock {
    data class Code(val lang: String, val code: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock

    /** 无序列表项；level=缩进级（0/1/…，S3 要求两级缩进）。 */
    data class Bullet(val level: Int, val text: String) : MdBlock

    /** 有序列表项；number=行首数字，level 同上。 */
    data class Ordered(val number: Int, val level: Int, val text: String) : MdBlock

    /** 块引用；连续 `>` 行按原文顺序保留（逐行走行内渲染，保留换行观感）。 */
    data class Quote(val lines: List<String>) : MdBlock

    /** 分隔线 `---` / `***` / `___`。 */
    object Hr : MdBlock

    /** 表格：表头 + 数据行（简单网格，不做对齐语法解析）。 */
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data class Para(val text: String) : MdBlock
}

private val hrRegex = Regex("^(\\*{3,}|-{3,}|_{3,})$")
private val bulletRegex = Regex("^(\\s*)[-*+]\\s+(.*)$")
private val orderedRegex = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
/** 审查条目15：ATX 标题统一 1–6 个 # 且 # 后必须有空格（trimStart 后匹配）；"#!…" 不再误判。 */
private val headingRegex = Regex("^(#{1,6})\\s+(.+)$")

/** 缩进级：两个空格（tab 按 2 空格）为一级，最多 3 级。 */
private fun indentLevel(whitespace: String): Int =
    (whitespace.replace("\t", "  ").length / 2).coerceAtMost(3)

/** 表格分隔行：`|---|:---:|` 之类（只含 | - : 空格且至少有一个 - 和一个 |）。 */
private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.contains('|') || !t.contains('-')) return false
    return t.all { it == '|' || it == '-' || it == ':' || it == ' ' }
}

/** 按 `|` 切一行表格为单元格（首尾空竖线剔除；不做 `\\|` 转义，简化网格）。 */
private fun splitTableRow(line: String): List<String> {
    var t = line.trim()
    if (t.startsWith("|")) t = t.drop(1)
    if (t.endsWith("|")) t = t.dropLast(1)
    return t.split('|').map { it.trim() }
}

/** 行级解析（不逐字符重排；remember 按内容缓存，见 MarkdownText）。 */
internal fun parseMarkdown(text: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotBlank()) out += MdBlock.Para(para.toString().trim('\n'))
        para.clear()
    }
    var i = 0
    val lines = text.lines()
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        when {
            // 代码块（S1 保留；未闭合围栏兜底吞到末尾）
            trimmed.startsWith("```") -> {
                flushPara()
                val lang = trimmed.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code.appendLine(lines[i]); i++
                }
                if (i < lines.size) i++ // 跳过闭合 ```
                out += MdBlock.Code(lang, code.toString().trimEnd('\n'))
                continue
            }
            headingRegex.matches(trimmed) -> {
                // 审查条目15：统一 trimStart + 要求 # 后空格；# 数量 1–6，超出按段落
                flushPara()
                val m = headingRegex.matchEntire(trimmed)!!
                out += MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim())
            }
            // 表格：本行以 | 开头且下一行是分隔行（S3 新增）
            trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1]) -> {
                flushPara()
                val header = splitTableRow(trimmed)
                i += 2 // 表头 + 分隔行
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                    rows += splitTableRow(lines[i]); i++
                }
                out += MdBlock.Table(header, rows)
                continue
            }
            // 分隔线（S3 新增）。注：setext 标题下划线场景按分隔线降级，简化处理
            hrRegex.matches(trimmed) -> {
                flushPara()
                out += MdBlock.Hr
            }
            // 块引用（S3 新增）：连续 `>` 行聚合为一个 Quote
            trimmed.startsWith(">") -> {
                flushPara()
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    quote += lines[i].trimStart().removePrefix(">").trim()
                    i++
                }
                out += MdBlock.Quote(quote.filter { it.isNotEmpty() }.ifEmpty { listOf("") })
                continue
            }
            // 嵌套无序列表（S3）：按行首缩进定级
            bulletRegex.matchEntire(line) != null -> {
                flushPara()
                val m = bulletRegex.matchEntire(line)!!
                out += MdBlock.Bullet(indentLevel(m.groupValues[1]), m.groupValues[2].trim())
            }
            // 有序列表（S3）：1. / 1) 皆可
            orderedRegex.matchEntire(line) != null -> {
                flushPara()
                val m = orderedRegex.matchEntire(line)!!
                out += MdBlock.Ordered(
                    number = m.groupValues[2].toIntOrNull() ?: 1,
                    level = indentLevel(m.groupValues[1]),
                    text = m.groupValues[3].trim(),
                )
            }
            line.isBlank() -> flushPara()
            else -> para.appendLine(line)
        }
        i++
    }
    flushPara()
    return out
}

// ===================== 渲染层 =====================

/** 长消息折叠阈值（修改计划-v2 S3：>20000 字符默认只渲染前 20000 + 「展开全文」）。 */
const val MD_DEFAULT_MAX_CHARS = 20000

/** 审查条目5：流式解析桶大小——每增长 400 字符才重新 parseMarkdown 一次。 */
private const val MD_PARSE_BUCKET_CHARS = 400

/** 审查条目5：解析快照（blocks + 解析时的文本长度），桶外增量以纯文本段落补渲染。 */
private class ParsedMarkdown(val blocks: List<MdBlock>, val parsedLen: Int)

/**
 * Markdown 正文（S3 全量：代码块/标题/无序·有序/引用/分隔线/表格/段落 + 行内富文本）。
 * [maxChars]：超过时默认截断渲染并提供「展开全文」按钮。
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    maxChars: Int = MD_DEFAULT_MAX_CHARS,
    /**
     * 次要字号（对标原生 reasoning 展开体的 secondary tier：`--dsh-content-font-size-secondary`
     * = 正文 −1~2px，13px/20px 行高）。过程组成员展开的正文用它，否则按正文 bodyLarge
     * 渲染会明显偏大。
     */
    dense: Boolean = false,
) {
    // 审查条目4：展开态不再以 text 为 remember key——流式增长（text 每帧变长）不得重置用户已展开状态
    var expanded by remember { mutableStateOf(false) }
    val truncated = !expanded && text.length > maxChars
    val shown = if (truncated) text.take(maxChars) else text
    // 审查条目5：解析按 400 字符桶节流（key = shown.length/400），流式期间 parseMarkdown
    // 频率从每帧一次降到每 ~400 字符一次；桶外增量以纯文本段落渲染，内容仍实时可见
    val parseBucket = shown.length / MD_PARSE_BUCKET_CHARS
    val parsed = remember(parseBucket, truncated) { ParsedMarkdown(parseMarkdown(shown), shown.length) }
    val remainder = if (truncated) "" else shown.substring(parsed.parsedLen.coerceAtMost(shown.length))
    // §1 字号大小：会话内容字号 = 基准 * (设置值/14f)，经 LocalChatFontScale 下发给正文 Text
    val fontScale by UiPrefs.fontSize.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalChatFontScale provides (fontScale / 14f) * if (dense) 0.86f else 1f) {
        MarkdownBlocks(
            parsed = parsed,
            remainder = remainder,
            truncated = truncated,
            totalLen = text.length,
            onExpand = { expanded = true },
            modifier = modifier,
        )
    }
}

/** MarkdownText 主体（拆出便于包一层字号 CompositionLocal）。 */
@Composable
private fun MarkdownBlocks(
    parsed: ParsedMarkdown,
    remainder: String,
    truncated: Boolean,
    totalLen: Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (b in parsed.blocks) {
            when (b) {
                is MdBlock.Code -> CodeBlock(lang = b.lang, code = b.code)
                is MdBlock.Heading -> Text(
                    text = b.text,
                    style = headingStyle(b.level).chatScaled(), // 审查条目15：h3+ 不小于正文；随字号缩放
                    color = DshTheme.colors.labelPrimary,
                )
                is MdBlock.Bullet -> ListItemRow(
                    marker = if (b.level == 0) "•  " else "◦  ",
                    indent = (b.level * 16).dp,
                    text = b.text,
                )
                is MdBlock.Ordered -> ListItemRow(
                    marker = "${b.number}.  ",
                    indent = (b.level * 16).dp,
                    text = b.text,
                )
                is MdBlock.Quote -> QuoteBlock(b.lines)
                is MdBlock.Hr -> HorizontalDivider(
                    modifier = Modifier.padding(vertical = 2.dp),
                    thickness = 1.dp,
                    color = DshTheme.colors.border,
                )
                is MdBlock.Table -> MdTable(header = b.header, rows = b.rows)
                is MdBlock.Para -> RichInline(b.text)
            }
        }
        if (remainder.isNotEmpty()) {
            // 审查条目5：未解析进桶的增量部分以纯文本段落渲染（下个桶边界补上格式）
            Text(
                text = remainder,
                style = MaterialTheme.typography.bodyLarge.chatScaled(),
                color = DshTheme.colors.labelPrimary,
            )
        }
        if (truncated) {
            // 长消息折叠（S3）：默认展示前 maxChars 字符
            Text(
                text = "展开全文（共 $totalLen 字）",
                style = MaterialTheme.typography.labelMedium,
                color = DshTheme.colors.accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickable { onExpand() },
            )
        }
    }
}

/**
 * 审查条目15：标题样式——h1/h2 用 titleMedium（17/24 Semibold）；
 * h3+ 用 titleMedium 缩小 copy（16/24 Semibold），不小于正文（bodyLarge 16sp）。
 * 注：DshTypography 未定义 titleSmall（M3 默认 14sp 小于正文），故不使用。
 */
@Composable
private fun headingStyle(level: Int): androidx.compose.ui.text.TextStyle = when {
    level <= 2 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 24.sp)
}

/** 列表行：marker（•/◦/数字）+ 缩进 + 行内富文本。 */
@Composable
private fun ListItemRow(marker: String, indent: Dp, text: String) {
    val c = DshTheme.colors
    Row(Modifier.padding(start = indent)) {
        Text(marker, style = MaterialTheme.typography.bodyLarge.chatScaled(), color = c.labelPrimary)
        RichInline(text)
    }
}

/** 块引用：左缘 2dp 竖条 + 次级色文本（S3 新增）。 */
@Composable
private fun QuoteBlock(lines: List<String>) {
    val c = DshTheme.colors
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(c.borderStrong))
        Column(Modifier.padding(start = 10.dp)) {
            lines.forEach { RichInline(it, color = c.labelSecondary) }
        }
    }
}

/**
 * 表格（S3）：Column 内简单网格——每列宽度按内容估宽统一，整体包在
 * Row(Modifier.horizontalScroll) 里横向滚动，窄屏不挤压。
 */
@Composable
private fun MdTable(header: List<String>, rows: List<List<String>>) {
    val c = DshTheme.colors
    val colCount = header.size
    // 每列宽度：表头+所有行的最长单元格估宽（CJK 14dp、其余 7dp），夹在 64–240dp
    val widths = remember(header, rows) {
        (0 until colCount).map { col ->
            // 估宽（Int 累加，避免 sumOf 的 Long 推导）：CJK 14dp、其余 7dp
            val maxChars = (listOf(header.getOrNull(col) ?: "") + rows.map { it.getOrNull(col) ?: "" })
                .maxOf { cell ->
                    var w = 0
                    for (ch in cell) w += if (ch.code > 0x2E7F) 14 else 7
                    w
                }
            (maxChars.dp + 16.dp).coerceIn(64.dp, 240.dp)
        }
    }
    Surface(
        color = c.codeBlockBg,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                Row {
                    repeat(colCount) { col -> TableCell(header.getOrElse(col) { "" }, widths[col], header = true) }
                }
                HorizontalDivider(thickness = 1.dp, color = c.borderStrong)
                rows.forEachIndexed { ri, row ->
                    Row {
                        repeat(colCount) { col -> TableCell(row.getOrElse(col) { "" }, widths[col], header = false) }
                    }
                    if (ri != rows.lastIndex) HorizontalDivider(thickness = 1.dp, color = c.border)
                }
            }
        }
    }
}

/** 表格单元格：固定列宽保证对齐；表头加粗；内容仍走行内富文本。 */
@Composable
private fun TableCell(text: String, width: Dp, header: Boolean) {
    Box(Modifier.width(width).padding(horizontal = 8.dp, vertical = 6.dp)) {
        RichInline(
            text = text,
            fontWeight = if (header) FontWeight.SemiBold else null,
        )
    }
}

/** 行内富文本（S3）：`code` / **bold** / [label](url) 与裸 http(s) 链接——链接可点击。 */
@Composable
fun RichInline(
    text: String,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    color: Color? = null,
) {
    val c = DshTheme.colors
    val annotated = remember(text, c) {
        buildAnnotatedString {
            var i = 0
            val n = text.length
            while (i < n) {
                when {
                    // **bold**（S1 保留）
                    text.startsWith("**", i) -> {
                        val end = text.indexOf("**", i + 2)
                        if (end > 0) {
                            pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                            append(text.substring(i + 2, end)); pop()
                            i = end + 2
                        } else { append(text[i]); i++ }
                    }
                    // `code`（S1 保留）
                    text[i] == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end > 0) {
                            pushStyle(SpanStyle(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                background = c.inlineCodeBg,
                            ))
                            append(text.substring(i + 1, end)); pop()
                            i = end + 1
                        } else { append(text[i]); i++ }
                    }
                    // [label](url)（S3 新增）：LinkAnnotation 交由 Text 自动处理点击
                    text[i] == '[' -> {
                        val close = text.indexOf("](", i + 1)
                        val urlEnd = if (close > 0) text.indexOf(')', close + 2) else -1
                        if (close > 0 && urlEnd > close + 2) {
                            val label = text.substring(i + 1, close)
                            val url = text.substring(close + 2, urlEnd)
                            pushLink(LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(style = SpanStyle(color = c.accent)),
                            ))
                            append(label); pop()
                            i = urlEnd + 1
                        } else { append(text[i]); i++ }
                    }
                    // 裸链接（S1 样式保留，S3 加可点击）
                    text.startsWith("http://", i) || text.startsWith("https://", i) -> {
                        var j = i
                        while (j < n && !text[j].isWhitespace() && text[j] !in ")<>\"") j++
                        val url = text.substring(i, j)
                        pushLink(LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(style = SpanStyle(color = c.accent)),
                        ))
                        append(url); pop()
                        i = j
                    }
                    else -> { append(text[i]); i++ }
                }
            }
        }
    }
    val base = MaterialTheme.typography.bodyLarge.chatScaled() // §1 字号：会话正文随字号设置缩放
    Text(
        annotated,
        style = if (fontWeight != null) base.copy(fontWeight = fontWeight) else base,
        color = color ?: c.labelPrimary,
        modifier = modifier,
    )
}

/** 代码块折叠阈值（修改计划-v2 S3：超过 20 行默认折叠）。 */
private const val CODE_COLLAPSE_LINES = 20

/** 代码块：mono + 标题栏（语言 + 复制）；>20 行默认折叠为前 20 行 + 「展开」。 */
@Composable
private fun CodeBlock(lang: String, code: String) {
    val c = DshTheme.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val lineCount = remember(code) { code.count { it == '\n' } + 1 }
    // 审查条目4：expanded 不以 code 为 key——流式中代码块逐帧增长，keyed remember 会把
    // 用户已点开的展开态重置回折叠；改为无 key remember（位置记忆，跨帧保持）
    var expanded by remember { mutableStateOf(false) }
    val collapsible = lineCount > CODE_COLLAPSE_LINES
    // 折叠时只组装前 20 行文本，避免超大代码块全量进入文本层
    val shown = if (collapsible && !expanded) {
        code.lines().take(CODE_COLLAPSE_LINES).joinToString("\n")
    } else {
        code
    }
    Surface(
        color = c.inlineCodeBg,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text(
                    lang.ifBlank { "code" },
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                    modifier = Modifier.weight(1f),
                )
                if (collapsible) {
                    Text(
                        if (expanded) "收起" else "展开（共 $lineCount 行）",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accent,
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .clickable { expanded = !expanded },
                    )
                }
                Text(
                    "复制",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.accent,
                    modifier = Modifier.clickable {
                        // 折叠态也复制完整代码
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(code))
                    },
                )
            }
            Text(
                shown,
                // 审查条目16：代码块正文固定等宽 13/20（§6.2 DshCodeStyle 口径；bodySmall 默认非 mono 且 12/18 偏小）
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                ),
                color = c.labelPrimary,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth(),
            )
        }
    }
}
