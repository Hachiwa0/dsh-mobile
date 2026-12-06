package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.model.ChatItem

/**
 * 任务 2.2：bash 专用视图（原生参照 toolviews/bash-sample.tsx + models/terminal-card-model.ts）。
 * 展开区三段：
 *  1. 命令行：arguments.command，等宽、最多 2 行截断（原生收起态展示 description/summary，
 *     手机端展开区直接给完整命令的截断形态）；
 *  2. 退出码胶囊：只有非零 / 信号 / 明确缺失才出现（原生 terminalExitLabel 同口径），
 *     数据来自 output 尾部标记行或 meta 防御读取（见 ToolViewData.kt 头注释）；
 *  3. 净输出：剥掉尾部标记后的等宽输出，限高可滚动。
 * 收起态单行（图标 + 工具名 + 摘要）由 ToolResultRow 统一维护，本视图只画展开区。
 */
@Composable
fun BashToolViewBody(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 解析是纯函数：output / meta 不变时不重复计算
    val exitInfo = remember(item.output, item.meta) { parseBashExit(item.output, item.meta) }
    Column(modifier.fillMaxWidth()) {
        // 1. 命令行（截断展示）：无 arguments 或无 command 字段时整段隐藏（防御式）
        bashCommand(item.arguments)?.let { cmd ->
            ViewSectionLabel("command")
            Spacer(Modifier.height(2.dp))
            Text(
                text = cmd,
                style = toolMonoStyle(),
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
        }
        // 2. 退出码胶囊：非零 / 信号 / 缺失才出现；成功（0 或无法判定）不出
        val exit = exitInfo.exit
        if (exit.needsCapsule()) {
            PillRow {
                StatPill(
                    label = when (exit) {
                        is ToolExit.Signal -> "signal: ${exit.name}"
                        is ToolExit.Code -> "exit code: ${exit.code}"
                        is ToolExit.Missing -> "exit code: 缺失"
                        null -> ""
                    },
                    tone = c.error,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        // 3. 净输出（剥掉尾部标记）：空输出给占位，避免展开后一片空白
        val output = exitInfo.output.takeIf { it.isNotBlank() }
        ViewSectionLabel("output")
        Spacer(Modifier.height(2.dp))
        if (output != null) {
            MonoScrollBlock(output)
        } else {
            Text(
                text = "（无输出）",
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
    }
}
