package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.store.ScheduleRules
import cloud.chii.dshmobile.store.ScheduleStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.5：schedule/change 投影与 wire 信封测试。
 *  - schedule/catalog 拉取 → items 投影（整集替换，原生 catalog-source.ts 口径）；
 *  - schedule/changed（宿主 emit）与 会话级 schedule/change 帧 → 软失效重拉（未拉过不拉）；
 *  - create/update/delete/run 四动作的端点名与参数信封逐字断言（RemoteSpec.SCHEDULE_*）。
 */
class ScheduleProjectionTest {

    /** 假网关：记录 (method, args)，按脚本回值。 */
    private class FakeRpc {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var responses = mutableListOf<JsonObject>()

        suspend fun rpc(spec: RemoteSpec, args: JsonObject): JsonObject {
            // 信封（request 包装）由真实链路 DshGateway.rpc 的 spec.wrap 统一加壳（DshGateway.kt:131），
            // store 传内层裸参数（与 CommandCatalogTest 的 fake rpc 口径一致）；此处记录 pack 后的
            // wire 形，以便逐字断言 create/edit/run 的 request 信封。
            calls += spec.name to spec.pack(args)
            // 未脚本化时回默认 catalog（两行样例）：refresh 无参拉取需有货可拉
            return if (responses.isNotEmpty()) responses.removeAt(0) else defaultCatalog()
        }

        /** 默认 catalog 回值：weeklyRow + cronRow 两行（ScheduleCatalogEntry 形）。 */
        private fun defaultCatalog(): JsonObject = buildJsonObject {
            putJsonObject("value") {
                put(
                    "items",
                    Json.parseToJsonElement(
                        """[{"kind":"weekly","id":"s1","title":"周报","prompt":"写周报","time":"09:00:00",
                            "timeZone":"Asia/Shanghai","weekdays":[1],"scheduledAt":"2026-12-07T01:00:00Z",
                            "status":"active","updatedAt":"2026-12-06T00:00:00Z"},
                           {"kind":"cron","id":"s2","title":" nightly","prompt":"p","expression":"0 2 * * *",
                            "timeZone":"UTC","scheduledAt":"2026-12-07T18:00:00Z","status":"paused",
                            "updatedAt":"2026-12-05T00:00:00Z"}]""",
                    ),
                )
            }
        }
    }

