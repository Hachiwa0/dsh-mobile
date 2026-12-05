package cloud.chii.dshmobile.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.data.CatalogEffort
import cloud.chii.dshmobile.data.CatalogGroup
import cloud.chii.dshmobile.data.CatalogModel
import cloud.chii.dshmobile.data.CatalogUi
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.CatalogState
import cloud.chii.dshmobile.domain.ModelSel

/**
 * 模型选择底部弹层（对标 @deepseek-ai/dsh-client-ui-model-selection ModelSelect.tsx + locales.ts zh；
 * 弹窗形态保持移动端 ModalBottomSheet，内容结构对齐原生 model→effort 两 pane）：
 *  - 模型 pane：provider 分组列表（组头 sticky 视觉加底色；'deepseek-account' 组名映射「DeepSeek 账号」，
 *    对标 provider.account），行=模型名+当前选中 check（Icons.Filled.Check，brand 色）+
 *    reasoning.efforts 非空时行尾当前推理等级文本；点行有 efforts 进推理等级 pane，无 efforts 直接回传
 *    ModelSel(provider, model, null)；
 *  - 推理等级 pane：顶部返回行「← 模型」；头部「Default」（provider default，仅当模型有 defaultEffort
 *    时插入，label 保持英文，对标 effort.providerDefault）+ efforts 全部；选中行打 check，
 *    点选回传 ModelSel(provider, model, effort 或 null)；
 *  - 搜索：>4 个模型时出现（对标 showSearch），placeholder「搜索模型…」，清除按钮（清除搜索）；
 *    匹配为名称 startsWith > contains 的稳定排名（对标 rankByName），跨组过滤但组头保留；
 *    空结果「没有匹配的模型。」，目录为空「暂无可用模型」；
 *  - 状态：CatalogState.Loading → 「正在加载模型…」；Error → 错误条 + 「重新加载」（onRetry，
 *    对标 action.reload）；提交中（selecting）行禁用 + 命中行行内 spinner（对标 pending 的 StateDot）。
 */

/** 弹层所在 pane（原生 Pane='root'|'model'|'effort' 的移动端两态：先模型列表，可下钻力度）。 */
private enum class PickerPane { Model, Effort }

/** 力度 pane 的目标模型（进 pane 时快照；provider/model 双 key 防同名 model 串组）。 */
private data class EffortTarget(val providerId: String, val model: CatalogModel) {
    val isModel: (ModelSel) -> Boolean
        get() = { it.provider == providerId && it.model == model.id }
}

/** 对外签名（ChatScreen 调用点）保持兼容；errorMessage 为可选增参（带默认值）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    catalog: CatalogUi?,
    catalogState: CatalogState,
    current: ModelSel?,
    selecting: ModelSel?,
    onSelect: (ModelSel) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    errorMessage: String? = null,
) {
    // 审查条目7：显式 containerColor/shape——M3 ModalBottomSheet 默认取 surfaceContainerHighest
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DshTheme.colors.bgLayer,
        shape = RoundedCornerShape(DshRadius.sheet),
    ) {
        ModelPickerContent(
            catalog = catalog,
            catalogState = catalogState,
            current = current,
            selecting = selecting,
            onSelect = onSelect,
            onRetry = onRetry,
            onDismiss = onDismiss,
            errorMessage = errorMessage,
        )
    }
}

/** 弹层本体：pane 状态 + 搜索词都收在这里（pane 切换时清搜索，对标原生 drill()）。 */
@Composable
internal fun ModelPickerContent(
    catalog: CatalogUi?,
    catalogState: CatalogState,
    current: ModelSel?,
    selecting: ModelSel?,
    onSelect: (ModelSel) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    errorMessage: String? = null,
) {
    var pane by remember { mutableStateOf(PickerPane.Model) }
    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<EffortTarget?>(null) }

    when (pane) {
        PickerPane.Model -> ModelPane(
            catalog = catalog,
            catalogState = catalogState,
            current = current,
            selecting = selecting,
            onRetry = onRetry,
            errorMessage = errorMessage,
            query = query,
            onQueryChange = { query = it },
            onDrill = { providerId, model ->
                query = "" // 对标原生 drill()：下钻清空搜索
                target = EffortTarget(providerId, model)
                pane = PickerPane.Effort
            },
            onSelect = onSelect,
            onDismiss = onDismiss,
        )
        PickerPane.Effort -> {
            val t = target
            if (t == null) {
                // 不应发生（Effort pane 只在 onDrill 后可达）；兜底回模型 pane
                pane = PickerPane.Model
            } else {
                EffortPane(
                    target = t,
                    current = current,
                    selecting = selecting,
                    onBack = { pane = PickerPane.Model },
                    onSelect = onSelect,
                )
            }
        }
    }
}

