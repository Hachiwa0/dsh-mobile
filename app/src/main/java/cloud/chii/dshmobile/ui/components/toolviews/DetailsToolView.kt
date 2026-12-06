package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.9：details 通用详情视图（原生参照 toolviews/details-row.tsx +
 * control-details-model.ts / details-card-model.ts 的通用形态）。覆盖剩余约 40
 * 个工具名（subagent / job / schedule / team / goal / workflow / office /
 * terminal / agent 交互系列等）：从 arguments + meta 提取标量字段，渲染成
 * label+值对键值表（跳过嵌套对象 / 数组 / 超长值），比 GenericToolCard 的
 * 原样 JSON 直出更结构化。无标量字段时降级为 output 截断正文（见
 * detailsSummary 的 body 兜底）。
 * 原生对 list_agents / job_list / terminal_* / schedule_* 等有逐工具的实体列表
 * 卡（badge + 分组字段），手机端本阶段统一收敛为键值表形态，逐工具定制归后续。
 * 收起态单行由 ToolResultRow 统一维护，本视图只画展开区。
 */

/** 键值一行：label（tertiary、等宽）+ 值（primary、等宽、单行截断）。 */
@Composable
private fun DetailFieldRow(field: DetailField) {
    val c = DshTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 3.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = field.label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = c.labelTertiary,
        )
        Text(
            text = field.value,
            style = toolMonoStyle(),
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** 详情视图正文：ToolResultRow 分派处调用（与 BashToolViewBody 同形态）。 */
@Composable
fun DetailsToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：arguments / meta / output 不变时不重复计算
    val summary = remember(item.name, item.arguments, item.meta, item.output) {
        detailsSummary(item.name, item.arguments, item.meta, item.output)
    }
    Column(modifier.fillMaxWidth()) {
        // 标题行：description / objective / path 等主打字段（可缺）
        summary.title?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        // 键值表（跳过超长 / 嵌套后的标量字段）
        summary.fields.forEach { DetailFieldRow(it) }
        // 正文兜底：无标量字段时 output 截断形态（等宽块，同 Generic 形态但限 400 字）
        summary.body?.let { body ->
            MonoScrollBlock(body)
        }
        // 全空（连正文都没有）：不渲染任何内容——外层已有工具名单行兜底观感
        if (summary.isEmpty) {
            Text(
                text = "（无详情）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
    }
}
