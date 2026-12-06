package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.ChatNodeFolder
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.ChatNodeRenderers
import cloud.chii.dshmobile.model.NodeKeys
import cloud.chii.dshmobile.ui.components.installChatNodeRenderers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// 任务 1.2：renderer 注册完整性（普通 JUnit，不起 Compose）——
// registry 注册过的 kind 必须覆盖 NodeKeys 常量表全量（= reducer 可能产出的全部 kind：
// ChatNodeFolder.kindOf 对每个 ChatItem 子类都落到 NodeKeys 常量，NoteRow 的 nodeKind
// 也只取 NodeKeys 常量，见 SessionReducerEvents）。此后 reducer 新增任何 kind 而
// NodeRenderers 未注册，本测试先红——消息列表回落占位 renderer 不再是唯一防线。
// kind 清单用反射从 NodeKeys 取（const String 属性），新增常量自动纳入断言。
class NodeRenderersRegistryTest {

    // NodeKeys 全部 String 常量（即 reducer 可能产出的 kind 全集；工程无 kotlin-reflect，走 Java 反射）。 
    private val allNodeKeys: List<String> =
        NodeKeys::class.java.fields
            .filter { it.type == String::class.java }
            .map { it.get(null) as String }
            .sorted()

    @Test
    fun `NodeKeys 常量反射清单非空且注册数回落原生区间`() {
        // A8 验收：注册节点数回落 15–18（原生 transcript 15 key）；当前 = 17
        assertTrue("NodeKeys 常量清单异常稀少：$allNodeKeys", allNodeKeys.size >= 15)
        assertTrue("NodeKeys 常量数超出验收区间（15–18）：${allNodeKeys.size}", allNodeKeys.size <= 18)
        // 原生 register-node-renderers.ts 的 node key 中，本 App 已有事件输入的
        // 必须以原生同文名出现在 NodeKeys（正名对照，任务 1.2）
        for (native in setOf(
            "user", "assistant-step", "tool-call", "command", "compaction",
            "model-retry", "steering", "system-prompt", "turn-process", "turn-trigger",
            // A8 丙后 "plan"/"todo" 常量已删（composer chip / dock 承载），改验乙类保留的 approval
            "goal", "approval",
        )) {
            assertTrue("NodeKeys 缺原生同名 kind：$native", native in allNodeKeys)
        }
    }

    @Test
    fun `安装后 registry 覆盖 NodeKeys 全部 kind`() {
        installChatNodeRenderers()
        val registered = ChatNodeRenderers.registry.registeredKinds()
        val missing = allNodeKeys - registered
        assertTrue("registry 缺注册的 kind：$missing", missing.isEmpty())
    }

    /**
     * A2 守护（指导书验收）：MODEL_RETRY / JOB / SCHEDULE / SUBAGENT_CATALOG 四个
     * 「真缺口 + 手机适配型」key 不得回落到 emoji 小行形态——
     *  - emoji 渲染器 MiniNoteRow/noteIcon 已整体删除（编译期保证不存在）；
     *  - 四 key 各自注册了专用 renderer（registry 覆盖 + 不在残留 NoteRow 共用集合内）。
     */
    @Test
    fun `四张实卡 key 不解析到 emoji 小行`() {
        installChatNodeRenderers()
        val registered = ChatNodeRenderers.registry.registeredKinds()
        for (key in setOf(
            NodeKeys.MODEL_RETRY, NodeKeys.JOB, NodeKeys.SCHEDULE, NodeKeys.SUBAGENT_CATALOG,
        )) {
            assertTrue("实卡 key 未注册专用 renderer：$key", key in registered)
            // NoteRow 共用渲染集合已不存在（A8 后仅剩 approval 单独注册）：
            // kindOf 对实卡 payload 的映射是专用 ChatItem 类型而非 NoteRow.nodeKind
            val folderKind = ChatNodeFolder.kindOf(
                when (key) {
                    NodeKeys.MODEL_RETRY -> ChatItem.RetryCard("k", 1, emptyList())
                    NodeKeys.JOB -> ChatItem.JobCard("k", "j", "l", null, "running", null, null, null)
                    NodeKeys.SCHEDULE -> ChatItem.ScheduleCard("k", "create", null)
                    else -> ChatItem.SubagentCatalogCard("k", emptyList())
                }
            )
            assertEquals("实卡 payload 未映射到专用 kind：$key", key, folderKind)
        }
        // NoteRow 小行仅剩 approval 一类（A8 甲/丙的其余 kind 已删；MiniNoteRow emoji 路径无存）
        assertEquals(
            NodeKeys.APPROVAL,
            ChatNodeFolder.kindOf(ChatItem.NoteRow("k", NodeKeys.APPROVAL, "x")),
        )
    }

    @Test
    fun `安装幂等 重复安装注册集不变`() {
        installChatNodeRenderers()
        val before = ChatNodeRenderers.registry.registeredKinds()
        installChatNodeRenderers()
        assertEquals(before, ChatNodeRenderers.registry.registeredKinds())
    }

    @Test
    fun `未注册 kind 回落占位 renderer 不抛异常`() {
        // fallback 契约：get 未注册 kind 返回占位（Render 需 Compose 环境，这里只验证取用不抛）
        val renderer = ChatNodeRenderers.registry.get("workflow-run")
        assertTrue(renderer != null)
    }
}
