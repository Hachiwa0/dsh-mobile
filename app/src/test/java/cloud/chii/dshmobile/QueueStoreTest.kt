package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.store.QueueStore
import cloud.chii.dshmobile.store.QueuedItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 3.1「QueueDock 真队列」单测：QueueStore 队列操作的 rpc 参数信封（session/updateQueue /
 * session/prompt）、镜像更新与失败回滚。rpc 层以可编程假实现注入（TestCoroutine 风格：
 * runTest + StandardTestDispatcher），不依赖 Android 类。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueStoreTest {

    /** 可编程 rpc 假实现：记录 (spec, args)；按队列弹出结果（null = 成功空回执，抛错 = 失败）。 */
    private class FakeRpc {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        private val outcomes = ArrayDeque<Result<JsonObject>>()

        fun enqueueSuccess(value: JsonObject = buildJsonObject { put("accepted", true) }) {
            outcomes.addLast(Result.success(value))
        }
        fun enqueueFailure(message: String = "session/queue-item-not-found") {
            outcomes.addLast(Result.failure(IllegalStateException(message)))
        }

        suspend fun invoke(spec: RemoteSpec, args: JsonObject): JsonObject {
            calls.add(spec.name to args)
            return outcomes.removeFirstOrNull()?.getOrThrow()
                ?: throw AssertionError("未预期的 rpc 调用：${spec.name}")
        }
    }

    private fun inboxValue(vararg entries: JsonObject): JsonObject = buildJsonObject {
        put("next-turn", buildJsonArray { entries.forEach { add(it) } })
        put("next-step", buildJsonArray { })
    }

    private fun wireItem(id: String, placement: String, text: String = "m$id") = buildJsonObject {
        put("id", id)
        put("placement", placement)
        put("content", buildJsonArray {
            if (text.isNotEmpty()) add(buildJsonObject { put("type", "text"); put("text", text) })
        })
    }

    // ---- control 流帧 → 镜像 ----

    @Test
    fun baselineFrame_parsesInboxProjectionIntoMirror() = runTest {
        val rpc = FakeRpc()
        val store = QueueStore(scope = this.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        store.applyControlFrame(
            buildJsonObject {
                put("type", "baseline")
                putJsonObject("value") {
                    putJsonObject("projections") {
                        putJsonObject("s1") {
                            putJsonObject("values") {
                                put("inbox", inboxValue(wireItem("a", "queued"), wireItem("b", "steering")))
                            }
                        }
                    }
                }
            },
            sessionId = "s1",
        )
        assertEquals(
            listOf(QueuedItem("a", "queued", "ma"), QueuedItem("b", "steering", "mb")),
            store.items.value,
        )
    }

    @Test
    fun projectionFrame_updatesMirror_otherSessionAndKeyIgnored() = runTest {
        val rpc = FakeRpc()
        val store = QueueStore(scope = this.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        // 其他会话的 projection 帧：镜像不动
        store.applyControlFrame(
            buildJsonObject {
                put("type", "projection"); put("sessionId", "other")
                put("changes", buildJsonArray {
                    add(buildJsonObject { put("key", "inbox"); put("val", inboxValue(wireItem("x", "queued"))) })
                })
            },
            sessionId = "s1",
        )
        assertTrue(store.items.value.isEmpty())
        // 本会话 inbox 投影帧：整表替换
        store.applyControlFrame(
            buildJsonObject {
                put("type", "projection"); put("sessionId", "s1")
                put("changes", buildJsonArray {
                    add(buildJsonObject { put("key", "usage"); put("val", buildJsonObject { }) }) // 非 inbox 键忽略
                    add(buildJsonObject { put("key", "inbox"); put("val", inboxValue(wireItem("a", "queued"))) })
                })
            },
            sessionId = "s1",
        )
        assertEquals(listOf(QueuedItem("a", "queued", "ma")), store.items.value)
    }

    @Test
    fun nonTextContent_yieldsBlankContent_editDisabledByUiContract() = runTest {
        val rpc = FakeRpc()
        val store = QueueStore(scope = this.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        store.applyControlFrame(
            buildJsonObject {
                put("type", "projection"); put("sessionId", "s1")
                put("changes", buildJsonArray {
                    add(buildJsonObject {
                        put("key", "inbox")
                        put("val", buildJsonObject {
                            put("next-turn", buildJsonArray {
                                add(buildJsonObject {
                                    put("id", "img1"); put("placement", "queued")
                                    put("content", buildJsonArray {
                                        add(buildJsonObject { put("type", "image"); put("mediaType", "image/png") })
                                        add(buildJsonObject { put("type", "text"); put("text", "图注") })
                                    })
                                })
                            })
                        })
                    })
                })
            },
            sessionId = "s1",
        )
        // 含非文本块 → content 置空（QueueDock 依此禁用「编辑」）
        assertEquals("", store.items.value.single().content)
    }

    // ---- 入队（session/prompt mode=queue）----

    @Test
    fun enqueue_sendsPromptQueueWithTextContent() = runTest {
        val rpc = FakeRpc(); rpc.enqueueSuccess()
        val store = QueueStore(scope = this.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        store.enqueue("你好")
        advanceUntilIdle()
        val (name, args) = rpc.calls.single()
        assertEquals("session/prompt", name)
        assertEquals("s1", args["sessionId"]?.let { Json.decodeFromString(kotlinx.serialization.json.JsonPrimitive.serializer(), it.toString()).content })
        assertEquals("queue", args.str("mode"))
        assertEquals("你好", (args["content"] as JsonArray).first().jsonObject.str("text"))
        assertTrue((args["content"] as JsonArray).size == 1)
    }

    @Test
    fun enqueue_failure_writesOpError() = runTest {
        val rpc = FakeRpc(); rpc.enqueueFailure()
        val store = QueueStore(scope = this.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        store.enqueue("你好")
        advanceUntilIdle()
        assertEquals("入队失败，请重试。", store.opError.value)
        store.clearError()
        assertNull(store.opError.value)
    }

    // ---- updateQueue 三动作：rpc 参数 + 乐观镜像 ----

    @Test
    fun steer_sendsSteerAction_andOptimisticallyFlipsPlacement() = runTest {
        val rpc = FakeRpc(); rpc.enqueueSuccess()
        val store = seeded(rpc, this)
        store.steer("a")
        // 乐观：placement 立即变 steering（宿主投影帧随后权威覆盖）
        assertEquals("steering", store.items.value.first { it.id == "a" }.placement)
        advanceUntilIdle()
        val (name, args) = rpc.calls.single()
        assertEquals("session/updateQueue", name)
        assertEquals("s1", args.str("sessionId"))
        assertEquals("a", args.str("itemId"))
        assertEquals("steer", args["action"]?.jsonObject?.str("kind"))
        assertEquals("steering", store.items.value.first { it.id == "a" }.placement)
    }

    @Test
    fun remove_sendsRemoveAction_andOptimisticallyDropsItem() = runTest {
        val rpc = FakeRpc(); rpc.enqueueSuccess()
        val store = seeded(rpc, this)
        store.remove("a")
        assertTrue(store.items.value.none { it.id == "a" })
        advanceUntilIdle()
        val (name, args) = rpc.calls.single()
        assertEquals("session/updateQueue", name)
        assertEquals("remove", args["action"]?.jsonObject?.str("kind"))
    }

    @Test
    fun edit_sendsTextContentAction_andOptimisticallyReplacesText() = runTest {
        val rpc = FakeRpc(); rpc.enqueueSuccess()
        val store = seeded(rpc, this)
        store.edit("b", "改好的文本")
        assertEquals("改好的文本", store.items.value.first { it.id == "b" }.content)
        advanceUntilIdle()
        val (name, args) = rpc.calls.single()
        assertEquals("session/updateQueue", name)
        val action = args["action"]?.jsonObject
        assertEquals("edit", action?.str("kind"))
        assertEquals("改好的文本", (action?.get("content") as JsonArray).single().jsonObject.str("text"))
    }

    // ---- 失败回滚 ----

    @Test
    fun steerFailure_rollsBackMirrorAndWritesEditFailedText() = runTest {
        val rpc = FakeRpc(); rpc.enqueueFailure()
        val store = seeded(rpc, this)
        store.steer("a")
        advanceUntilIdle()
        // 回滚到乐观前快照
        assertEquals("queued", store.items.value.first { it.id == "a" }.placement)
        assertEquals("插话发送失败，请重试。", store.opError.value)
    }

    @Test
    fun removeFailure_restoresRemovedItemAndWritesRemoveFailedText() = runTest {
        val rpc = FakeRpc(); rpc.enqueueFailure()
        val store = seeded(rpc, this)
        store.remove("a")
        advanceUntilIdle()
        assertEquals(2, store.items.value.size)
        assertEquals("删除失败：这条消息可能已经开始发送。", store.opError.value)
    }

    @Test
    fun editFailure_restoresTextAndWritesEditFailedText() = runTest {
        val rpc = FakeRpc(); rpc.enqueueFailure()
        val store = seeded(rpc, this)
        store.edit("b", "新文本")
        advanceUntilIdle()
        assertEquals("mb", store.items.value.first { it.id == "b" }.content)
        assertEquals("编辑失败：这条消息可能已经开始发送。", store.opError.value)
    }

    @Test
    fun updateQueue_missingItem_skipsRpcSilently() = runTest {
        val rpc = FakeRpc()
        val store = seeded(rpc, this)
        store.remove("ghost")
        advanceUntilIdle()
        assertTrue(rpc.calls.isEmpty()) // 目标不在镜像：不发 rpc，也无失败文案
        assertNull(store.opError.value)
    }

    // ---- helpers ----

    /** 预置两条镜像（a=queued / b=steering）。 */
    private fun seeded(rpc: FakeRpc, scope: TestScope): QueueStore {
        val store = QueueStore(scope = scope.toScope(), sessionId = { "s1" }, rpc = rpc::invoke, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        store.applyControlFrame(
            buildJsonObject {
                put("type", "projection"); put("sessionId", "s1")
                put("changes", buildJsonArray {
                    add(buildJsonObject {
                        put("key", "inbox")
                        put("val", inboxValue(wireItem("a", "queued"), wireItem("b", "steering")))
                    })
                })
            },
            sessionId = "s1",
        )
        return store
    }

    private fun TestScope.toScope(): CoroutineScope = CoroutineScope(StandardTestDispatcher(testScheduler))

    private fun JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
}
