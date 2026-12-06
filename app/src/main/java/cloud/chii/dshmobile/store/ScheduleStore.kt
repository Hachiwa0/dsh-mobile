package cloud.chii.dshmobile.store

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 任务 4.5「schedule：列表 + 简化规则编辑器」（store 层，不动 domain/ 与 reducer）。
 *
 * 原生 wire 基准（dsh-schedule/src 源码核实 2026-12-06）：
 *  - 端点集（ScheduleService @Remote，src/index.ts）：deliveryLimits:351 / create:362 /
 *    list:427 / catalog:440 / view:450 / history:477 / run:494 / deleteInactive:519 / edit:536。
 *    本端只用 catalog（全量、免翻页，原生客户端同款：dsh-client-ui-schedule/src/client/index.ts:127）、
 *    create / edit（update|delete 两动作）/ run（= 立即运行，不消耗下一次触发）。
 *  - 行模型（ScheduleCatalogEntry，types.ts:452-476）= 结构化 record（按 kind 分型，
 *    types.ts:14-130）+ target/status/updatedAt；**列表 wire 不是 rrule 字符串**。
 *  - 但**编辑器创建/改期的 timing wire 就是 rrule 字符串**：原生 guided 档统一
 *    `{kind:"rrule", rrule:"DTSTART…\nRRULE:…"}`（dsh-client-ui-schedule/src/client/
 *    editor-timing.ts timingFromDraft:189-203 + rruleFromDraft:64-105）；仅 advanced 文本
 *    不以 DTSTART 开头时落 `{kind:"cron"}`。本端四档照抄该口径：
 *      一次   → RRULE:FREQ=DAILY;COUNT=1（DTSTART 即目标时刻）
 *      每天   → RRULE:FREQ=DAILY;INTERVAL=1;BYHOUR=H;BYMINUTE=M
 *      每周   → RRULE:FREQ=WEEKLY;INTERVAL=1;BYDAY=MO,TU…（ISO 周一=1）
 *      每月   → RRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=D,-1;BYSETPOS=1
 *               （与原生同语义：当月无 D 日则落到月末，见 editor-timing.ts:89）
 *  - 变更信号：宿主 `schedule/changed`（types.ts:630-633，mode emit、空 payload，
 *    dsh-api-remotes/src/remote-events.ts:56 转发白名单）→ 软失效重拉 catalog；
 *    会话级 `schedule/change`（types.ts:620-628，version-1 遗留事件，对宿主任务 inert）
 *    也按软失效处理（1.3 的 reducer NoteRow 分支不动，本 store 独立解析）。
 */

/** 编辑器四档（原生 FrequencyPreset 去掉 minutely/hourly/advanced 后的手机端子集）。 */
enum class ScheduleFreq { Once, Daily, Weekly, Monthly }

/** 简化编辑器草稿：四档模板字段（date 仅 Once/锚用；time 为 HH:mm）。 */
data class ScheduleDraft(
    val freq: ScheduleFreq,
    /** Once = 目标日期；循环档 = DTSTART 锚日期（yyyy-MM-dd）。 */
    val date: String,
    /** HH:mm（本地墙钟）。 */
    val time: String,
    /** 每周档 ISO 周几集合（周一=1 … 周日=7，升序）。 */
    val weekdays: List<Int> = emptyList(),
    /** 每月档几号（1..31）。 */
    val monthDay: Int = 1,
)

/**
 * 列表行模型（ScheduleCatalogEntry 的安卓投影；字段按 kind 可空）。
 * 解析失败整行丢弃（与 reducer 未知事件口径一致）。
 */
data class ScheduleTask(
    val id: String,
    val title: String,
    val prompt: String,
    /** 原始 kind：after/at/every/daily/weekly/cron/rrule。 */
    val kind: String,
    /** 下一个未接受触发（ISO UTC；ended 行为最后一次）。 */
    val scheduledAt: String?,
    /** active/paused/ended。 */
    val status: String,
    /** 乐观并发哨兵：edit 回传 expectedUpdatedAt（可为 null，原生 ScheduleEditRequest）。 */
    val updatedAt: String?,
    val time: String?,
    val timeZone: String?,
    val weekdays: List<Int>?,
    val expression: String?,
    val rrule: String?,
    val everySeconds: Long?,
    val afterSeconds: Long?,
)

