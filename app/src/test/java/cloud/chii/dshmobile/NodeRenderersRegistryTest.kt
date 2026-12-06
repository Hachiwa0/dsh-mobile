package cloud.chii.dshmobile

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
    fun `NodeKeys 常量反射清单非空且不少于原生 20 key 量级`() {
        // 反射清单本身可用性兜底：避免 isConst 过滤失效时测试空转
        assertTrue("NodeKeys 常量清单异常稀少：$allNodeKeys", allNodeKeys.size >= 20)
        // 原生 register-node-renderers.ts 的 20 个 node key 中，本 App 已有事件输入的
        // 必须以原生同文名出现在 NodeKeys（正名对照，任务 1.2）
        for (native in setOf(
            "user", "assistant-step", "tool-call", "command", "compaction",
            "model-retry", "steering", "system-prompt", "turn-process", "turn-trigger",
            "goal", "plan",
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
