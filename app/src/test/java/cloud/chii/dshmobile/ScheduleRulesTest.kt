package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.ScheduleDraft
import cloud.chii.dshmobile.store.ScheduleFreq
import cloud.chii.dshmobile.store.ScheduleRules
import cloud.chii.dshmobile.store.ScheduleTask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.5：四档规则生成（wire 断言）与已有任务 → 编辑器草稿回填。
 * wire 基准：原生编辑器 guided 档统一 {kind:"rrule", rrule:"DTSTART…\nRRULE:…"}
 * （dsh-client-ui-schedule editor-timing.ts rruleFromDraft:64-105 / timingFromDraft:189-203）。
 */
class ScheduleRulesTest {

    private val zone = "Asia/Shanghai"

    private fun wire(d: ScheduleDraft): String = ScheduleRules.timingWire(d, zone).toString()

    private fun task(
        kind: String,
        time: String? = null, tz: String? = null, weekdays: List<Int>? = null,
        expression: String? = null, rrule: String? = null,
        everySeconds: Long? = null, afterSeconds: Long? = null, scheduledAt: String? = null,
    ) = ScheduleTask(
        id = "schedule-1", title = "t", prompt = "p", kind = kind,
        scheduledAt = scheduledAt, status = "active", updatedAt = null,
        time = time, timeZone = tz, weekdays = weekdays, expression = expression,
        rrule = rrule, everySeconds = everySeconds, afterSeconds = afterSeconds,
    )

    // ---- 四档 → rrule wire（原生四模板逐字对齐）----

    @Test
    fun `once generates DAILY COUNT=1 with DTSTART anchor`() {
        val d = ScheduleDraft(ScheduleFreq.Once, "2026-12-31", "09:30")
        assertEquals(
            """{"kind":"rrule","rrule":"DTSTART;TZID=Asia/Shanghai:20261231T093000\nRRULE:FREQ=DAILY;COUNT=1"}""",
            wire(d),
        )
    }

    @Test
    fun `daily generates BYHOUR BYMINUTE`() {
        val d = ScheduleDraft(ScheduleFreq.Daily, "2026-12-06", "08:05")
        // JSON 文本里换行是字面 \n（JsonPrimitive 转义），与 once 用例的单 raw string 口径一致
        assertEquals(
            """{"kind":"rrule","rrule":"DTSTART;TZID=Asia/Shanghai:20261206T080500\nRRULE:FREQ=DAILY;INTERVAL=1;BYHOUR=8;BYMINUTE=5"}""",
            wire(d),
        )
    }

    @Test
    fun `weekly generates sorted BYDAY codes`() {
        val d = ScheduleDraft(ScheduleFreq.Weekly, "2026-12-06", "20:00", weekdays = listOf(7, 1, 3))
        assertEquals(
            """{"kind":"rrule","rrule":"DTSTART;TZID=Asia/Shanghai:20261206T200000\nRRULE:FREQ=WEEKLY;INTERVAL=1;BYDAY=MO,WE,SU"}""",
            wire(d),
        )
    }

    @Test
    fun `monthly generates BYMONTHDAY with last-day fallback`() {
        // 与原生 monthly 模板（editor-timing.ts:89）同语义：当月无 D 日则落月末
        val d = ScheduleDraft(ScheduleFreq.Monthly, "2026-12-06", "10:00", monthDay = 15)
        assertEquals(
            """{"kind":"rrule","rrule":"DTSTART;TZID=Asia/Shanghai:20261206T100000\nRRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=15,-1;BYSETPOS=1"}""",
            wire(d),
        )
    }

    // ---- 已有任务 → 编辑器草稿回填 ----

    @Test
    fun `daily record maps to daily preset`() {
        val d = ScheduleRules.guidedDraft(task("daily", time = "09:30:00.000", tz = "UTC"))
        assertEquals(ScheduleFreq.Daily, d!!.freq)
        assertEquals("09:30", d.time)
    }

    @Test
    fun `weekly record maps to weekly preset`() {
        val d = ScheduleRules.guidedDraft(task("weekly", time = "07:00", tz = "UTC", weekdays = listOf(1, 5)))
        assertEquals(ScheduleFreq.Weekly, d!!.freq)
        assertEquals(listOf(1, 5), d.weekdays)
    }

    @Test
    fun `at record maps to once preset in record zone`() {
        val d = ScheduleRules.guidedDraft(task("at", scheduledAt = "2026-12-31T01:30:00.000Z", tz = "UTC"))
        assertEquals(ScheduleFreq.Once, d!!.freq)
        assertEquals("2026-12-31", d.date)
        assertEquals("01:30", d.time)
    }

    @Test
    fun `rrule once roundtrips`() {
        val rrule = "DTSTART;TZID=Asia/Shanghai:20261231T093000\nRRULE:FREQ=DAILY;COUNT=1"
        val d = ScheduleRules.guidedDraft(task("rrule", rrule = rrule))
        assertEquals(ScheduleFreq.Once, d!!.freq)
        assertEquals("2026-12-31", d.date)
        assertEquals("09:30", d.time)
    }

