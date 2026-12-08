package cloud.chii.dshmobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.R
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.SubagentChipState

internal fun presetHeaderLabel(id: String?): String? = when (val value = id?.takeUnless { it.isBlank() }) {
    "standard" -> "标准模式"
    else -> value
}

/** Session title plus reported host metadata. The composition is read-only. */
@Composable
internal fun ChatHeaderTitle(
    title: String?,
    hostPreset: String?,
    subagents: SubagentChipState?,
    onOpenSubagents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    val mode = presetHeaderLabel(hostPreset)
    Column(modifier) {
        Text(title?.ifBlank { null } ?: "会话", color = c.labelPrimary, fontSize = 14.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (mode != null || subagents != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (mode != null) {
                    Text(mode, Modifier.weight(1f, fill = false), color = c.labelSecondary, fontSize = 11.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (subagents != null) {
                    val color = if (subagents.running > 0) c.brand else c.labelSecondary
                    Row(
                        Modifier.clickable(role = Role.Button, onClick = onOpenSubagents),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_dsh_users), "子智能体", Modifier.size(13.dp), tint = color)
                        Text(subagents.total.toString(), color = color, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
