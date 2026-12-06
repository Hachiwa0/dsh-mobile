package cloud.chii.dshmobile.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cloud.chii.dshmobile.design.DshRadius
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.QuestionAnswer
import cloud.chii.dshmobile.domain.QuestionView
import cloud.chii.dshmobile.domain.buildAnswersJson
import cloud.chii.dshmobile.store.PlanReviewLabels
import cloud.chii.dshmobile.store.QuestionDraftStore
import cloud.chii.dshmobile.store.allQuestionsCompleted
import cloud.chii.dshmobile.store.answerBatchOf
import cloud.chii.dshmobile.store.planTitleOf
import cloud.chii.dshmobile.store.questionCompleted
import kotlinx.serialization.json.JsonObject

// ============================================================================
// 纯 UI 辅助（评审卡标题截断等）
// ============================================================================

// ============================================================================
// QuestionComposer（任务 3.7「追问 composer 接管」升级，替代旧 QuestionCard 行内卡）
// ============================================================================

/**
 * 追问 composer（任务 3.7；原生参照 dsh-client-ui-user-questions 的 QuestionComposer/
 * QuestionCard/draft-store；形态对齐任务 3.6 审批卡 = 全屏 bottom sheet）：
 *
 * 交互清单（对照原生 QuestionComposer.tsx 照实落地）：
 *  - 多问题逐个作答：一次显示一题 + 进度点（当前题实心、已完成勾色、未答灰点）；
 *  - 选项单选 RadioButton / 多选 Checkbox（multiSelect）+ 每题「其他」自定义文本输入；
 *  - 跳过：显式标记 skipped（原生跳过题应答 = {id, selected:[]}）并进入下一题；
 *  - 批量提交：全部题 answered||skipped（原生 completed 口径）才可提交，一次提交整批；
 *  - 草稿持久：进程内 QuestionDraftStore（原生为持久化 store，安卓按内存简化登记），
 *    切会话/切屏回来逐字不丢；提交/取消成功后清草稿；
 *  - 倒计时：$events waterfall 载荷只有 wait.timed 布尔（无剩余毫秒），照实简化为
 *    「限时提问」徽标 + 说明文案（超时后仍可作答提交）；聚焦暂停倒计时显示不适用
 *    （无 deadline 数值可暂停），登记为 COVERAGE 简化；
 *  - 快捷键：Enter（硬件键盘，无修饰键）= 可提交时提交、否则下一题；IME Done 同语义；
 *    sheet 内 onPreviewKeyEvent 拦截，IME 合成键（keyCode=0/重复键）不误触（口径同 3.6）；
 *  - 计划评审并入（任务 3.4 第 3 点，见 PlanReviewLabels 注释）：单问题
 *    intent=plan-review 时顶部呈「计划评审条」——计划全文卡 + 接受（approve label）/拒绝
 *    （decline label）/忽略（cancel wire）三动词，wire 严格对照原生 PlanReviewPanel。
 *
 * 关闭语义：ModalBottomSheet onDismissRequest（返回键/下拉/遮罩）= 取消 wire
 * （cancelQuestions：rejected 式应答释放 Host waterfall，挂在原地会让 agent 永久等待）。
 * 提交中整卡禁用；失败由 InteractionStore 回滚（卡片保留可再点）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuestionComposer(
    eventId: String,
    questions: List<QuestionView>,
    busy: Boolean,
    onSubmit: (answersJson: JsonObject) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier, // 兼容旧调用点（sheet 形态下不参与布局）
    planReview: PlanReviewLabels? = null, // 非空 = 计划评审卡（3.4 并入 3.7 的呈现）
    timedWait: Boolean = false, // 载荷 wait.timed=true（限时提问徽标）
) {
    val c = DshTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // ---- 草稿（QuestionDraftStore 内存持久：切会话/切屏不丢；提交/取消后由调用方清）----
    // mutableStateOf 包一层：save 写 store 的同时驱动 sheet 内 UI 重组
    var draft by remember(eventId) {
        mutableStateOf(QuestionDraftStore.draft(eventId) ?: QuestionDraftStore.Draft())
    }
    val save: (QuestionDraftStore.Draft) -> Unit = { d ->
        draft = d
        QuestionDraftStore.put(eventId, d)
    }

    // 可提交闸：全部题 answered||skipped（原生 completed 口径）；busy 期间禁用
    val canSubmit = !busy && allQuestionsCompleted(questions, draft)

    ModalBottomSheet(
        onDismissRequest = {
            // 返回键/下拉/遮罩 = 取消 wire（与旧 QuestionCard「取消」同语义，见类注释）
            if (!busy) onCancel()
        },
        sheetState = sheetState,
        containerColor = c.bgLayer,
        shape = RoundedCornerShape(topStart = DshRadius.sheet, topEnd = DshRadius.sheet),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { e ->
                    // 快捷键 Enter = 可提交时提交 / 否则下一题（仅硬件键；IME 走 Done action）
                    if (e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent false
                    if (!e.nativeKeyEvent.hasNoModifiers()) return@onPreviewKeyEvent false
                    if (e.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_ENTER && e.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        return@onPreviewKeyEvent false
                    }
                    val q = questions.getOrNull(draft.index) ?: return@onPreviewKeyEvent false
                    when {
                        canSubmit -> {
                            submitDrafts(questions, draft, onSubmit)
                            true
                        }
                        questionCompleted(draft, q) && draft.index < questions.lastIndex -> {
                            save(draft.copy(index = draft.index + 1))
                            true
                        }
                        else -> false
                    }
                }
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // ---- 头行：状态点 + 标题 + 限时徽标 + 进度点 ----
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.accent))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (planReview != null) "计划评审 · 待确认" else "需要你的回答",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                if (timedWait) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "限时提问",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.warn,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DshRadius.pill))
                            .background(c.warn.copy(alpha = 0.1f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (questions.size > 1) ProgressDots(questions, draft)
            }
            if (timedWait) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "限时提问：倒计时到期后仍可作答并提交",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                )
            }

            // ---- 计划评审条（3.4 并入 3.7）：计划全文卡 + 三动词评审条 ----
            if (planReview != null && questions.size == 1) {
                val q = questions.first()
                Spacer(Modifier.height(10.dp))
                PlanReviewCard(title = planTitleOf(q.detail.orEmpty()), planMarkdown = q.detail.orEmpty())
                Spacer(Modifier.height(10.dp))
                PlanReviewActions(
                    busy = busy,
                    labels = planReview,
                    onDecide = { label ->
                        // 接受/拒绝 wire：{answers:[{id, selected:[label 原文]}]}（按名不按序）
                        onSubmit(buildAnswersJson(listOf(QuestionAnswer(id = q.id, selected = listOf(label)))))
                    },
                    onIgnore = onCancel, // 忽略 = cancel wire（安卓无工具行重开入口，见类注释）
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "或在下方补充意见后提交（跳过视为保留意见）",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                )
            }

            // ---- 逐题作答区 ----
            val q = questions.getOrNull(draft.index)
            if (q != null) {
                Spacer(Modifier.height(10.dp))
                q.header?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                    Spacer(Modifier.height(4.dp))
                }
                if (planReview == null) {
                    // 评审卡正文已在 PlanReviewCard 呈现全文，通用区只补题干
                    Text(
                        q.question,
                        style = MaterialTheme.typography.titleMedium,
                        color = c.labelPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    q.detail?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                    }
                } else {
                    Text(
                        q.question,
                        style = MaterialTheme.typography.titleSmall,
                        color = c.labelPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 选项：单选 RadioButton / 多选 Checkbox
                if (q.options.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    for (opt in q.options) {
                        val checked = opt.label in (draft.selected[q.id] ?: emptySet())
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            if (q.multiSelect) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        if (!busy) {
                                            val next = (draft.selected[q.id] ?: emptySet()).let { cur ->
                                                if (on) cur + opt.label else cur - opt.label
                                            }
                                            save(draft.copy(selected = draft.selected + (q.id to next), skipped = draft.skipped - q.id))
                                        }
                                    },
                                    enabled = !busy,
                                )
                            } else {
                                RadioButton(
                                    selected = checked,
                                    onClick = {
                                        if (!busy) save(
                                            draft.copy(
                                                selected = draft.selected + (q.id to setOf(opt.label)),
                                                skipped = draft.skipped - q.id,
                                            ),
                                        )
                                    },
                                    enabled = !busy,
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    opt.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.labelPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                opt.description?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                                }
                            }
                        }
                    }
                }

                // custom 自由输入（IME Done = 可提交提交 / 已答下一题，与硬件 Enter 同语义）
                Spacer(Modifier.height(8.dp))
                val customText = draft.customs[q.id].orEmpty()
                OutlinedTextField(
                    value = customText,
                    onValueChange = { v ->
                        if (!busy) save(draft.copy(customs = draft.customs + (q.id to v), skipped = draft.skipped - q.id))
                    },
                    enabled = !busy,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.labelPrimary),
                    placeholder = { Text("其他：补充说明（可选）", style = MaterialTheme.typography.bodySmall, color = c.labelTertiary) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.border,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        when {
                            canSubmit -> submitDrafts(questions, draft, onSubmit)
                            questionCompleted(draft, q) && draft.index < questions.lastIndex ->
                                save(draft.copy(index = draft.index + 1))
                        }
                    }),
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(10.dp))
            // ---- 动作行：跳过 / 上一题 / 下一题·提交 ----
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (q != null && q.id !in draft.skipped) {
                    OutlinedButton(
                        onClick = {
                            // 跳过 = 显式标记（应答 {id, selected:[]}）并进入下一题
                            val nextSkipped = draft.skipped + q.id
                            val nextIndex = if (draft.index < questions.lastIndex) draft.index + 1 else draft.index
                            save(draft.copy(skipped = nextSkipped, index = nextIndex))
                        },
                        enabled = !busy,
                    ) { Text("跳过", style = MaterialTheme.typography.labelLarge, color = c.labelSecondary) }
                }
                if (draft.index > 0) {
                    OutlinedButton(
                        onClick = { save(draft.copy(index = draft.index - 1)) },
                        enabled = !busy,
                    ) { Text("上一题", style = MaterialTheme.typography.labelLarge, color = c.labelSecondary) }
                }
                if (draft.index < questions.lastIndex) {
                    // 下一题闸：本题已完成（原生 next 需 answered||skipped）
                    Button(
                        onClick = { save(draft.copy(index = draft.index + 1)) },
                        enabled = !busy && q != null && questionCompleted(draft, q),
                        colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                        modifier = Modifier.weight(1f),
                    ) { Text("下一题", style = MaterialTheme.typography.labelLarge) }
                } else {
                    Button(
                        onClick = { submitDrafts(questions, draft, onSubmit) },
                        enabled = canSubmit,
                        colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (busy) "提交中…" else "提交", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 整批提交（草稿 → wire JSON）：submitDrafts 纯化入口，草稿清除由调用方（ChatScreen）处理。 */
