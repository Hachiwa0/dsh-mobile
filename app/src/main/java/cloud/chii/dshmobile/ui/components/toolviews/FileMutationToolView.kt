package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 任务 2.4：write / edit / apply_patch 专用视图
 * （原生参照 toolviews/file-mutation-row.tsx + models/diff-card-model.ts）。
 *
 * 展开区结构：
 *  1. 路径行：arguments.file_path（write/edit）或 path（apply_patch）退回 meta.path，
 *     等宽截断展示；
 *  2. 统计行：字节数 + diff 增删胶囊（+N 绿 / −N 红）。
 *     diff 统计口径见 ToolViewData.kt：meta.diffs（dsh-tool-fs 表现层 payload）优先，
 *     added = sum(newText 行数)，removed = sum(oldText 行数，null 即纯新增 = 0)；
 *     meta 无 diffs 时降级 unifiedDiffStat（output 即统一 diff 文本）。
 *  3. diff 正文：
 *     - meta.diffs 存在 → 每个 hunk 渲染 oldText 为 − 行（红）、newText 为 + 行（绿），
 *       不含上下文行（dsh-tool-fs 的 hunk 本来就不带 context 标记）；
 *     - meta 无 diffs 但 output 长得像统一 diff → 直接等宽渲染并按行首着色
 *       （+ 绿 / − 红 / 其余 tertiary），不必 side-by-side（方案 2.4 明示可降级）；
 *     - 都没有 → 只显示普通输出（写失败等场景），防御式不 crash。
 */
@Composable
fun FileMutationToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val metaDiffs = remember(item.meta) { parseHunksFromMeta(item.meta) }
    val metaStat = remember(item.meta) { diffStatFromMeta(item.meta) }
    val outputIsDiff = remember(item.output) { looksLikeUnifiedDiff(item.output) }
    Column(modifier.fillMaxWidth()) {
        // 1. 路径行
        mutationPath(item.arguments, item.meta)?.let { path ->
            ViewSectionLabel("path")
            Spacer(Modifier.height(2.dp))
            Text(
                text = path,
                style = toolMonoStyle(),
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
        }
        // 2. 统计行：字节数 + 增删胶囊（统计为空则不给胶囊）
        PillRow {
            mutationByteCount(item.arguments, item.meta)?.let { bytes ->
                Text(
                    text = "$bytes B",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = c.labelTertiary,
                )
                Spacer(Modifier.width(8.dp))
            }
            val stat = metaStat ?: unifiedDiffStat(item.output)
            if (stat != null && !stat.isEmpty) {
                StatPill("+${stat.added}", c.success)
                Spacer(Modifier.width(4.dp))
                StatPill("−${stat.removed}", c.error)
            }
        }
        Spacer(Modifier.height(6.dp))
        // 3. diff 正文（三路降级，见文件头注释）
        when {
            metaDiffs != null -> HunkDiffBlock(metaDiffs)
            outputIsDiff -> ColoredUnifiedDiffBlock(item.output ?: "")
            else -> PlainOutputBlock(item)
        }
    }
}

// ---- meta.diffs 的防御式解析（表现层渲染专用，与统计口径解耦） ------------------

/** 防御式 JSON 配置：宽松、忽略未知键，失败不抛。 */
private val viewJson = Json { isLenient = true; ignoreUnknownKeys = true }

/** 单个 hunk 的展示模型（对齐 dsh-tool-fs 的 FileDiff：oldText=null 即纯新增）。 */
internal data class DiffHunkView(val oldText: String?, val newText: String)

/**
 * meta 里取 diffs 数组：`{"diffs":[{"path","oldText":string|null,"newText"},...]}`。
 * 任何一层形态不符（非对象 / 非数组 / 空数组 / 元素畸形）→ null，UI 走降级路径。
 */
internal fun parseHunksFromMeta(metaJson: String?): List<DiffHunkView>? {
    if (metaJson.isNullOrBlank()) return null
    val meta = runCatching { viewJson.parseToJsonElement(metaJson) as? JsonObject }.getOrNull()
        ?: return null
    val diffs = meta["diffs"] as? JsonArray ?: return null
    if (diffs.isEmpty()) return null
    val out = mutableListOf<DiffHunkView>()
    for (d in diffs) {
        val obj = d as? JsonObject ?: return null
        val newText = obj["newText"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?: return null
        val oldText = obj["oldText"]?.let {
            runCatching { it.jsonPrimitive.content }.getOrNull()
        }
        out += DiffHunkView(oldText = oldText, newText = newText)
    }
    return out
}

/**
 * meta hunks 渲染：每个 hunk 先 − 行（红）后 + 行（绿），等宽、限高可滚动。
 * （dsh-tool-fs 的 hunk 不带上下文标记，不渲染 context 行。）
 */
@Composable
private fun HunkDiffBlock(hunks: List<DiffHunkView>) {
    val c = DshTheme.colors
    val lines = buildString {
        for (h in hunks) {
            h.oldText?.takeIf { it.isNotEmpty() }?.let { old ->
                for (l in old.split('\n')) appendLine("-$l")
            }
            if (h.newText.isNotEmpty()) {
                for (l in h.newText.split('\n')) appendLine("+$l")
            }
        }
    }.trimEnd('\n')
    Text(
        text = lines,
        style = toolMonoStyle(),
        color = c.labelPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState()),
    )
}

/**
 * 降级渲染：output 本身就是统一 diff 文本——按行首着色直显（不必 side-by-side）：
 * `+` 行绿 / `−` 行红 / 文件头与 hunk 头 tertiary / 上下文行正文色。
 */
@Composable
private fun ColoredUnifiedDiffBlock(diffText: String) {
    val c = DshTheme.colors
    val colored = diffText.split('\n').map { line ->
        val color = when {
            line.startsWith("+++") || line.startsWith("---") -> c.labelTertiary
            line.startsWith("@@") -> c.accent
            line.startsWith("+") -> c.success
            line.startsWith("-") -> c.error
            else -> c.labelPrimary
        }
        line to color
    }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        for ((line, color) in colored) {
            Text(
                text = line,
                style = toolMonoStyle(),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 再降级：output 不是 diff（写失败 / 无 diffs 记录）→ 普通输出展示，错误态给错误色。 */
@Composable
private fun PlainOutputBlock(item: ChatItem.ToolResult) {
    val c = DshTheme.colors
    val output = item.output?.takeIf { it.isNotBlank() }
    Spacer(Modifier.height(2.dp))
    if (output != null) {
        Text(
            text = output,
            style = toolMonoStyle(),
            color = if (item.status == ToolStatus.Error) c.error else c.labelPrimary,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
        )
    } else {
        Text(
            text = "（无 diff 输出）",
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
    }
}

