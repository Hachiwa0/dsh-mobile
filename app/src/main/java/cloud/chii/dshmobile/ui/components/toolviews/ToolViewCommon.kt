package cloud.chii.dshmobile.ui.components.toolviews

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme

/**
 * 阶段 2 工具视图共享小件（任务 2.2-2.4 共用）：胶囊、等宽输出块。
 * 视觉对齐现有设计语言：c.* 语义色 + DshRadius.pill 胶囊圆角 +
 * `bodySmall.copy(fontFamily = Monospace)` 的既有等宽写法（Messages.kt 同款）。
 */

/** 工具视图内的等宽文本样式：与 Messages.kt 展开区同一写法（bodySmall + Monospace）。 */
@Composable
internal fun toolMonoStyle() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

/**
 * 状态胶囊：半透明底 + 同色文字（退出码 / +N / −N 共用）。
 * [tone] 传语义色（success 绿 / error 红 / warn 黄），底色取同色低透明度。
 */
@Composable
internal fun StatPill(label: String, tone: Color, modifier: Modifier = Modifier) {
    Surface(
        color = tone.copy(alpha = 0.14f),
        contentColor = tone,
        shape = RoundedCornerShape(DshRadius.pill),
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = tone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
        )
    }
}

/**
 * 等宽输出块：限高 220dp 可滚动（与 Messages.kt output 小节同一上限），
 * 长输出不撑爆屏幕；调用方决定是否传入自定义着色行。
 */
@Composable
internal fun MonoScrollBlock(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = toolMonoStyle(),
        color = DshTheme.colors.labelPrimary,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .verticalScroll(rememberScrollState()),
    )
}

// 供 MonoScrollBlock 使用的基础行间距（Row 内元素间距统一 6dp，同 Messages.kt 头部行）。
@Composable
internal fun PillRowSpacing() = Spacer(Modifier.width(6.dp))

/** 视图内小节标题：labelSmall + tertiary（与 DetailSection 的 label 同款，但不可复制）。 */
@Composable
internal fun ViewSectionLabel(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = DshTheme.colors.labelTertiary,
    )
}

/** 胶囊行容器：垂直居中 + 统一间距（退出码 / 增删统计行共用形态）。 */
@Composable
internal fun PillRow(content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { content() }
}
