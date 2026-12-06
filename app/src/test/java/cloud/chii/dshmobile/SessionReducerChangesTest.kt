package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.SessionReducer
import cloud.chii.dshmobile.domain.applyChangesSummary
import cloud.chii.dshmobile.domain.drainPendingChanges
import cloud.chii.dshmobile.domain.parseChangesSummary
import cloud.chii.dshmobile.model.ChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 指导书 A5 单测：workspace/changes 权威源分支（SessionReducerChanges.kt）。
 *
 * payload 依据（见 spike/golden/workspace-changes-native-sample.jsonl 注释）：
 *  - 事件 data={turn}（实抓）；summary 由 api/changes.summary 读回（源码推导形状）；
 *  - 帧信封与 DeliverablesCardLogicTest 同款（kind=event 顶层 / type+seq+data）。
 */
class SessionReducerChangesTest {

    private val json = Json

    private var seqCounter = 1L

    /** 喂一条合成事件帧（与既有 reducer 单测同款信封）。 */
    private fun eventFrame(type: String, data: kotlinx.serialization.json.JsonElement) =
        buildJsonObject {
            put("type", "event")
            put("event", buildJsonObject {
                put("type", type)
                put("seq", seqCounter++)
                put("data", data)
            })
        }

    /** 源码推导形状的 summary（含行数 / 二进制标记 / display 缺失回退三覆盖）。 */
    private fun summary(vararg files: kotlinx.serialization.json.JsonElement) = buildJsonObject {
        put("turn", 1)
        put("total", files.size)
        put("added", files.size * 10)
        put("deleted", files.size * 2)
        putJsonArray("files") { files.forEach { add(it) } }
    }

    // ---- parseChangesSummary：纯解析 ----

    @Test
    fun `summary 解析_路径与行数正确`() {
        val files = parseChangesSummary(summary(
            buildJsonObject { put("path", "a.md"); put("display", "a.md"); put("added", 10); put("deleted", 2) },
            buildJsonObject { put("path", "b.bin"); put("display", "b.bin"); put("added", 0); put("deleted", 0); put("binary", true) },
            buildJsonObject { put("path", "c.txt"); put("added", 1); put("deleted", 0); put("oversized", true) },
        ))
        assertNotNull(files)
        assertEquals(3, files!!.size)
        assertEquals("a.md", files[0].display)
        assertEquals(10, files[0].added)
        assertEquals(2, files[0].deleted)
        assertTrue(files[1].binary)
        assertTrue(files[2].oversized)
        // display 缺失回退 path
        assertEquals("c.txt", files[2].display)
    }

    @Test
    fun `summary 畸形输入整体拒绝`() {
        assertNull(parseChangesSummary(null))
        assertNull(parseChangesSummary(buildJsonObject { }))
        assertEquals(emptyList<ChatItem.ChangedFile>(), parseChangesSummary(buildJsonObject { putJsonArray("files") { } })) // 空 files（原生 isChangesSummary 允许）→ 空表不落卡
        assertNull(parseChangesSummary(summary(
            buildJsonObject { put("added", 1) }, // 缺 path
        )))
    }

    // ---- 事件分支：登记坐标，不落卡 ----