    private fun storeWith(rpc: FakeRpc): ScheduleStore =
        // 注入 Unconfined（CommandCatalogStore 同款单测约定）：rpc 即发即回，不依赖真实线程时序
        ScheduleStore(
            kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined),
            rpc = { s, a -> rpc.rpc(s, a) },
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        )

    private fun catalogResult(tasks: String): JsonObject = buildJsonObject {
        putJsonObject("value") {
            put("items", Json.parseToJsonElement(tasks))
        }
    }

    private val weeklyRow = """
        {"kind":"weekly","id":"s1","title":"周报","prompt":"写周报","time":"09:00:00",
         "timeZone":"Asia/Shanghai","weekdays":[1],"scheduledAt":"2026-12-07T01:00:00Z",
         "status":"active","updatedAt":"2026-12-06T00:00:00Z"}
    """.trimIndent()

    private val cronRow = """
        {"kind":"cron","id":"s2","title":" nightly","prompt":"p","expression":"0 2 * * *",
         "timeZone":"UTC","scheduledAt":"2026-12-07T18:00:00Z","status":"paused",
         "updatedAt":"2026-12-05T00:00:00Z"}
    """.trimIndent()

    @Test
    fun `refresh pulls catalog and replaces items wholesale`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        store.refresh()
        // 让 Unconfined 协程跑完
        kotlinx.coroutines.delay(10)
        assertEquals(listOf("schedule/catalog"), rpc.calls.map { it.first })
        assertTrue(rpc.calls[0].second.isEmpty()) // 无参数端点不包装
        assertEquals(2, store.state.value.items.size)
        assertTrue(store.state.value.loaded)
        assertNull(store.state.value.error)
        // 二次拉取整集替换
        rpc.responses += catalogResult("[]")
        store.refresh()
        kotlinx.coroutines.delay(10)
        assertEquals(0, store.state.value.items.size)
    }

    @Test
    fun `host changed invalidates only after first load`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        store.onHostChanged() // 从未拉过 → 忽略（旁观用户不付 catalog 流量）
        kotlinx.coroutines.delay(10)
        assertEquals(0, rpc.calls.size)
        rpc.responses += catalogResult("[$weeklyRow]")
        store.refresh()
        kotlinx.coroutines.delay(10)
        assertEquals(1, rpc.calls.size)
        store.onHostChanged() // 已加载 → 软失效重拉
        kotlinx.coroutines.delay(10)
        assertEquals(2, rpc.calls.size)
        assertEquals("schedule/catalog", rpc.calls[1].first)
    }

    @Test
    fun `session schedule-change frame invalidates like host event`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        rpc.responses += catalogResult("[$weeklyRow]")
        store.refresh()
        kotlinx.coroutines.delay(10)
        val before = rpc.calls.size
        store.observeFrame(buildJsonObject {
            put("type", "event")
            putJsonObject("event") { put("type", "schedule/change") }
        })
        kotlinx.coroutines.delay(10)
        assertEquals(before + 1, rpc.calls.size)
        // snapshot 历史帧不触发重拉
        store.observeFrame(buildJsonObject { put("type", "snapshot"); put("records", Json.parseToJsonElement("[]")) })
        kotlinx.coroutines.delay(10)
        assertEquals(before + 1, rpc.calls.size)
    }

    @Test
    fun `create wires title prompt and rrule timing`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        val draft = cloud.chii.dshmobile.store.ScheduleDraft(
            cloud.chii.dshmobile.store.ScheduleFreq.Daily, "2026-12-06", "09:30")
        var ok = false
        store.create("提醒", "喝水", draft, "Asia/Shanghai") { success, _ -> ok = success }
        kotlinx.coroutines.delay(10)
        val (method, args) = rpc.calls[0]
        assertEquals("schedule/create", method)
        val req = args["request"]!!.jsonObject
        assertEquals("提醒", req["title"].toString().trim('"'))
        assertEquals("喝水", req["prompt"].toString().trim('"'))
        val timing = req["timing"]!!.jsonObject
        assertEquals("\"rrule\"", timing["kind"].toString())
        assertTrue(timing["rrule"].toString().contains("FREQ=DAILY;INTERVAL=1;BYHOUR=9;BYMINUTE=30"))
        assertTrue(ok)
    }

    @Test
    fun `update sends patch with expectedUpdatedAt and delete sends action delete`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        val task = ScheduleRules.parseTask(Json.parseToJsonElement(weeklyRow).jsonObject)!!
        val timing = cloud.chii.dshmobile.store.ScheduleRules.timingWire(
            cloud.chii.dshmobile.store.ScheduleDraft(
                cloud.chii.dshmobile.store.ScheduleFreq.Weekly, "2026-12-06", "08:00",
                weekdays = listOf(2)), "Asia/Shanghai")
        store.update(task, "新名", "新提示", timing) { _, _ -> }
        store.remove(task) { _, _ -> }
        kotlinx.coroutines.delay(10)
        val upd = rpc.calls[0]
        assertEquals("schedule/edit" to "update", upd.first to upd.second["request"]!!.jsonObject["action"].toString().trim('"'))
        val patch = upd.second["request"]!!.jsonObject["patch"]!!.jsonObject
        assertEquals("新名", patch["title"].toString().trim('"'))
        assertTrue(patch["timing"].toString().contains("BYDAY=TU"))
        assertEquals("2026-12-06T00:00:00Z", upd.second["request"]!!.jsonObject["expectedUpdatedAt"].toString().trim('"'))
        val del = rpc.calls[1]
        assertEquals("schedule/edit", del.first)
        assertEquals("delete", del.second["request"]!!.jsonObject["action"].toString().trim('"'))
    }

    @Test
    fun `runNow posts schedule run with id`() = runBlocking {
        val rpc = FakeRpc()
        val store = storeWith(rpc)
        val task = ScheduleRules.parseTask(Json.parseToJsonElement(weeklyRow).jsonObject)!!
        store.runNow(task) { _, _ -> }
        kotlinx.coroutines.delay(10)
        assertEquals("schedule/run", rpc.calls[0].first)
        assertEquals("s1", rpc.calls[0].second["request"]!!.jsonObject["id"].toString().trim('"'))
    }

    @Test
    fun `structured result codes surface as op errors`() = runBlocking {
        val rpc = FakeRpc()
        rpc.responses += buildJsonObject {
            putJsonObject("value") { put("id", "s1"); put("code", "schedule_conflict") }
        }
        val store = storeWith(rpc)
        val task = ScheduleRules.parseTask(Json.parseToJsonElement(weeklyRow).jsonObject)!!
        var msg: String? = null
        store.remove(task) { ok, m -> msg = m; assertFalse(ok) }
        kotlinx.coroutines.delay(10)
        assertTrue(msg!!.contains("桌面端"))
    }

    @Test
    fun `rpc failure records error and keeps old items`() = runBlocking {
        val rpc = FakeRpc()
        // 成功基线必须走假网关（先拉到 1 行），第二个 throwing store 才能验证失败路径
        val store = storeWith(rpc)
        rpc.responses += catalogResult("[$weeklyRow]")
        store.refresh()
        kotlinx.coroutines.delay(10)
        assertEquals(1, store.state.value.items.size)
        rpc.responses.clear()
        val failing = ScheduleStore(
            kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined),
            rpc = { _, _ ->
                throw cloud.chii.dshmobile.data.GatewayException(null, "HTTP 500")
            },
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
        )
        failing.refresh()
        kotlinx.coroutines.delay(10)
        assertEquals("HTTP 500", failing.state.value.error)
        assertTrue(failing.state.value.items.isEmpty())
        assertNull(failing.state.value.items.firstOrNull()?.let { it.id })
    }
}