/** 模型 pane：标题 + 搜索 + 状态条 + provider 分组 sticky 列表（stickyHeader 为 ExperimentalFoundationApi）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ModelPane(
    catalog: CatalogUi?,
    catalogState: CatalogState,
    current: ModelSel?,
    selecting: ModelSel?,
    onRetry: () -> Unit,
    errorMessage: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    onDrill: (String, CatalogModel) -> Unit,
    onSelect: (ModelSel) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = DshTheme.colors
    val busy = selecting != null
    val totalModels = catalog?.groups?.sumOf { it.models.size } ?: 0
    val showSearch = totalModels > 4 // 对标原生 choices.length > 4
    val q = query.trim()

    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        // 原生 menu.aria 作为弹层标题（移动端无 root 两格 pane，标题即菜单名）
        Text("模型与推理等级", style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Spacer(Modifier.height(8.dp))

        if (showSearch) {
            ModelSearchField(
                query = query,
                enabled = !busy, // 原生搜索框 readOnly=busy
                onQueryChange = onQueryChange,
            )
            Spacer(Modifier.height(4.dp))
        }

        // 目录状态条：Loading →「正在加载模型…」；Error → 错误文案 +「重新加载」（对标 error strip + retry）
        if (catalogState == CatalogState.Loading || catalogState == CatalogState.Error) {
            CatalogStrip(state = catalogState, errorMessage = errorMessage, onRetry = onRetry)
            Spacer(Modifier.height(8.dp))
        }

        val groups = remember(catalog, q) { filterGroups(catalog, q) }

        when {
            // 目录缺失（未就绪）：Idle 态给 spinner；Loading/Error 已由状态条覆盖
            catalog == null && catalogState == CatalogState.Idle ->
                PickerStatusText("正在刷新模型列表…") // 审查修复 D-m9：status.loading（列表态文案）
            groups.isEmpty() && catalogState != CatalogState.Error ->
                PickerStatusText(
                    if (q.isEmpty()) "暂无可用模型" else "没有匹配的模型。", // empty.models / search.empty
                )
            else -> LazyColumn(Modifier.heightIn(max = 440.dp)) {
                for (g: CatalogGroup in groups) {
                    // provider 分组头：sticky（视觉加底色盖住滚过的行）；'DeepSeek 账号' 即组 name
                    stickyHeader(key = "g-${g.id}") {
                        GroupHeader(displayGroupName(g))
                    }
                    items(g.models, key = { "${g.id}/${it.id}" }) { m: CatalogModel ->
                        ModelRow(
                            group = g,
                            model = m,
                            current = current,
                            selecting = selecting,
                            enabled = !busy,
                            onClick = {
                                // 审查修复 D-m10：点当前已选模型 → 同值 no-op 仅关闭（对标 choose）
                                if (current != null && g.id == current.provider && m.id == current.model) {
                                    onDismiss()
                                    return@ModelRow
                                }
                                // 无 efforts 直接选中回传；有 efforts 进推理等级 pane
                                if (m.efforts.isEmpty()) onSelect(ModelSel(g.id, m.id, null))
                                else onDrill(g.id, m)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 搜索框（placeholder「搜索模型…」；有词时显示清除按钮，对标 search.clear）。 */
