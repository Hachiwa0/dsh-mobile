package cloud.chii.dshmobile.feature.glm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.design.DshTheme

/**
 * T5.1（决策 D-GLM）：实验功能设置对话框（设置入口，替代原 SessionDrawer 底部「GLM Key」行）。
 *  - 「GLM 额度（实验功能）」开关：默认关闭；打开时刻起恢复读取 glm-key.json（文件存在则回读）并刷新额度；
 *  - 开关打开后才在本对话框内出现 GLM Key 输入与额度摘要；主界面（StatsDock 胶囊）仅开关开启时显示；
 *  - 不删除 filesDir/glm-key.json（用户数据），视觉沿用现有 AlertDialog 风格。
 */
@Composable
internal fun GlmExperimentDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val c = DshTheme.colors
    val enabled by vm.glmExperimentEnabled.collectAsStateWithLifecycle()
    val glmKey by vm.glmKey.collectAsStateWithLifecycle()
    val quota by vm.glmQuota.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("实验功能", color = c.labelPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 开关行：「GLM 额度（实验功能）」，默认关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("GLM 额度（实验功能）", style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                        Text(
                            "第三方凭证风险自负；仅保存在本机（filesDir/glm-key.json）。",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelTertiary,
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { vm.setGlmExperimentEnabled(it) },
                    )
                }

                // 开关打开后才出现：GLM Key 输入 + 额度摘要
                if (enabled) {
                    GlmKeyField(
                        initial = glmKey,
                        onSave = { vm.setGlmKey(it) },
                    )
                    quota?.let { q ->
                        Text(
                            buildString {
                                q.winUsedPct?.let { append("5小时窗口 已用 ${it.toInt()}%") }
                                q.winRemainingText?.let { if (isNotEmpty()) append(" · "); append("剩余 $it") }
                                q.creditRemainingText?.let { if (isNotEmpty()) append(" · "); append("积分 $it") }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = c.labelSecondary,
                        )
                    } ?: Text("额度：—（设置 Key 后自动刷新）", style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成", color = c.brandPrimary) }
        },
        containerColor = c.bgLayer,
    )
}

/** GLM Key 输入（原 SessionDrawer.GlmKeyDialog 原样搬移，保存即时生效）。 */
@Composable
private fun GlmKeyField(initial: String, onSave: (String) -> Unit) {
    val c = DshTheme.colors
    var text by remember(initial) { mutableStateOf(initial) }
    // 审查修复 Minor11：key 明文可被旁人窥屏——默认遮蔽 + 可见性切换
    var showKey by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        imageVector = if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showKey) "隐藏" else "显示",
                        tint = c.labelSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            placeholder = { Text("粘贴 GLM API Key", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                cursorColor = c.brandPrimary,
                focusedBorderColor = c.brandPrimary,
                unfocusedBorderColor = c.border,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = { onSave(text.trim()) }) { Text("保存", color = c.brandPrimary) }
        }
    }
}
