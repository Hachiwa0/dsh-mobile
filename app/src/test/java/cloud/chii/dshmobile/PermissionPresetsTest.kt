package cloud.chii.dshmobile

import cloud.chii.dshmobile.data.FULL_ACCESS_PRESET
import cloud.chii.dshmobile.data.PresetOptionUi
import cloud.chii.dshmobile.data.parsePermissionCatalog
import cloud.chii.dshmobile.data.parsePermissionSelection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 权限预设解析测试（fix-picker；线格式对标 @deepseek-ai/dsh-permission-presets types.ts）：
 *  - parsePermissionCatalog：options[] 的 value/name/description 透传与缺省；
 *  - isFullAccess 标记：仅 value == 'danger-full-access'（presentation.ts FULL_ACCESS_PRESET）；
 *  - parsePermissionSelection：投影包裹 {permissions:{currentValue}} 与裸 {currentValue} 两形态。
 */
class PermissionPresetsTest {

    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s) as JsonObject

    // ---- parsePermissionCatalog ----

    @Test
    fun catalog_parsesOptionsNameAndDescription() {
        val catalog = obj(
            """
            {
              "options": [
                { "value": "read-only", "name": "read-only", "description": "只能查看工作区内的文件" },
                { "value": "workspace-write", "name": "workspace-write" },
                { "value": "danger-full-access", "name": "danger-full-access", "description": "启用完全权限" }
              ],
              "defaultOptions": [{ "value": "workspace-write", "name": "workspace-write" }],
              "defaultPreset": "workspace-write"
            }
            """.trimIndent(),
        )
        val options = parsePermissionCatalog(catalog)
        assertEquals(3, options.size)
        assertEquals("read-only", options[0].value)
        assertEquals("read-only", options[0].name)
        assertEquals("只能查看工作区内的文件", options[0].description)
        // description 缺省 → null
        assertNull(options[1].description)
        assertEquals("workspace-write", options[1].name)
        assertEquals("启用完全权限", options[2].description)
        // 顺序即贡献顺序
        assertEquals(listOf("read-only", "workspace-write", "danger-full-access"), options.map { it.value })
    }

    @Test
    fun catalog_marksFullAccessOnlyForDangerFullAccess() {
        val catalog = obj(
            """
            {
              "options": [
                { "value": "read-only", "name": "read-only" },
                { "value": "workspace-write", "name": "workspace-write" },
                { "value": "danger-full-access", "name": "danger-full-access" }
              ]
            }
            """.trimIndent(),
        )
        val options = parsePermissionCatalog(catalog)
        assertFalse(options[0].isFullAccess)
        assertFalse(options[1].isFullAccess)
        assertTrue(options[2].isFullAccess)
        assertEquals(FULL_ACCESS_PRESET, "danger-full-access")
    }

    @Test
    fun catalog_nameFallsBackToValue_andSkipsBrokenEntries() {
        val catalog = obj(
            """
            {
              "options": [
                { "name": "no value key" },
                { "value": "auto", "name": "Auto review" },
                { "value": "custom" }
              ]
            }
            """.trimIndent(),
        )
        val options = parsePermissionCatalog(catalog)
        // 缺 value 的条目跳过；name 缺省回退 value
        assertEquals(listOf("auto", "custom"), options.map { it.value })
        assertEquals("Auto review", options[0].name)
        assertEquals("custom", options[1].name)
    }

    @Test
    fun catalog_missingOptionsYieldsEmpty() {
        assertEquals(emptyList<PresetOptionUi>(), parsePermissionCatalog(obj("""{"defaultPreset":"x"}""")))
        assertEquals(emptyList<PresetOptionUi>(), parsePermissionCatalog(obj("""{"options":[]}""")))
    }

    // ---- parsePermissionSelection ----

    @Test
    fun selection_wrappedProjectionForm() {
        val v = obj("""{"permissions":{"currentValue":"workspace-write"}}""")
        assertEquals("workspace-write", parsePermissionSelection(v))
    }

    @Test
    fun selection_bareForm() {
        val v = obj("""{"currentValue":"danger-full-access"}""")
        assertEquals("danger-full-access", parsePermissionSelection(v))
    }

    @Test
    fun selection_wrappedFormWinsOverBare() {
        val v = obj("""{"permissions":{"currentValue":"a"},"currentValue":"b"}""")
        assertEquals("a", parsePermissionSelection(v))
    }

    @Test
    fun selection_missingYieldsNull() {
        assertNull(parsePermissionSelection(obj("""{}""")))
        assertNull(parsePermissionSelection(obj("""{"permissions":{}}""")))
        assertNull(parsePermissionSelection(obj("""{"permissions":{"currentValue":null}}""")))
    }
}
