package cloud.chii.dshmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cloud.chii.dshmobile.design.DshTheme
import cloud.chii.dshmobile.domain.StopConfirmGate
import cloud.chii.dshmobile.store.ScheduleDraft
import cloud.chii.dshmobile.store.ScheduleFreq
import cloud.chii.dshmobile.store.ScheduleRules
import cloud.chii.dshmobile.store.ScheduleStore
import cloud.chii.dshmobile.store.ScheduleTask
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 任务 4.5「定时任务」底部抽屉（对标 dsh-client-ui-schedule SessionScheduleCatalog 的
 * 手机端形态；入口在会话顶栏动作槽，与 4.4 jobs 同款）。
 *  - 列表行：标题 + 下个触发时间 + 规则摘要 + 生命周期状态；
 *  - 行操作：编辑（点行）/ 立即运行（schedule/run，仅 active）/ 删除（两次点击确认）；
 *  - 新建/编辑：简化四档编辑器（一次/每天/每周/每月）→ rrule wire；已有高级规则
 *    （cron/after/every/未识别 rrule）显示原文只读 + 「高级规则请在桌面端编辑」提示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSheet(store: ScheduleStore?, onDismiss: () -> Unit) {
    if (store == null) return
    val ui by store.state.collectAsState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = DshTheme.colors.bgLayer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        ScheduleSheetContent(
            ui = ui,
            onRefresh = store::refresh,
            onRun = { id -> store.runNow(id) { _, msg -> if (msg != null) store.setOpError(msg) } },
            onDelete = { id -> store.remove(id) { _, msg -> if (msg != null) store.setOpError(msg) } },
            onCreate = { title, prompt, draft ->
                store.create(title, prompt, draft, ZoneId.systemDefault().id) { _, msg ->
                    if (msg != null) store.setOpError(msg)
                }
            },
            onUpdate = { task, title, prompt, timing ->
                store.update(task, title, prompt, timing) { _, msg -> if (msg != null) store.setOpError(msg) }
            },
            onClearOpError = { store.setOpError(null) },
            onClose = onDismiss,
        )
    }
}