    @Test
    fun `workspace_changes 事件登记待拉取坐标`() {
        val r = SessionReducer("s1")
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { put("turn", 3L) }))
        assertEquals(mapOf(3L to 1L), r.drainPendingChanges())
        assertTrue(r.items().none { it is ChatItem.DeliverablesCard })
        // 取走后清空；同 turn 新事件覆盖旧坐标
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { put("turn", 3L) }))
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { put("turn", 4L) }))
        assertEquals(setOf(3L, 4L), r.drainPendingChanges().keys)
        assertEquals(emptyMap<Long, Long>(), r.drainPendingChanges())
        // 畸形 data（无 turn / turn<1）不登记
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { }))
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { put("turn", 0) }))
        assertTrue(r.drainPendingChanges().isEmpty())
    }

    // ---- 权威卡：路径集合正确 + 覆盖兜底卡（去重合并语义=整卡替换） ----

    @Test
    fun `权威卡落地_路径集合与行数正确_来源标记权威`() {
        val r = SessionReducer("s1")
        r.applyChangesSummary(1, summary(
            buildJsonObject { put("path", "a.md"); put("display", "a.md"); put("added", 10); put("deleted", 2) },
            buildJsonObject { put("path", "src/b.kt"); put("display", "src/b.kt"); put("added", 1); put("deleted", 1) },
        ))
        val card = r.items().filterIsInstance<ChatItem.DeliverablesCard>().single()
        assertEquals("tt1", card.key)
        assertEquals(listOf("a.md", "src/b.kt"), card.paths) // 权威序 = wire 序（display 序）
        assertEquals(listOf("a.md", "src/b.kt"), card.files.map { it.path })
        assertEquals(ChatItem.DeliverableSource.WorkspaceChanges, card.source)
        // 行数对：a.md +10/−2、b.kt +1/−1
        assertEquals(listOf(10 to 2, 1 to 1), card.files.map { it.added to it.deleted })
    }

    @Test
    fun `权威卡与工具聚合去重合并_整卡覆盖不重复落卡`() {
        val r = SessionReducer("s1")
        val turnData = buildJsonObject { put("turn", 1L) }
        // 工具聚合先落兜底卡（write /ws/w.txt + bash 改的 /ws/x.sh 工具侧看不见）
        r.applyFrame(eventFrame("turn/start", turnData))
        r.applyFrame(eventFrame("tool/call", buildJsonObject {
            put("callId", "c1"); put("name", "write"); put("turn", 1L)
            put("arguments", """{"file_path":"/ws/w.txt","content":"x"}""")
        }))
        r.applyFrame(eventFrame("tool/result", buildJsonObject {
            put("callId", "c1")
            put("message", buildJsonObject { put("toolCallId", "c1") })
        }))
        r.applyFrame(eventFrame("turn/end", turnData))
        assertEquals(ChatItem.DeliverableSource.ToolAggregate, r.items().filterIsInstance<ChatItem.DeliverablesCard>().single().source)
        // summary 到达（含 bash 改的文件 + 与工具重叠的 w.txt）→ 整卡覆盖，无双卡不重复
        r.applyChangesSummary(1, summary(
            buildJsonObject { put("path", "/ws/w.txt"); put("display", "/ws/w.txt"); put("added", 1); put("deleted", 0) },
            buildJsonObject { put("path", "/ws/x.sh"); put("display", "/ws/x.sh"); put("added", 5); put("deleted", 0) },
        ))
        val cards = r.items().filterIsInstance<ChatItem.DeliverablesCard>()
        assertEquals(1, cards.size)
        val card = cards.single()
        assertEquals(ChatItem.DeliverableSource.WorkspaceChanges, card.source)
        // 权威集合 = 事件清单（w.txt 只出现一次，与工具聚合按 display 去重）
        assertEquals(listOf("/ws/w.txt", "/ws/x.sh"), card.paths)
    }

    // ---- 兜底回归：权威卡已落地时 turn/end 聚合让位 ----

    @Test
    fun `权威卡先落地_turn_end 兜底聚合不覆盖`() {
        val r = SessionReducer("s1")
        val turnData = buildJsonObject { put("turn", 1L) }
        r.applyFrame(eventFrame("turn/start", turnData))
        r.applyFrame(eventFrame("workspace/changes", buildJsonObject { put("turn", 1L) }))
        r.applyChangesSummary(1, summary(
            buildJsonObject { put("path", "only.txt"); put("display", "only.txt"); put("added", 1); put("deleted", 0) },
        ))
        // 之后的 turn/end（含工具聚合结果）不得覆盖权威清单
        r.applyFrame(eventFrame("tool/call", buildJsonObject {
            put("callId", "c1"); put("name", "write"); put("turn", 1L)
            put("arguments", """{"file_path":"/ws/late.txt","content":"x"}""")
        }))
        r.applyFrame(eventFrame("tool/result", buildJsonObject {
            put("callId", "c1")
            put("message", buildJsonObject { put("toolCallId", "c1") })
        }))
        r.applyFrame(eventFrame("turn/end", turnData))
        val card = r.items().filterIsInstance<ChatItem.DeliverablesCard>().single()
        assertEquals(listOf("only.txt"), card.paths)
        assertEquals(ChatItem.DeliverableSource.WorkspaceChanges, card.source)
    }

    // ---- 兜底回归：无事件时旧行为不变 ----

    @Test
    fun `无 workspace_changes 时兜底行为不变_工具聚合落卡`() {
        val r = SessionReducer("s1")
        val turnData = buildJsonObject { put("turn", 1L) }
        r.applyFrame(eventFrame("turn/start", turnData))
        r.applyFrame(eventFrame("tool/call", buildJsonObject {
            put("callId", "c1"); put("name", "edit"); put("turn", 1L)
            put("arguments", """{"file_path":"/ws/b.kt","old_string":"a","new_string":"b"}""")
        }))
        r.applyFrame(eventFrame("tool/result", buildJsonObject {
            put("callId", "c1")
            put("message", buildJsonObject { put("toolCallId", "c1") })
        }))
        r.applyFrame(eventFrame("turn/end", turnData))
        val card = r.items().filterIsInstance<ChatItem.DeliverablesCard>().single()
        assertEquals(listOf("/ws/b.kt"), card.paths)
        assertEquals(ChatItem.DeliverableSource.ToolAggregate, card.source)
        assertTrue(card.files.isEmpty()) // 兜底卡不带行数（渲染只显示路径）
        // summary 畸形/空 → 卡保持兜底原样
        r.applyChangesSummary(1, null)
        r.applyChangesSummary(1, buildJsonObject { putJsonArray("files") { } })
        assertEquals(card, r.items().filterIsInstance<ChatItem.DeliverablesCard>().single())
    }
}
