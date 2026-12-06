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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.3：read 专用视图（原生参照 toolviews/read-row.tsx + models/read-card-model.ts）。
 * 展开区三段：
 *  1. 路径：等宽展示 + 行数摘要（meta.totalLines / offset 可缺）。
 *     登记（显式不做 + 理由，对应审计方案总原则 3）：原生路径可点可经文件菜单打开；
 *     手机端「可点打开文件」需要宿主能力（ChatNodeHost 目前只有 retry/attachment 口，
 *     没有 openFile），本阶段先做等宽路径展示，不加外部 Intent 跳转——后续给
 *     ChatNodeHost 补 openFile(path) 后在此接入（原生 read-family-row.tsx 的 openFile 口）。
 *  2. 字节数摘要：output 的 UTF-8 字节数（原生 read 展示 totalLines，手机端补字节感）。
 *  3. 行内容：output 为文本时原样保留展示（read 的 content 正文），等宽限高滚动。
 * read_image 不落本视图（分派表未注册）：图片走既有 ImageCache/attachment 通道，
 * 未注册时自然回落 GenericToolCard。
 */
@Composable
fun ReadToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    val summary = remember(item.arguments, item.meta) { readSummary(item.arguments, item.meta) }
    Column(modifier.fillMaxWidth()) {
        // 1. 路径行（等宽展示；「可点打开」待宿主能力，见文件头注释登记）
        summary.path?.let { path ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = path,
                    style = toolMonoStyle(),
                    color = c.labelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            // 行数摘要：totalLines / offset（native readMeta 同名字段；缺省不显示）
            val parts = buildList {
                summary.totalLines?.let { add("共 $it 行") }
                summary.offset?.let { add("起始行 $it") }
            }
            if (parts.isNotEmpty()) {
                Text(
                    text = parts.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
        // 2. 输出正文（read 的 content）：等宽限高滚动；空输出占位
        val output = item.output?.takeIf { it.isNotBlank() }
        ViewSectionLabel(if (output != null) "content" else "output")
        Spacer(Modifier.height(2.dp))
        if (output != null) {
            // 字节数摘要：挂在 content 标题行下，小字 tertiary
            Text(
                text = "${output.toByteArray(Charsets.UTF_8).size} bytes",
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(bottom = 2.dp),
            )
            MonoScrollBlock(output)
        } else {
            Text(
                text = "（无文本输出）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
    }
}