@Composable
fun ScheduleSheetContent(
    ui: ScheduleStore.Ui,
    onRefresh: () -> Unit,
    onRun: (ScheduleTask) -> Unit,
    onDelete: (ScheduleTask) -> Unit,
    onCreate: (String, String, ScheduleDraft) -> Unit,
    onUpdate: (ScheduleTask, String, String, kotlinx.serialization.json.JsonObject?) -> Unit,
    onClearOpError: () -> Unit,
    onClose: () -> Unit,
) {
    var editing by remember { mutableStateOf<ScheduleTask?>(null) }
    var creating by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("定时任务", style = MaterialTheme.typography.titleMedium, color = DshTheme.colors.labelPrimary,
                modifier = Modifier.weight(1f))
            if (editing == null && !creating) {
                Text(
                    text = "新建",
                    fontSize = 13.sp,
                    color = DshTheme.colors.brand,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                        onClearOpError(); creating = true
                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // 操作失败红字（可点击清除，口径同 QueueDock）
        ui.opError?.let { msg ->
            Text(
                text = msg,
                fontSize = 12.sp,
                color = DshTheme.colors.error,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onClearOpError).padding(vertical = 4.dp),
            )
        }
        if (creating || editing != null) {
            ScheduleEditor(
                base = editing,
                onCancel = { creating = false; editing = null },
                onSave = { title, prompt, draft ->
                    val task = editing
                    if (task != null) {
                        // 编辑：guided 档带新 timing wire；高级档 draft=null，只改名称/提示词
                        onUpdate(task, title, prompt, draft?.let { ScheduleRules.timingWire(it, ZoneId.systemDefault().id) })
                    } else {
                        onCreate(title, prompt, draft!!)
                    }
                    creating = false; editing = null
                },
            )
        } else {
            ScheduleList(
                ui = ui,
                onRefresh = onRefresh,
                onEdit = { onClearOpError(); editing = it },
                onRun = onRun,
                onDelete = { onDelete(it) },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ScheduleList(
    ui: ScheduleStore.Ui,
    onRefresh: () -> Unit,
    onEdit: (ScheduleTask) -> Unit,
    onRun: (ScheduleTask) -> Unit,
    onDelete: (ScheduleTask) -> Unit,
) {
    val c = DshTheme.colors
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        when {
            ui.loading && ui.items.isEmpty() -> SheetLine("正在拉取定时任务…")
            ui.error != null -> Column {
                SheetLine(ui.error!!)
                Text("点击重试", fontSize = 12.sp, color = c.brand,
                    modifier = Modifier.clickable(onClick = onRefresh).padding(vertical = 4.dp))
            }
            ui.items.isEmpty() -> SheetLine("暂无定时任务")
            else -> for (task in ui.items) {
                ScheduleRowView(task = task, onEdit = onEdit, onRun = onRun, onDelete = onDelete)
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.border))
            }
        }
    }
}

/** 一行任务：标题 + 下次触发/摘要/状态；行操作 = 立即运行（active）+ 两次点击删除。 */
@Composable
private fun ScheduleRowView(task: ScheduleTask, onEdit: (ScheduleTask) -> Unit, onRun: (ScheduleTask) -> Unit, onDelete: (ScheduleTask) -> Unit) {
    val c = DshTheme.colors
    val gate = remember(task.id) { StopConfirmGate() }
    var armed by remember(task.id) { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .clickable { onEdit(task) }.padding(vertical = 8.dp),
    ) {
        // 生命周期状态点：active 绿 / paused 警示 / ended 灰
        Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor(task.status)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(task.title, fontSize = 14.sp, color = c.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val statusLabel = when (task.status) { "active" -> "启用"; "paused" -> "已暂停"; else -> "已结束" }
            Text(
                text = listOfNotNull("下次 " + ScheduleRules.nextRunLabel(task.scheduledAt),
                    ScheduleRules.summary(task), statusLabel).joinToString(" · "),
                fontSize = 12.sp, color = c.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (task.status == "active") {
            Text(
                text = "运行",
                fontSize = 12.sp, color = c.labelSecondary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onRun(task) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Text(
            // 两次点击删除：第一次武装（文案变化），3s 内再按才发 schedule/edit delete
            text = if (armed) "确认删除" else "删除",
            fontSize = 12.sp, color = if (armed) c.error else c.labelSecondary,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                if (gate.tap()) { armed = false; onDelete(task) } else armed = true
            }.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun statusColor(status: String) = when (status) {
    "active" -> DshTheme.colors.done
    "paused" -> DshTheme.colors.warn
    else -> DshTheme.colors.labelTertiary
}

/**
 * 简化四档编辑器。编辑已有任务且 [ScheduleRules.guidedDraft] 回填失败（高级规则）时：
 * 档位区替换为只读原文 + 「高级规则请在桌面端编辑」，保存只提交 title/prompt。
 */
@Composable
private fun ScheduleEditor(
    base: ScheduleTask?,
    onCancel: () -> Unit,
    onSave: (title: String, prompt: String, draft: ScheduleDraft?) -> Unit,
) {
    val c = DshTheme.colors
    val zone = remember { ZoneId.systemDefault() }
    var title by remember(base) { mutableStateOf(base?.title ?: "") }
    var prompt by remember(base) { mutableStateOf(base?.prompt ?: "") }
    val guided = remember(base) { base?.let { ScheduleRules.guidedDraft(it) } }
    var draft by remember(base) {
        mutableStateOf(guided ?: ScheduleRules.defaultDraft(ZonedDateTime.now(zone)))
    }
    val advanced = base != null && guided == null
    var inputError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        OutlinedTextField(
            value = title, onValueChange = { title = it },
            label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = prompt, onValueChange = { prompt = it },
            label = { Text("提示词（触发时发送的内容）") }, modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        Spacer(Modifier.height(12.dp))
        if (advanced) {
            // 高级规则：原文只读 + 桌面端编辑提示（不做 rrule/cron 高级编辑，见 COVERAGE 登记）
            Surface(color = c.codeBlockBg, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    Text(
                        text = ScheduleRules.advancedText(base!!),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = c.labelPrimary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("高级规则请在桌面端编辑", fontSize = 12.sp, color = c.labelTertiary)
                }
            }
        } else {
            FreqSelector(draft) { draft = it }
            when (draft.freq) {
                ScheduleFreq.Once -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallField("日期 yyyy-MM-dd", draft.date, Modifier.weight(1f)) { draft = draft.copy(date = it) }
                    SmallField("时间 HH:mm", draft.time, Modifier.weight(1f)) { draft = draft.copy(time = it) }
                }
                ScheduleFreq.Daily -> SmallField("每天时刻 HH:mm", draft.time, Modifier.fillMaxWidth()) { draft = draft.copy(time = it) }
                ScheduleFreq.Weekly -> Column {
                    WeekdayChips(draft.weekdays) { days -> draft = draft.copy(weekdays = days) }
                    Spacer(Modifier.height(4.dp))
                    SmallField("时刻 HH:mm", draft.time, Modifier.fillMaxWidth()) { draft = draft.copy(time = it) }
                }
                ScheduleFreq.Monthly -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallField("几号（1-31）", draft.monthDay.toString(), Modifier.weight(1f)) {
                        draft = draft.copy(monthDay = it.toIntOrNull() ?: draft.monthDay)
                    }
                    SmallField("时刻 HH:mm", draft.time, Modifier.weight(1f)) { draft = draft.copy(time = it) }
                }
            }
        }
        inputError?.let { Text(it, fontSize = 12.sp, color = c.error, modifier = Modifier.padding(vertical = 4.dp)) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
            Text("取消", fontSize = 13.sp, color = c.labelSecondary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onCancel)
                    .padding(horizontal = 12.dp, vertical = 6.dp))
            Text(
                text = "保存",
                fontSize = 13.sp, color = c.brand,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    val t = title.trim(); val p = prompt.trim()
                    when {
                        t.isEmpty() -> inputError = "请填写名称"
                        p.isEmpty() -> inputError = "请填写提示词"
                        !advanced && !ScheduleRules.validDate(draft.date) && draft.freq == ScheduleFreq.Once ->
                            inputError = "日期格式应为 yyyy-MM-dd"
                        !advanced && !ScheduleRules.validTime(draft.time) -> inputError = "时间格式应为 HH:mm"
                        !advanced && draft.freq == ScheduleFreq.Weekly && draft.weekdays.isEmpty() ->
                            inputError = "请选择至少一个周几"
                        !advanced && draft.freq == ScheduleFreq.Monthly &&
                            (draft.monthDay !in 1..31) -> inputError = "几号应为 1-31"
                        else -> {
                            inputError = null
                            onSave(t, p, if (advanced) null else draft)
                        }
                    }
                }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** 四档选择 chips（去掉了原生 minutely/hourly/advanced；高级档走只读展示）。 */
@Composable
private fun FreqSelector(draft: ScheduleDraft, onChange: (ScheduleDraft) -> Unit) {
    val options = listOf(ScheduleFreq.Once to "一次", ScheduleFreq.Daily to "每天",
        ScheduleFreq.Weekly to "每周", ScheduleFreq.Monthly to "每月")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((freq, label) in options) {
            val selected = draft.freq == freq
            Text(
                text = label,
                fontSize = 12.sp,
                color = if (selected) DshTheme.colors.brand else DshTheme.colors.labelSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) DshTheme.colors.brand.copy(alpha = 0.12f) else DshTheme.colors.codeBlockBg)
                    .clickable { onChange(draft.copy(freq = freq)) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** 周几多选 chips（ISO 周一=1…周日=7，与 BYDAY 码一一对应）。 */
@Composable
private fun WeekdayChips(selected: List<Int>, onChange: (List<Int>) -> Unit) {
    val names = listOf("一", "二", "三", "四", "五", "六", "日")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 1..7) {
            val on = i in selected
            Text(
                text = names[i - 1],
                fontSize = 12.sp,
                color = if (on) DshTheme.colors.brand else DshTheme.colors.labelSecondary,
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (on) DshTheme.colors.brand.copy(alpha = 0.12f) else DshTheme.colors.codeBlockBg)
                    .clickable {
                        onChange(if (on) selected - i else (selected + i).distinct().sorted())
                    }
                    .wrapContentSize(Alignment.Center),
            )
        }
    }
}

/** 小输入框（modifier 由调用方决定行内权重/通栏）。 */
@Composable
private fun SmallField(label: String, value: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label) }, singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = modifier,
    )
}

@Composable
private fun SheetLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = DshTheme.colors.labelTertiary,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}
