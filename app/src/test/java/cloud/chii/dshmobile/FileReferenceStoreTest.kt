package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.store.FileReferenceLogic
import cloud.chii.dshmobile.store.FileReferenceStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.2：FileReferenceStore 防抖拉取单测（虚拟时间）——
 * 300ms 窗口内连续 query 只发末次 rpc；query 变更取消在途延迟任务；会话未打开不发 rpc。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileReferenceStoreTest {

    /** fileReferences/list 的应答（两候选）。 */
    private val wire: JsonObject = buildJsonObject {
        put("value", buildJsonArray {
            add(buildJsonObject { put("path", "app"); put("kind", "directory") })
            add(buildJsonObject { put("path", "README.md"); put("kind", "file") })
        })
    }

    @Test
    fun `debounce collapses rapid queries into last rpc`() = runTest {
        val calls = mutableListOf<Pair<String, String>>() // (端点, query)
        val store = FileReferenceStore(
            scope = backgroundScope,
            sessionId = { "s1" },
            rpc = { spec, args ->
                calls.add(spec.name to args.toString())
                wire
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        store.request("a")
        advanceTimeBy(100)
        store.request("ap")
        advanceTimeBy(100)
        store.request("app") // 窗口内第三次：前两次的延迟任务被取消
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, calls.size)
        assertTrue(calls.single().first == RemoteSpec.FILE_REFERENCES_LIST.name)
        assertTrue(calls.single().second.contains("app"))
        assertEquals(FileReferenceLogic.parseCandidates(wire), store.candidates.value)
    }

    @Test
    fun `request without session does not rpc`() = runTest {
        var calls = 0
        val store = FileReferenceStore(
            scope = backgroundScope,
            sessionId = { null },
            rpc = { _, _ -> calls++; wire },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        store.request("a")
        advanceTimeBy(400)
        runCurrent()
        assertEquals(0, calls)
        assertEquals(0, store.candidates.value.size)
    }

    @Test
    fun `rpc failure clears candidates`() = runTest {
        val store = FileReferenceStore(
            scope = backgroundScope,
            sessionId = { "s1" },
            rpc = { _, _ -> throw IllegalStateException("gateway down") },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        store.request("a")
        advanceTimeBy(400)
        runCurrent()
        assertEquals(0, store.candidates.value.size) // 失败静默清空（菜单消失，不打断输入）
    }

    @Test
    fun `reset cancels pending request and clears candidates`() = runTest {
        var calls = 0
        val store = FileReferenceStore(
            scope = backgroundScope,
            sessionId = { "s1" },
            rpc = { _, _ -> calls++; wire },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        store.candidates.value = listOf(cloud.chii.dshmobile.store.FileRefCandidate("x", false))
        store.request("a")
        store.reset() // 防抖窗口内 reset：延迟任务取消，rpc 不再发出
        advanceTimeBy(400)
        runCurrent()
        assertEquals(0, calls)
        assertEquals(0, store.candidates.value.size)
    }
}