private fun submitDrafts(
    questions: List<QuestionView>,
    draft: QuestionDraftStore.Draft,
    onSubmit: (JsonObject) -> Unit,
) {
    onSubmit(buildAnswersJson(answerBatchOf(questions, draft)))
}

/** 进度点行（多问题逐个作答）：当前题实心 accent、已完成 done、未答灰点。 */
@Composable
private fun ProgressDots(questions: List<QuestionView>, draft: QuestionDraftStore.Draft) {
    val c = DshTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        questions.forEachIndexed { i, qq ->
            val color = when {
                i == draft.index -> c.accent
                questionCompleted(draft, qq) -> c.done
                else -> c.labelTertiary
            }
            Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "${draft.index + 1}/${questions.size}",
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
    }
}

/** 计划全文卡（评审条）：首 # 标题做卡题 + markdown 正文（等宽回退不必要，直接正文渲染）。 */
@Composable
private fun PlanReviewCard(title: String?, planMarkdown: String) {
    val c = DshTheme.colors
    Surface(
        shape = RoundedCornerShape(DshRadius.card),
        color = c.bgBase,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = title ?: "执行计划",
                style = MaterialTheme.typography.titleSmall,
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = planMarkdown,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 10,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 评审条三动词：接受（approve）/ 拒绝（decline，无该选项则不渲染）/ 忽略（cancel wire）。 */
@Composable
private fun PlanReviewActions(
    busy: Boolean,
    labels: PlanReviewLabels,
    onDecide: (label: String) -> Unit,
    onIgnore: () -> Unit,
) {
    val c = DshTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onIgnore, enabled = !busy) {
            Text("忽略", style = MaterialTheme.typography.labelLarge, color = c.labelSecondary)
        }
        labels.decline?.let { decline ->
            OutlinedButton(onClick = { onDecide(decline) }, enabled = !busy) {
                Text("拒绝", style = MaterialTheme.typography.labelLarge, color = c.error)
            }
        }
        Button(
            onClick = { onDecide(labels.approve) },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = c.brandPrimary, contentColor = c.onBrandPrimary),
            modifier = Modifier.weight(1f),
        ) { Text("接受", style = MaterialTheme.typography.labelLarge) }
    }
}