@Composable
private fun ModelSearchField(query: String, enabled: Boolean, onQueryChange: (String) -> Unit) {
    val c = DshTheme.colors
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
        placeholder = { Text("搜索模型…", style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = c.labelTertiary, modifier = Modifier.size(18.dp)) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "清除搜索",
                    tint = c.labelTertiary,
                    modifier = Modifier.size(18.dp).clickable(enabled = enabled) { onQueryChange("") },
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.border),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 目录状态条（Loading 细条 / Error 条带「重新加载」，对标原生 status/error strip）。 */
@Composable
private fun CatalogStrip(state: CatalogState, errorMessage: String?, onRetry: () -> Unit) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(DshRadius.sm),
        color = if (state == CatalogState.Error) c.error.copy(alpha = 0.08f) else c.accent.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            if (state == CatalogState.Loading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = c.accent)
                Spacer(Modifier.width(8.dp))
                // 对标 status.loading（列表加载态；审查修复 D-m9）
                Text("正在刷新模型列表…", style = MaterialTheme.typography.labelSmall, color = c.labelSecondary)
            } else {
                // 对标 error.action（'模型操作失败：{message}'）；移动端拿不到 message 时退化文案
                Text(
                    errorMessage?.let { "模型操作失败：$it" } ?: "目录加载失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    // 对标 action.reload
                    Text("重新加载", style = MaterialTheme.typography.labelMedium, color = c.accent)
                }
            }
        }
    }
}

/** 居中状态文本（空目录 / 无匹配 / 加载兜底）。 */
@Composable
private fun PickerStatusText(text: String) {
    Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = DshTheme.colors.labelTertiary)
    }
}

/** provider 组显示名（对标 provider.account：deepseek-account → 「DeepSeek 账号」，其余用 wire name）。 */
private fun displayGroupName(g: CatalogGroup): String =
    if (g.id == "deepseek-account") "DeepSeek 账号" else g.name

/** sticky 组头（底色随弹层 bgLayer，盖住滚过的行，对标原生 pinned 组头背景）。 */
@Composable
private fun GroupHeader(name: String) {
    val c = DshTheme.colors
    Box(Modifier.fillMaxWidth().background(c.bgLayer)) {
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            color = c.labelTertiary,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
        )
    }
}

