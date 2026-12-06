package cloud.chii.dshmobile.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 任务 3.5 / 风险预案「先抽 ComposerStack 容器」（横切）：composer 上方的栈式 dock 容器。
 *
 * 各 slot 用 @Composable lambda 传参：本卡先挂 queueDock 一个 slot；todo/goal slot 留空位
 * 给后续卡。栈顺序固定为 Todo → Goal → Queue（对齐原生 composer 上方 dock 顺序预留）。
 * 空 slot 传 `{}`（默认）即不渲染任何内容，容器自身不产生间距。
 */
@Composable
fun ComposerStack(
    todoDock: @Composable () -> Unit = {},
    goalBar: @Composable () -> Unit = {},
    queueDock: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        todoDock()
        goalBar()
        queueDock()
    }
}
