package cloud.chii.dshmobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.AppViewModel
import cloud.chii.dshmobile.data.PairResult
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.share.NativeIntegrations

/**
 * 配对页：网关地址 + 令牌 → GET /?t= 换 dg_token 并验证。
 * U11 深链：`dsh://pair?t=…`（或带 ?u= 完整直连 URL）冷启动未配对时自动填入并触发配对；
 * 手动粘贴保留为兜底（地址缺失时只回填令牌并提示）。
 */
@Composable
fun PairScreen(
    vm: AppViewModel,
    deepLink: NativeIntegrations.PairDeepLink? = null,
    modifier: Modifier = Modifier,
) {
    val c = DshTheme.colors
    var url by remember { mutableStateOf(vm.gateway?.baseUrl ?: "") }
    var token by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PairResult?>(null) }
    var busy by remember { mutableStateOf(false) }

    // U11：深链自动填入并配对；拿不到网关地址时仅回填令牌，手动补地址（旧粘贴流程）兜底
    androidx.compose.runtime.LaunchedEffect(deepLink) {
        if (deepLink == null) return@LaunchedEffect
        deepLink.url?.let { url = it }
        deepLink.token?.let { token = it }
        if (busy) return@LaunchedEffect
        if (url.isNotBlank() && (token.isNotBlank() || url.contains("t="))) {
            busy = true
            result = null
            vm.pair(url, token) { r ->
                result = r
                busy = false
            }
        } else if (token.isNotBlank()) {
            result = PairResult(false, "已自动填入令牌，请补 DSH 地址后点击配对")
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "连接 DSH",
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "粘贴 DSH 启动输出的完整 URL（http://…/?t=…，直连）；或分填地址+面板「配对」令牌（经网关）。",
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("DSH 地址") },
            placeholder = { Text("http://127.0.0.1:3080/?t=…", maxLines = 1) },
            singleLine = true,
            shape = RoundedCornerShape(DshRadius.sm),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = c.accent,
                unfocusedBorderColor = c.borderStrong,
                focusedTextColor = c.labelPrimary,
                unfocusedTextColor = c.labelPrimary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("配对令牌") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(DshRadius.sm),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = c.accent,
                unfocusedBorderColor = c.borderStrong,
                focusedTextColor = c.labelPrimary,
                unfocusedTextColor = c.labelPrimary,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                busy = true
                result = null
                vm.pair(url, token) { r ->
                    result = r
                    busy = false
                }
            },
            // T4.2 自动识别：完整启动 URL（含 ?t=）可单独直连；分开填时须有令牌
            enabled = !busy && url.isNotBlank() && (token.isNotBlank() || url.contains("t=")),
            shape = RoundedCornerShape(DshRadius.sm),
            colors = ButtonDefaults.buttonColors(
                containerColor = c.brandPrimary,
                contentColor = c.onBrandPrimary,
            ),
            modifier = Modifier.fillMaxWidth().height(44.dp),
        ) {
            Text(if (busy) "配对中…" else "配对并进入")
        }
        result?.let {
            Spacer(Modifier.height(12.dp))
            Text(
                it.message,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = if (it.ok) c.success else c.error,
            )
        }
    }
}