/** 模型行：名称 + 行尾当前推理等级文本 + 当前选中 check（brand 色）；提交中命中行显示 spinner。 */
@Composable
private fun ModelRow(
    group: CatalogGroup,
    model: CatalogModel,
    current: ModelSel?,
    selecting: ModelSel?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = DshTheme.colors
    val isCurrent = current?.provider == group.id && current.model == model.id
    val isSelecting = selecting != null && selecting.provider == group.id && selecting.model == model.id
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            model.name,
            style = MaterialTheme.typography.bodyLarge,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSelecting) {
            // 提交中：勾 → 行内 spinner（对标 pending StateDot）
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
        } else {
            if (model.efforts.isNotEmpty()) {
                val tail = rowEffortLabel(model, current.takeIf { isCurrent })
                if (tail.isNotEmpty()) {
                    Text(
                        tail,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
            if (isCurrent) {
                Icon(Icons.Filled.Check, contentDescription = "当前模型", tint = c.brand, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** 行尾推理等级文本（审查修复 D-m11：严格对标——仅当前模型显示生效档位，其余行不显示）。 */
private fun rowEffortLabel(model: CatalogModel, current: ModelSel?): String {
    if (current == null || current.model != model.id) return ""
    val nameOf: (String) -> String = { id -> model.efforts.find { it.id == id }?.name ?: id }
    // 勾选落点同 EffortPane：current.effort ?: defaultEffort（无 default 时 null→"Default"）
    return current.effort?.let(nameOf) ?: model.defaultEffort?.let(nameOf) ?: "Default"
}

/** 目录过滤 + 去重；搜索为空返回全目录（组头保留，空组剔除）。 */
private fun filterGroups(catalog: CatalogUi?, q: String): List<CatalogGroup> {
    val base = catalog?.groups.orEmpty()
        .distinctBy { it.id } // 审查条目7：重复 groupId 会让 LazyColumn key 冲突
        .map { g -> g.copy(models = g.models.distinctBy { it.id }) }
    if (q.isEmpty()) return base
    return base.mapNotNull { g ->
        val hit = rankModels(g.models, q)
        if (hit.isEmpty()) null else g.copy(models = hit)
    }
}

/**
 * 名称搜索排名（对标原生 rankByName：前缀 > 有序子序列（大小写不敏感，"gl4"能中
 * "glm-4"）> 不过滤；同名次内保持目录顺序；组头仍显示，由 filterGroups 负责剔除空组）。
 */
private fun rankModels(models: List<CatalogModel>, q: String): List<CatalogModel> {
    val nq = q.lowercase()
    return models.mapNotNull { m ->
        val n = m.name.lowercase()
        val rank = when {
            n.startsWith(nq) -> 0
            n.contains(nq) -> 1
            isSubsequence(nq, n) -> 2
            else -> return@mapNotNull null
        }
        rank to m
    }
        .sortedBy { it.first } // Kotlin sortedBy 稳定：同名次保目录序
        .map { it.second }
}

/** 有序子序列匹配（"gl4" 中 "glm-4"）：query 每个字符按序出现在 name 中即命中。 */
private fun isSubsequence(q: String, name: String): Boolean {
    if (q.isEmpty()) return true
    var i = 0
    for (ch in name) {
        if (ch == q[i]) {
            i++
            if (i == q.length) return true
        }
    }
    return false
}

/**
 * 推理等级 pane：顶部返回行「← 模型」+「推理等级」标题；头部「Default」行（仅当模型**无**
 * defaultEffort 时插入——原生 ModelSelect.tsx:141-143 口径，表示"无偏好"；有默认值时
 * 勾选落点 effectiveEffort = current.effort ?: defaultEffort）+ efforts 全部；选中行打 check，
 * 提交中命中行显示 spinner；点选回传 ModelSel(provider, model, effort 或 null)。
 * 同值再点 → 仅返回不重复提交（对标 choose/chooseEffort 同值 no-op）。
 */
@Composable
private fun EffortPane(
    target: EffortTarget,
    current: ModelSel?,
    selecting: ModelSel?,
    onBack: () -> Unit,
    onSelect: (ModelSel) -> Unit,
) {
    val c = DshTheme.colors
    val busy = selecting != null
    val m = target.model
    val isCurrentModel = current != null && target.isModel(current)
    // 审查修复 B2：勾选落点=effectiveEffort（当前模型的 effort，缺省落 defaultEffort 档；
    // 仅当模型无 defaultEffort 时 null 才勾 Default 行）
    val effectiveEffort = current?.takeIf { isCurrentModel }?.effort ?: m.defaultEffort

    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy, onClick = onBack)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("← 模型", style = MaterialTheme.typography.labelMedium, color = c.labelSecondary)
        }
        Text("推理等级", style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Spacer(Modifier.height(8.dp))

        // 同值 no-op：当前已生效的档位再点只返回（对标 ModelSelect chooseEffort）
        val settle: (String?) -> Unit = { effort ->
            if (isCurrentModel && current?.effort == effort) onBack()
            else onSelect(ModelSel(target.providerId, m.id, effort))
        }

        LazyColumn(Modifier.heightIn(max = 440.dp)) {
            // 头部 Default（provider default）：仅当模型【无】defaultEffort 时插入（原生 141-143）
            if (m.defaultEffort == null) {
                item(key = "effort-default") {
                    EffortRow(
                        label = "Default", // effort.providerDefault，保持英文
                        checked = effectiveEffort == null,
                        spinning = selecting != null && target.isModel(selecting) && selecting.effort == null,
                        enabled = !busy,
                        onClick = { settle(null) },
                    )
                }
            }
            items(m.efforts, key = { it.id }) { e: CatalogEffort ->
                EffortRow(
                    label = e.name,
                    checked = effectiveEffort == e.id,
                    spinning = selecting != null && target.isModel(selecting) && selecting.effort == e.id,
                    enabled = !busy,
                    onClick = { settle(e.id) },
                )
            }
        }
    }
}

/** 力度行：label + 选中 check（brand 色）；提交中命中行行内 spinner（对标 pending StateDot）。 */
@Composable
private fun EffortRow(
    label: String,
    checked: Boolean,
    spinning: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = DshTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (spinning) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
        } else if (checked) {
            Icon(Icons.Filled.Check, contentDescription = "当前推理等级", tint = c.brand, modifier = Modifier.size(18.dp))
        }
    }
}
