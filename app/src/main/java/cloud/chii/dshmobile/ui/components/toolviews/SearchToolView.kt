package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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

/**
 * 任务 2.5：检索视图（grep / glob / ls 类，原生参照 toolviews/search-row.tsx +
 * models/search-card-model.ts）。展开区三段：
 *  1. 检索行：pattern（+ path / include 修饰），等宽、单行截断；
 *  2. 命中结果：按文件分组的命中行列表（等宽；命中行整行用主色，路径行用
 *     tertiary——原生按词高亮，手机端按任务要求简化为整行主色区分）；
 *  3. 超长截断：展示行数到上限（SEARCH_MAX_LINES）或 meta.truncated 时，
 *     追加「共 N 处命中」计数胶囊（数据来自 meta.total 或兜底解析的全量行数）。
 * 收起态单行由 ToolResultRow 统一维护，本视图只画展开区。
 */

/** 检索视图正文：ToolResultRow 分派处调用（与 BashToolViewBody 同形态）。 */
@Composable
fun SearchToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：arguments / meta / output 不变时不重复计算
    val summary = remember(item.arguments, item.meta, item.output) {
        searchSummary(item.arguments, item.meta, item.output)
    }
    Column(modifier.fillMaxWidth()) {
        // 1. 检索行：pattern 必打；path / include 修饰跟在后面（无则不占位）
        summary.pattern?.let { pattern ->
            ViewSectionLabel("pattern")
            Spacer(Modifier.height(2.dp))
            val queryLine = buildString {
                append(pattern)
                summary.include?.let { append("  --include=$it") }
                summary.path?.let { append("  path=$it") }
            }
            Text(
                text = queryLine,
                style = toolMonoStyle(),
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
        }
        // 2. 按文件分组的命中行（已截断到 SEARCH_MAX_LINES 行）
        if (summary.groups.isEmpty()) {
            Text(
                text = "（无命中）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        } else {
            summary.groups.forEach { group ->
                // 文件路径行：tertiary、粗一点的信息层级（等宽）
                Text(
                    text = group.path,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                // 命中行：行号（可缺）+ 文本，整行主色（任务允许的简化高亮）
                group.matches.forEach { m ->
                    Row(Modifier.fillMaxWidth()) {
                        m.lineNumber?.let { no ->
                            Text(
                                text = "$no",
                                style = toolMonoStyle(),
                                color = c.labelTertiary,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        Text(
                            text = m.line,
                            style = toolMonoStyle(),
                            color = c.labelPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        // 3. 计数胶囊：总数超出展示行数或明确 truncated 才出现
        if (summary.needsCountPill) {
            Spacer(Modifier.height(6.dp))
            PillRow {
                StatPill(label = "共 ${summary.total ?: "?"} 处命中", tone = c.accent)
                if (summary.truncated == true) StatPill(label = "已截断", tone = c.warn)
            }
        }
    }
}
