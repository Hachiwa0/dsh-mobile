package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.RemoteSpec
import cloud.chii.dshmobile.store.CatalogCommand
import cloud.chii.dshmobile.store.CatalogSkill
import cloud.chii.dshmobile.store.CommandCatalogLogic
import cloud.chii.dshmobile.store.CommandCatalogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务 4.3「动态命令目录」单测：目录折叠（commands/list 初始 + commands/change 增删）、
 * 技能分组、同名先判命令、离线兜底、过滤别名。rpc 以可编程假实现注入（同 QueueStoreTest 风格）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CommandCatalogTest {

    /** 可编程 rpc 假实现：按端点名路由到当前脚本值（可中途换值模拟 commands/change 后的重拉）。 */
    private class FakeRpc {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        var commandsValue: JsonArray = buildJsonArray { }
        var skillsValue: JsonObject = buildJsonObject { put("skills", buildJsonArray { }) }
        var failCommands = false

        suspend fun invoke(spec: RemoteSpec, args: JsonObject): JsonObject {
            calls.add(spec.name to args)
            return when (spec.name) {
                "commands/list" -> {
                    if (failCommands) throw IllegalStateException("gateway/unauthorized")
                    buildJsonObject { put("value", commandsValue) }
                }
                "skills/list" -> buildJsonObject { put("value", skillsValue) }
                else -> throw AssertionError("未预期的 rpc 调用：${spec.name}")
            }
        }
    }

    private fun TestScope.toScope(): CoroutineScope = StandardTestDispatcher(testScheduler).let { CoroutineScope(it) }

    private fun store(rpc: FakeRpc) = CommandCatalogStore(
        scope = CoroutineScope(StandardTestDispatcher()),
        sessionId = { "s1" },
        rpc = rpc::invoke,
        ioDispatcher = Dispatchers.Unconfined,
    )

    /** 组一个 commands/list 回值元素（CommandDescriptor wire 形态）。 */
    private fun cmdJson(name: String, defId: String? = null, description: String = "d-$name"): JsonObject =
        buildJsonObject {
            put("name", name)
            put("description", description)
            if (defId != null) put("definitionId", defId)
        }

    private fun cmd(name: String, defId: String? = null) = CatalogCommand(defId, name, "d-$name")

    // ---- 目录折叠：list 初始 + change 增删 ----

    @Test
    fun initialList_thenChangeEventRepulls_andFoldsAddRemove() = runTest {
        val rpc = FakeRpc()
        rpc.commandsValue = buildJsonArray {
            add(cmdJson("goal", "@deepseek-ai/dsh-command-goal"))
            add(cmdJson("compact", "@deepseek-ai/dsh-command-compact"))
        }
        val s = store(rpc)
        s.ensureLoaded()
        advanceUntilIdle()
        // rpc 信封：commands/list 顶层直传 {agentId}
        assertEquals("commands/list" to buildJsonObject { put("agentId", "s1") }, rpc.calls[0])
        assertEquals(listOf("goal", "compact"), s.commands.value.map { it.name })
        assertTrue(s.loaded.value)
        // skills/list 一并拉取（fake rpc 收到的是 spec.wrap 之前的内层参数；request 信封由
        // DshGateway.rpc 统一加壳——RemoteSpec.SKILLS_LIST = wrappedIn("request")）
        assertEquals("skills/list" to buildJsonObject { put("sessionId", "s1") }, rpc.calls[1])
        // 信封断言：skills/list 加 request 壳、commands/list 顶层直传（RemoteSpec 表为准）
        assertEquals(
            buildJsonObject { putJsonObject("request") { put("sessionId", "s1") } },
            RemoteSpec.SKILLS_LIST.pack(buildJsonObject { put("sessionId", "s1") }),
        )
        assertEquals(
            buildJsonObject { put("agentId", "s1") },
            RemoteSpec.COMMANDS_LIST.pack(buildJsonObject { put("agentId", "s1") }),
        )

        // commands/change（空 payload 事件帧）→ 软失效重拉：目录增（export）删（compact）
        rpc.commandsValue = buildJsonArray {
            add(cmdJson("goal", "@deepseek-ai/dsh-command-goal"))
            add(cmdJson("export", "@deepseek-ai/dsh-session-log-export"))
        }
        s.observeFrame(buildJsonObject {
            put("type", "event")
            put("event", buildJsonObject { put("type", "commands/change") })
        })
        advanceUntilIdle()
        assertEquals(2, rpc.calls.size / 2) // change 后 commands/list + skills/list 各再拉一次
        assertEquals(listOf("goal", "export"), s.commands.value.map { it.name })
    }

    @Test
    fun nonCommandEventFrame_ignored() = runTest {
        val rpc = FakeRpc()
        val s = store(rpc)
        s.ensureLoaded(); advanceUntilIdle()
        val callsAfterLoad = rpc.calls.size
        s.observeFrame(buildJsonObject {
            put("type", "event")
            put("event", buildJsonObject { put("type", "plan/mode") })
        })
        advanceUntilIdle()
        assertEquals(callsAfterLoad, rpc.calls.size) // 非 commands/change 不触发重拉
    }

    // ---- 技能分组 + 同名先判命令 ----

    @Test
    fun skillsGetOwnGroup_sameNameCommandWins() = runTest {
        val items = CommandCatalogLogic.buildMenuItems(
            commands = listOf(cmd("deploy"), cmd("goal", "@deepseek-ai/dsh-command-goal")),
            skills = listOf(CatalogSkill("deploy", "部署技能"), CatalogSkill("mathmodel", "建模工作流")),
        )
        // 同名 deploy：只出命令行（原生 order：命令 1 / 技能 2，先判命令）
        assertEquals(1, items.count { it.name == "deploy" })
        assertEquals(CommandCatalogLogic.Kind.Command, items.first { it.name == "deploy" }.kind)
        // 技能行进 Skills 组
        val math = items.first { it.name == "mathmodel" }
        assertEquals(CommandCatalogLogic.Kind.Skill, math.kind)
        assertEquals(CommandCatalogLogic.GROUP_SKILLS, math.group)
        assertEquals("/mathmodel", math.title)
        // 组序 Add → Commands → Skills（goal 在 Add 组且排最前）
        assertEquals(CommandCatalogLogic.GROUP_ADD, items.first().group)
        assertEquals("goal", items.first().name)
    }

    @Test
    fun groupFolding_byDefinitionId_addVsCommands() {
        assertEquals(CommandCatalogLogic.GROUP_ADD, CommandCatalogLogic.groupOf(cmd("goal", "@deepseek-ai/dsh-command-goal")))
        assertEquals(CommandCatalogLogic.GROUP_ADD, CommandCatalogLogic.groupOf(cmd("plan", "@deepseek-ai/dsh-plan-mode")))
        assertEquals(CommandCatalogLogic.GROUP_ADD, CommandCatalogLogic.groupOf(cmd("feedback", "@deepseek-ai/dsh-command-feedback")))
        assertEquals(CommandCatalogLogic.GROUP_COMMANDS, CommandCatalogLogic.groupOf(cmd("compact", "@deepseek-ai/dsh-command-compact")))
        // 未知插件命令（无 definitionId）→ Commands 组
        assertEquals(CommandCatalogLogic.GROUP_COMMANDS, CommandCatalogLogic.groupOf(cmd("custom-plugin-cmd")))
        // 目录显式下发 group 优先（防御式，未来 wire 扩展）
        assertEquals("Custom", CommandCatalogLogic.groupOf(CatalogCommand(null, "x", "", group = "Custom")))
    }

    // ---- 离线兜底 ----

    @Test
    fun loadFailure_fallsBackToBuiltinSix() = runTest {
        val rpc = FakeRpc()
        rpc.failCommands = true
        val s = store(rpc)
        s.ensureLoaded()
        advanceUntilIdle()
        assertFalse(s.loaded.value)
        assertTrue(s.commands.value.isEmpty())
        // effective 折叠 → 内置六命令（离线兜底，顺序对齐原生：goal/plan/feedback/compact/permission/export）
        val effective = CommandCatalogLogic.effectiveCommands(s.commands.value, s.loaded.value)
        assertEquals(listOf("goal", "plan", "feedback", "compact", "permission", "export"), effective.map { it.name })
        // 兜底行也带 definitionId → 分组/别名折叠一致（permission 由本地固定项顶替，命令行 5 + 本地 1）
        val items = CommandCatalogLogic.buildMenuItems(effective, emptyList())
        assertEquals(5, items.count { it.kind == CommandCatalogLogic.Kind.Command })
        assertEquals(1, items.count { it.kind == CommandCatalogLogic.Kind.LocalPermission })
        assertTrue(items.none { it.group == CommandCatalogLogic.GROUP_SKILLS })
    }

    @Test
    fun emptyCatalog_alsoFallsBack() {
        val effective = CommandCatalogLogic.effectiveCommands(emptyList(), loaded = true)
        assertEquals(6, effective.size)
    }

    // ---- 过滤别名 ----

    @Test
    fun filter_matchesNameOrAlias_catalogAliasOverridesBuiltin() {
        val items = CommandCatalogLogic.buildMenuItems(CommandCatalogLogic.fallbackCommands(), emptyList())
        // 内置中文别名兜底：目标 → goal；压缩 → compact
        assertEquals(listOf("goal"), CommandCatalogLogic.filterMenuItems("目标", items).map { it.name })
        assertEquals(listOf("compact"), CommandCatalogLogic.filterMenuItems("压缩", items).map { it.name })
        // 英文名 contains（大小写不敏感）
        assertTrue(CommandCatalogLogic.filterMenuItems("COMP", items).all { it.name == "compact" })
        // 目录下发 aliases 优先于内置表
        val custom = CatalogCommand(null, "goal", "d", aliases = listOf("指标"))
        assertEquals(listOf("指标"), CommandCatalogLogic.aliasesOf(custom))
        assertEquals(listOf("目标"), CommandCatalogLogic.aliasesOf(cmd("goal", "@deepseek-ai/dsh-command-goal")))
    }

    // ---- wire 防御式解析 ----

    @Test
    fun parseCommands_defensive_missingFieldsSkipped() {
        val root = buildJsonObject {
            put("value", buildJsonArray {
                add(cmdJson("ok", "@deepseek-ai/dsh-command-goal", "设定目标"))
                add(buildJsonObject { put("description", "no name") }) // 缺 name → 跳过
                add(buildJsonObject { put("name", "") }) // 空 name → 跳过
            })
        }
        val parsed = CommandCatalogLogic.parseCommands(root)
        assertEquals(1, parsed.size)
        assertEquals("ok", parsed[0].name)
        assertEquals("设定目标", parsed[0].description)
        // 非数组 / 非对象 → 空表
        assertEquals(0, CommandCatalogLogic.parseCommands(buildJsonObject { put("value", "junk") }).size)
        assertEquals(0, CommandCatalogLogic.parseCommands(null).size)
    }

    @Test
    fun parseSkills_defensive() {
        val root = buildJsonObject {
            put("value", buildJsonObject {
                put("skills", buildJsonArray {
                    add(buildJsonObject { put("name", "ctf-web"); put("description", "web 攻防"); put("modelInvocable", true) })
                    add(buildJsonObject { put("description", "no name") })
                })
            })
        }
        val parsed = CommandCatalogLogic.parseSkills(root)
        assertEquals(listOf(CatalogSkill("ctf-web", "web 攻防")), parsed)
    }

    @Test
    fun permissionLocalItem_replacesCatalogPermissionCommand() {
        val items = CommandCatalogLogic.buildMenuItems(
            commands = CommandCatalogLogic.fallbackCommands(),
            skills = emptyList(),
        )
        val perms = items.filter { it.name == "permission" }
        assertEquals(1, perms.size) // 目录 permission 命令被本地固定项顶替，不双行
        assertEquals(CommandCatalogLogic.Kind.LocalPermission, perms[0].kind)
    }

    @Test
    fun reset_clearsCatalog() = runTest {
        val rpc = FakeRpc()
        rpc.commandsValue = buildJsonArray { add(cmdJson("goal", "@deepseek-ai/dsh-command-goal")) }
        val s = store(rpc)
        s.ensureLoaded(); advanceUntilIdle()
        assertTrue(s.loaded.value)
        s.reset()
        assertFalse(s.loaded.value)
        assertTrue(s.commands.value.isEmpty())
        assertTrue(s.skills.value.isEmpty())
    }
}
