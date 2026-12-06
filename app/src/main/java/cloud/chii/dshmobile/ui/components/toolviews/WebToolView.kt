package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.6：网页视图（web_search / web_fetch，原生参照 toolviews/web-row.tsx +
 * models/web-card-model.ts）。展开区两形态：
 *  - search：查询词行（queries 逐条展示）+ meta.answer（可缺）+ 来源列表
 *    （标题一行 + 摘要最多 2 行），链接可点（Compose 自带 LocalUriHandler 发
 *    ACTION_VIEW Intent，仓库此前无外链打开方式，这里首次引入）；
 *  - fetch：URL 链接行 + meta.statusCode 状态胶囊。
 * 两个形态共用「共 N 条来源」与截断标记（meta.truncated）。
 * 收起态单行由 ToolResultRow 统一维护，本视图只画展开区。
 */

/** 稳妥打开外链：无 handler / 系统无接收 App 时静默失败（不打断渲染）。 */
private fun openUri(handler: UriHandler, url: String) {
    runCatching { handler.openUri(url) }
}

/** 判断是否可以直接交给系统浏览器打开的 http(s) 链接（对齐原生 webFetchHref 口径）。 */
private fun isOpenableUrl(url: String): Boolean =
    url.startsWith("http://") || url.startsWith("https://")

/** 可点链接行：link 语义色 + 下划线观感（用 link 色，简洁形态）。 */
@Composable
private fun LinkLine(url: String, maxLines: Int = 1) {
    val c = DshTheme.colors
    val handler = LocalUriHandler.current
    if (isOpenableUrl(url)) {
        Text(
            text = url,
            style = MaterialTheme.typography.bodySmall,
            color = c.link,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { openUri(handler, url) },
        )
    } else {
        // 非 http(s)（解析异常 / 其他协议）：保持纯文本，不可点（原生 webFetchHref 同口径）
        Text(
            text = url,
            style = toolMonoStyle(),
            color = c.labelPrimary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 网页视图正文：ToolResultRow 分派处调用（与 BashToolViewBody 同形态）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：arguments / meta / output 不变时不重复计算
    val summary = remember(item.arguments, item.meta, item.output) {
        webSummary(item.arguments, item.meta, item.output)
    }
    Column(modifier.fillMaxWidth()) {
        // search 形态：查询词（FlowRow 换行排布，queries 可多条）
        if (summary.queries.isNotEmpty()) {
            ViewSectionLabel("查询")
            Spacer(Modifier.height(2.dp))
            FlowRow {
                summary.queries.forEach { q ->
                    Text(
                        text = q,
                        style = toolMonoStyle(),
                        color = c.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        // fetch 形态：URL 链接行 + 状态码胶囊
        if (summary.kind == "fetch" && summary.url != null) {
            ViewSectionLabel("url")
            Spacer(Modifier.height(2.dp))
            LinkLine(summary.url)
            summary.statusCode?.let { code ->
                Spacer(Modifier.height(4.dp))
                PillRow {
                    StatPill(
                        label = "HTTP $code",
                        tone = if (code in 200..299) c.success else c.warn,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        // search 的总结答案（meta.answer，可缺）
        summary.answer?.let { answer ->
            ViewSectionLabel("摘要")
            Spacer(Modifier.height(2.dp))
            Text(
                text = answer,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelPrimary,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
        }
        // 来源列表：标题（缺省用 url）+ 摘要最多 2 行 + 链接可点
        if (summary.sources.isNotEmpty()) {
            ViewSectionLabel("来源")
            Spacer(Modifier.height(2.dp))
            summary.sources.forEach { s ->
                Column(Modifier.padding(top = 6.dp)) {
                    Text(
                        text = s.title ?: s.url,
                        style = MaterialTheme.typography.labelMedium,
                        color = c.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LinkLine(s.url)
                    s.snippet?.let { snip ->
                        Text(
                            text = snip,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            // 计数行：search 显示结果条数；截断标记（meta.truncated）追加胶囊
            PillRow {
                if (summary.kind == "search") {
                    StatPill(label = "${summary.sourceCount} 条结果", tone = c.accent)
                }
                if (summary.truncated == true) StatPill(label = "已截断", tone = c.warn)
            }
        }
    }
}
