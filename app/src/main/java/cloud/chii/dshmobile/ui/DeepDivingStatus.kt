package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshLayout
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.ui.components.RunningWhale
import cloud.chii.dshmobile.ui.components.ShimmerText
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 「深度求索中」运行计时行（反馈修复卡 A，对标原生 RunningStatus.tsx）：
 * 原生文档头明写 "Running Turn clock isolated from the transcript's render cycle"——
 * 本组件是与消息渲染完全解耦的独立计时器：
 *  - 入参只有 startTimeMs（回合开始时刻，epoch ms）；组件内部自持 now（LaunchedEffect
 *    每秒步进本地 state），**不订阅任何消息/流式状态**——消息链（items/tail/drainTick）
 *    怎么重组都不重启、不重置计时逻辑；
 *  - 挂载条件只看「会话运行中」（宿主在消息列表尾部固定槽位按 running 挂载，tail 为空
 *    也显示）；startTimeMs 由宿主在 running 翻转时捕获一次，同一回合内恒定；
 *  - 视觉：0.5dp 分隔线 + 28dp 行（鲸鱼 14dp 染深潜蓝 + 6dp + shimmer 文本），
 *    文案「深度求索中，用时 3分34秒 ···」（≥1s 追加，tnum 等宽数字）。
 */
@Composable
fun DeepDivingStatusRow(startTimeMs: Long, modifier: Modifier = Modifier) {
    val c = DshTheme.colors
    // 独立时钟：只依赖 startTimeMs；文本每秒跳动经本组件自身重组，不影响宿主
    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(startTimeMs) {
        while (isActive) {
            delay(1000)
            elapsedSeconds = (System.currentTimeMillis() - startTimeMs) / 1000
        }
    }
    Column(modifier.fillMaxWidth()) {
        // 0.5px 分隔线（ChatView.module.css color-mix border 75% 的近似）
        Box(
            Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        )
        Spacer(Modifier.height(4.dp))
        // 原生：转录容器 padding = 16px 横向 + --dsh-composer-side-clearance
        // （窄屏 8px）→ 左右各 24px（ChatView.module.css:32）；鲸鱼在 16×16 居中盒内，
        // 与上方进程行图标的左边缘严格对齐。此前本行没有横向 padding，鲸鱼贴在屏幕左沿。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = DshLayout.CONTENT_HORIZONTAL),
        ) {
            // 原生 .leading：16×16 居中盒，内部 glyph 14×14（ChatGroupSeat.module.css:33-41）
            Box(Modifier.size(DshLayout.LEADING_BOX), contentAlignment = Alignment.Center) {
                // 原生鲸鱼图标 14px，染深潜蓝
                RunningWhale(color = c.deepDiving)
            }
            Spacer(Modifier.width(DshLayout.LEADING_GAP))
            ShimmerText(
                // 原生文案口径：≥1s 追加「，用时 X」，分+秒制（3分34秒），结尾省略号
                text = "深度求索中" + if (elapsedSeconds >= 1) "，用时 ${formatElapsed(elapsedSeconds)} ···" else "",
                base = c.deepDiving,
                highlight = c.deepDivingShimmer,
                active = true,
                style = MaterialTheme.typography.labelSmall.copy(
                    // tabular-nums：用时数字每秒跳动时宽度不变
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** B6 计时格式化：h/m/s 三段（3分34秒；不足 1 分只给秒；超 1 小时带「时」段）。 */
internal fun formatElapsed(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val sec = totalSeconds % 60
    return buildString {
        if (h > 0) append("${h}时")
        if (h > 0 || m > 0) append("${m}分")
        append("${sec}秒")
    }
}