    @Test
    fun `rrule weekly roundtrips`() {
        val rrule = "DTSTART;TZID=Asia/Shanghai:20261207T080000\nRRULE:FREQ=WEEKLY;INTERVAL=1;BYDAY=TU,TH"
        val d = ScheduleRules.guidedDraft(task("rrule", rrule = rrule))
        assertEquals(ScheduleFreq.Weekly, d!!.freq)
        assertEquals(listOf(2, 4), d.weekdays)
    }

    @Test
    fun `rrule monthly native template roundtrips`() {
        val rrule = "DTSTART;TZID=Asia/Shanghai:20261215T100000\nRRULE:FREQ=MONTHLY;INTERVAL=1;BYMONTHDAY=15,-1;BYSETPOS=1"
        val d = ScheduleRules.guidedDraft(task("rrule", rrule = rrule))
        assertEquals(ScheduleFreq.Monthly, d!!.freq)
        assertEquals(15, d.monthDay)
        assertEquals("10:00", d.time)
    }

    @Test
    fun `advanced rrule interval and unknown freq fall back to read-only`() {
        assertNull(ScheduleRules.guidedDraft(task("rrule",
            rrule = "DTSTART;TZID=UTC:20261206T090000\nRRULE:FREQ=DAILY;INTERVAL=2")))
        assertNull(ScheduleRules.guidedDraft(task("rrule",
            rrule = "DTSTART:20261206T090000Z\nRRULE:FREQ=YEARLY;BYMONTHDAY=1")))
    }

    @Test
    fun `cron every after are advanced read-only`() {
        assertNull(ScheduleRules.guidedDraft(task("cron", expression = "0 9 * * 1")))
        assertNull(ScheduleRules.guidedDraft(task("every", everySeconds = 600)))
        assertNull(ScheduleRules.guidedDraft(task("after", afterSeconds = 300)))
    }

    // ---- 摘要与下个触发 ----

    @Test
    fun `summary covers structured kinds`() {
        assertEquals("每天 09:30", ScheduleRules.summary(task("daily", time = "09:30")))
        assertEquals("每周 周一、周五 07:00", ScheduleRules.summary(task("weekly", time = "07:00", weekdays = listOf(1, 5))))
        assertEquals("Cron 0 9 * * 1", ScheduleRules.summary(task("cron", expression = "0 9 * * 1")))
        assertEquals("每 10 分钟", ScheduleRules.summary(task("every", everySeconds = 600)))
        assertEquals("每 2 小时", ScheduleRules.summary(task("every", everySeconds = 7200)))
        assertEquals("自定义 RRULE", ScheduleRules.summary(task("rrule", rrule = "RRULE:FREQ=YEARLY")))
    }

    @Test
    fun `rrule summary names four presets`() {
        assertEquals("一次", ScheduleRules.summary(task("rrule",
            rrule = "DTSTART;TZID=UTC:20261231T093000\nRRULE:FREQ=DAILY;COUNT=1")))
        assertEquals("每月 15 日 10:00", ScheduleRules.summary(task("rrule",
            rrule = "DTSTART;TZID=UTC:20261215T100000\nRRULE:FREQ=MONTHLY;BYMONTHDAY=15")))
    }

    @Test
    fun `nextRunLabel renders local time`() {
        // wire 事实：scheduledAt 是真 UTC 时刻，按传入时区渲染（原生 formatScheduleNextRun
        // 同口径：dsh-client-ui-schedule/src/client/schedule-format.ts:357-370，
        // timeZone 参数 = 任务规则时区，Instant + ZoneId 转换）。01:30Z 在 +08 → 09:30。
        assertEquals("12-31 09:30", ScheduleRules.nextRunLabel("2026-12-31T01:30:00.000Z", java.time.ZoneId.of("Asia/Shanghai")))
        assertEquals("—", ScheduleRules.nextRunLabel(null))
    }

    // ---- catalog 行解析 ----

    @Test
    fun `parseTask reads catalog entry fields`() {
        val json = Json.parseToJsonElement(
            "{\"kind\":\"weekly\",\"id\":\"s1\",\"title\":\"周报\",\"prompt\":\"写周报\"," +
                "\"time\":\"09:00:00\",\"timeZone\":\"Asia/Shanghai\",\"weekdays\":[1,3]," +
                "\"scheduledAt\":\"2026-12-07T01:00:00Z\",\"status\":\"active\"," +
                "\"updatedAt\":\"2026-12-06T00:00:00Z\"}",
        ).jsonObject
        val t = ScheduleRules.parseTask(json)!!
        assertEquals("weekly", t.kind)
        assertEquals("周报", t.title)
        assertEquals(listOf(1, 3), t.weekdays)
        assertEquals("2026-12-06T00:00:00Z", t.updatedAt)
    }

    @Test
    fun `parseTask drops rows without id title kind`() {
        assertNull(ScheduleRules.parseTask(Json.parseToJsonElement("""{"kind":"daily"}""").jsonObject))
        assertNull(ScheduleRules.parseTask(null))
    }

    @Test
    fun `input validation gates editor submit`() {
        assertTrue(ScheduleRules.validTime("09:30"))
        assertFalse(ScheduleRules.validTime("24:00"))
        assertFalse(ScheduleRules.validTime("9:30"))
        assertTrue(ScheduleRules.validDate("2026-12-31"))
        assertFalse(ScheduleRules.validDate("2026/12/31"))
    }
}