/**
 * 纯规则层（无 Android 依赖，单测直接驱动）：
 * 四档 → rrule wire 生成、record 解析、已有任务 → 四档草稿回填（不可回填 = 高级规则）、
 * 规则摘要与下个触发时间格式化。
 */
object ScheduleRules {

    /** ISO 周几 → RFC 5545 BYDAY 码（原生 editor-timing.ts WEEKDAY 表，周一=1）。 */
    private val WEEKDAY_CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val WEEKDAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** HH:mm 输入校验（编辑器提交门槛）。 */
    fun validTime(t: String): Boolean = Regex("^\\d{2}:\\d{2}$").matches(t) &&
        t.slice(0..1).toIntOrNull() in 0..23 && t.slice(3..4).toIntOrNull() in 0..59

    /** yyyy-MM-dd 输入校验。 */
    fun validDate(d: String): Boolean = Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d)

    /**
     * 四档草稿 → rrule 字符串（两行 DTSTART/RRULE，与原生 rruleFromDraft:105 同形）。
     * 循环档 DTSTART 锚取草稿日期 + 草稿时刻（宿主据此计算下一次未来触发）。
     */
    fun rruleLines(d: ScheduleDraft, zone: String): String {
        val hhmm = d.time.split(":")
        val compactDate = d.date.replace("-", "")
        // RFC 5545 DATE-TIME 形：yyyyMMdd'T'HHmmss（原生 rruleFromDraft 同形，
        // editor-timing.ts:105 —— 日期与时刻之间必须有 'T'）
        val start = "${compactDate}T${hhmm[0]}${hhmm[1]}00"
        val dtstart = "DTSTART;TZID=$zone:$start"
        val rule = when (d.freq) {
            ScheduleFreq.Once -> "FREQ=DAILY;COUNT=1"
            ScheduleFreq.Daily -> "FREQ=DAILY;INTERVAL=1;BYHOUR=${hhmm[0].toInt()};BYMINUTE=${hhmm[1].toInt()}"
            ScheduleFreq.Weekly -> "FREQ=WEEKLY;INTERVAL=1;BYDAY=" +
                d.weekdays.sorted().joinToString(",") { WEEKDAY_CODES[it - 1] }
            ScheduleFreq.Monthly -> "FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=${d.monthDay},-1;BYSETPOS=1"
        }
        return "$dtstart\nRRULE:$rule"
    }

    /** 四档草稿 → create/edit 的 timing wire（{kind:"rrule", rrule}，原生 timingFromDraft:202）。 */
    fun timingWire(d: ScheduleDraft, zone: String): JsonObject = buildJsonObject {
        put("kind", "rrule")
        put("rrule", rruleLines(d, zone))
    }

    /** catalog 行 → [ScheduleTask]；缺 id/title/kind 的行丢弃。 */
    fun parseTask(o: JsonObject?): ScheduleTask? {
        if (o == null) return null
        val id = o.str("id") ?: return null
        val kind = o.str("kind") ?: return null
        val weekdays = (o["weekdays"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
        return ScheduleTask(
            id = id,
            title = o.str("title") ?: return null,
            prompt = o.str("prompt") ?: "",
            kind = kind,
            scheduledAt = o.str("scheduledAt"),
            status = o.str("status") ?: "active",
            updatedAt = o.str("updatedAt"),
            time = o.str("time"),
            timeZone = o.str("timeZone"),
            weekdays = weekdays,
            expression = o.str("expression"),
            rrule = o.str("rrule"),
            everySeconds = o["everySeconds"]?.let { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() },
            afterSeconds = o["afterSeconds"]?.let { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() },
        )
    }

    /**
     * 已有任务 → 四档草稿；返回 null = 高级规则（编辑器只读展示原文 + 桌面端提示）。
     * 可回填范围（对齐原生 editor-timing.ts recoverTiming 的 guided 子集）：
     * at → 一次；daily → 每天；weekly → 每周；rrule 命中四模板之一 → 对应档。
     */
    fun guidedDraft(t: ScheduleTask): ScheduleDraft? {
        return when (t.kind) {
            "at" -> t.scheduledAt?.let { onceDraft(it, t.timeZone) }
            "daily" -> t.time?.let { time ->
                ScheduleDraft(ScheduleFreq.Daily, "", hhmm(time), weekdays = listOf(1), monthDay = 1)
            }
            "weekly" -> t.time?.takeIf { !t.weekdays.isNullOrEmpty() }?.let { time ->
                ScheduleDraft(ScheduleFreq.Weekly, "", hhmm(time), weekdays = t.weekdays!!, monthDay = 1)
            }
            "rrule" -> rruleGuidedDraft(t.rrule)
            else -> null // after/every/cron：手机端不提供 guided 编辑
        }
    }

    /** 解析 rrule 双行文本；命中四模板 → 草稿，否则 null（高级规则）。 */
    fun rruleGuidedDraft(rrule: String?): ScheduleDraft? {
        if (rrule.isNullOrBlank()) return null
        val start = Regex("^DTSTART(?:;TZID=([^:\\n]+))?:(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})Z?$",
            RegexOption.MULTILINE).find(rrule) ?: return null
        val date = "${start.groupValues[2]}-${start.groupValues[3]}-${start.groupValues[4]}"
        val time = "${start.groupValues[5]}:${start.groupValues[6]}"
        val rule = Regex("^RRULE:(.+)$", RegexOption.MULTILINE).find(rrule)?.groupValues?.get(1) ?: return null
        val fields = rule.split(";").mapNotNull {
            val i = it.indexOf('='); if (i <= 0) null else it.slice(0 until i) to it.substring(i + 1)
        }.toMap()
        val freq = fields["FREQ"] ?: return null
        val interval = fields["INTERVAL"]?.toIntOrNull() ?: 1
        if (interval > 1) return null
        return when {
            freq == "DAILY" && fields["COUNT"]?.toIntOrNull() == 1 ->
                ScheduleDraft(ScheduleFreq.Once, date, time)
            freq == "DAILY" && fields["BYHOUR"] != null && fields["BYMINUTE"] != null && fields["COUNT"] == null ->
                ScheduleDraft(ScheduleFreq.Daily, date, "%02d:%02d".format(
                    fields["BYHOUR"]!!.toInt(), fields["BYMINUTE"]!!.toInt()))
            freq == "WEEKLY" && fields["COUNT"] == null -> byDayDraft(fields["BYDAY"], date, time) ?: return null
            freq == "MONTHLY" && fields["COUNT"] == null -> {
                val md = fields["BYMONTHDAY"] ?: return null
                // 原生 monthly 模板为 "D,-1;BYSETPOS=1"（月末回退），纯 "D" 亦可回填
                val day = Regex("^(\\d+)(,-1)?$").find(md)?.groupValues?.get(1)?.toIntOrNull() ?: return null
                if (fields["BYSETPOS"]?.toIntOrNull() !in setOf(null, 1)) return null
                ScheduleDraft(ScheduleFreq.Monthly, date, time, monthDay = day)
            }
            else -> null
        }
    }

    /** BYDAY=MO,TU → 每周档草稿；含不可识别码 → null。 */
    private fun byDayDraft(byday: String?, date: String, time: String): ScheduleDraft? {
        if (byday.isNullOrBlank()) return null
        val days = byday.split(",").map { code -> WEEKDAY_CODES.indexOf(code) + 1 }
        if (days.any { it <= 0 }) return null
        return ScheduleDraft(ScheduleFreq.Weekly, date, time, weekdays = days)
    }

    /** at 记录 → 一次档草稿（ISO UTC → 本地日期时刻；时区不可算回退 null 交高级模式）。 */
    private fun onceDraft(iso: String, zone: String?): ScheduleDraft? = runCatching {
        val z = zone?.takeIf { it.isNotBlank() } ?: ZoneId.systemDefault().id
        val local = Instant.parse(iso).atZone(ZoneId.of(z))
        ScheduleDraft(ScheduleFreq.Once,
            "%04d-%02d-%02d".format(local.year, local.monthValue, local.dayOfMonth),
            "%02d:%02d".format(local.hour, local.minute))
    }.getOrNull()

    /** "HH:mm[:ss(.fff)]" → "HH:mm"。 */
    private fun hhmm(time: String): String = if (time.length >= 5) time.substring(0, 5) else time

    /** 高级规则只读原文（编辑器只读框展示：rrule 双行 / cron 表达式 / 结构化摘要）。 */
    fun advancedText(t: ScheduleTask): String = when (t.kind) {
        "rrule" -> t.rrule ?: ""
        "cron" -> t.expression ?: ""
        "every" -> "every ${t.everySeconds}s"
        "after" -> "after ${t.afterSeconds}s"
        else -> t.scheduledAt ?: t.kind
    }

    /** 列表规则摘要（四档 + 其余 kind 的一句话形态）。 */
    fun summary(t: ScheduleTask): String = when (t.kind) {
        "at", "after" -> "一次"
        "daily" -> "每天 ${hhmm(t.time ?: "")}"
        "weekly" -> "每周 " + (t.weekdays ?: emptyList()).sorted()
            .joinToString("、") { WEEKDAY_NAMES.getOrElse(it - 1) { "?" } } + " ${hhmm(t.time ?: "")}"
        "monthly" -> "每月"
        "every" -> everySummary(t.everySeconds)
        "cron" -> "Cron ${t.expression ?: ""}"
        "rrule" -> rruleSummary(t.rrule)
        else -> t.kind
    }

    private fun everySummary(sec: Long?): String = when {
        sec == null -> "固定间隔"
        sec % 3600L == 0L -> "每 ${sec / 3600L} 小时"
        else -> "每 ${sec / 60L} 分钟"
    }

    /** rrule 摘要：命中模板给中文短语，否则「自定义 RRULE」。 */
    private fun rruleSummary(rrule: String?): String {
        val d = rruleGuidedDraft(rrule) ?: return "自定义 RRULE"
        return when (d.freq) {
            ScheduleFreq.Once -> "一次"
            ScheduleFreq.Daily -> "每天 ${d.time}"
            ScheduleFreq.Weekly -> "每周 " + d.weekdays.sorted()
                .joinToString("、") { WEEKDAY_NAMES.getOrElse(it - 1) { "?" } } + " ${d.time}"
            ScheduleFreq.Monthly -> "每月 ${d.monthDay} 日 ${d.time}"
        }
    }

    /** 下个触发时间（ISO UTC → 本地 "MM-dd HH:mm"；解析失败回退原文）。 */
    fun nextRunLabel(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        if (iso.isNullOrBlank()) return "—"
        return runCatching {
            val local = Instant.parse(iso).atZone(zone)
            "%02d-%02d %02d:%02d".format(local.monthValue, local.dayOfMonth, local.hour, local.minute)
        }.getOrDefault(iso)
    }

    /** 新建草稿默认值：明晚此时刻（避开「已过期」拒单），周几/几号取今天。 */
    fun defaultDraft(now: java.time.ZonedDateTime): ScheduleDraft {
        val target = now.plusHours(1)
        return ScheduleDraft(
            freq = ScheduleFreq.Once,
            date = target.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
            time = target.format(DateTimeFormatter.ofPattern("HH:mm")),
            weekdays = listOf(now.dayOfWeek.value),
            monthDay = now.dayOfMonth,
        )
    }
}

/**
 * 宿主定时任务 store：catalog 全量拉取 + 双通道软失效（`schedule/changed` emit 事件与
 * 会话级 `schedule/change` 帧）→ 重拉 catalog（原生 catalog-source.ts 同口径：旧清单
 * 供应期间重读，整集替换）。变更动作 create/edit/run，失败写 opError（抽屉内红字）。
 */
class ScheduleStore(
    private val scope: CoroutineScope,
    private val rpc: suspend (RemoteSpec, JsonObject) -> JsonObject,
    // 单工作线程队列：所有 rpc 按提交顺序 FIFO 串行（create→refresh、update→remove 不会乱序；
    // 与 CommandCatalogStore 的可注入 ioDispatcher 同款约定）
    private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher =
        Dispatchers.IO.limitedParallelism(1),
) {

    /** 抽屉 UI 状态（纯数据参数，ScheduleSheet 只吃它）。 */
    data class Ui(
        val loaded: Boolean = false,
        val loading: Boolean = false,
        val error: String? = null,
        val items: List<ScheduleTask> = emptyList(),
        val opError: String? = null,
    )

    val state = MutableStateFlow(Ui())

    /** 操作失败文案写入/清除（抽屉红字，点击清除；UI 层经此收敛主线程外回值）。 */
    fun setOpError(v: String?) {
        state.value = state.value.copy(opError = v)
    }

    /** 已成功拉过一次才响应失效信号（从没打开过页面的用户不为宿主事件付 catalog 流量）。 */
    private var everLoaded = false
    /** 在途去重：失效风暴（批量变更会连发多帧）合并为一次重拉。 */
    private var refreshJob: kotlinx.coroutines.Job? = null

    /** 全量拉取（schedule/catalog，无参数端点不包装，同 session/modelCatalog 信封）。 */
    fun refresh() {
        if (state.value.loading) return
        state.value = state.value.copy(loading = true, error = null)
        scope.launch(ioDispatcher) {
            runCatching { rpc(RemoteSpec.SCHEDULE_CATALOG, buildJsonObject { }) }
                .onSuccess { res ->
                    everLoaded = true
                    val items = (res["value"].obj()?.get("items") as? kotlinx.serialization.json.JsonArray)
                        .orEmpty().mapNotNull { ScheduleRules.parseTask(it.obj()) }
                    state.value = Ui(loaded = true, loading = false, items = items, opError = state.value.opError)
                }
                .onFailure { e ->
                    state.value = state.value.copy(loading = false, error = e.message ?: "拉取失败")
                }
        }
    }

    /** 宿主 `schedule/changed`（emit，空 payload）→ 软失效重拉。 */
    fun onHostChanged() {
        if (!everLoaded || refreshJob?.isActive == true) return
        refreshJob = scope.launch(ioDispatcher) { refresh() }
    }

    /** follow 帧透传入口：会话级 `schedule/change`（version-1 遗留事件）按软失效处理。 */
    fun observeFrame(json: JsonObject) {
        when (json.str("type")) {
            "event" -> if (json["event"].obj()?.str("type") == "schedule/change") onHostChanged()
            "snapshot" -> { /* 快照历史帧不代表当下有变，不触发重拉 */ }
        }
    }

    /** 新建（schedule/create：{request:{title,prompt,timing}}；target 缺省 = 每次新会话）。 */
    fun create(title: String, prompt: String, draft: ScheduleDraft, zone: String, onResult: (Boolean, String?) -> Unit) {
        submit(RemoteSpec.SCHEDULE_CREATE, buildJsonObject {
            put("title", title)
            put("prompt", prompt)
            putJsonObject("timing") { ScheduleRules.timingWire(draft, zone).forEach { (k, v) -> put(k, v) } }
        }, onResult)
    }

    /**
     * 编辑（schedule/edit update）：guided 档 patch 带新 timing；高级档 timing 只读不提交
     * （patch 只带 title/prompt，规则原文保持不动）。
     */
    fun update(task: ScheduleTask, title: String, prompt: String, timing: JsonObject?, onResult: (Boolean, String?) -> Unit) {
        submit(RemoteSpec.SCHEDULE_EDIT, buildJsonObject {
            put("id", task.id)
            put("action", "update")
            putJsonObject("patch") {
                put("title", title)
                put("prompt", prompt)
                if (timing != null) putJsonObject("timing") { timing.forEach { (k, v) -> put(k, v) } }
            }
            put("expectedUpdatedAt", task.updatedAt)
        }, onResult)
    }

    /** 删除（schedule/edit delete，二次确认在 UI 层）。 */
    fun remove(task: ScheduleTask, onResult: (Boolean, String?) -> Unit) {
        submit(RemoteSpec.SCHEDULE_EDIT, buildJsonObject {
            put("id", task.id)
            put("action", "delete")
            put("expectedUpdatedAt", task.updatedAt)
        }, onResult)
    }

    /** 立即运行（schedule/run；不消耗下一次计划触发；pending = 已有执行占位，按成功提示）。 */
    fun runNow(task: ScheduleTask, onResult: (Boolean, String?) -> Unit) {
        submit(RemoteSpec.SCHEDULE_RUN, buildJsonObject { put("id", task.id) }, onResult)
    }

    /** 公共提交路径：成功只回执，不插队重拉（重拉由宿主 `schedule/changed` 软失效触发，
     *  见 onHostChanged / observeFrame；原生 catalog-source.ts 同口径）。 */
    private fun submit(spec: RemoteSpec, args: JsonObject, onResult: (Boolean, String?) -> Unit) {
        state.value = state.value.copy(opError = null)
        scope.launch(ioDispatcher) {
            runCatching { rpc(spec, args) }
                .onSuccess { res ->
                    // schedule_conflict / schedule_execution_pending 等 code 结果按失败提示
                    val code = res["value"].obj()?.str("code")
                    if (code != null) {
                        onResult(false, when (code) {
                            "schedule_conflict" -> "任务已在桌面端被修改，请重试"
                            "schedule_execution_pending" -> "该任务已有一次执行在排队"
                            "schedule_not_found" -> "任务不存在（可能已被删除）"
                            else -> "操作未生效（$code）"
                        })
                    } else {
                        onResult(true, null)
                    }
                }
                .onFailure { e -> onResult(false, e.message ?: "操作失败") }
        }
    }
}
