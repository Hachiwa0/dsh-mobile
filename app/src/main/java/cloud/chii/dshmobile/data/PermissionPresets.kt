package cloud.chii.dshmobile.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 权限预设解析（对标 @deepseek-ai/dsh-client-ui-permission-presets：types.ts PresetOption /
 * PermissionCatalog + presentation.ts FULL_ACCESS_PRESET；线格式 permissionPresets/catalog）：
 *  - catalog：`{options:[{value,name,description?}], defaultOptions, defaultPreset}`，
 *    本端只消费 options[]（顺序即贡献顺序）；
 *  - 当前值：会话投影 permissions.currentValue——同时受理
 *    `{"permissions":{"currentValue":…}}`（投影包裹形态）与 `{"currentValue":…}`（裸投影形态）；
 *  - 切换 = `/permission <value>` 命令（VM 侧提交；本层只解析 + 供 UI 回传 value）。
 */

/** 需要显式风险确认的 preset 机器值（对标 presentation.ts:4 FULL_ACCESS_PRESET）。 */
const val FULL_ACCESS_PRESET = "danger-full-access"

/** 自动审查 preset（对标 presentation.ts:7 AUTO_REVIEW_PRESET；与完全权限同走确认层）。 */
const val AUTO_REVIEW_PRESET = "auto"

/**
 * 一个可选权限预设的 UI 行。name/description 按 wire 原样透传；
 * 内置 preset 的中文标签映射（对标 presentation.ts displayPermissionPreset）在 UI 层做。
 */
data class PresetOptionUi(
    val value: String,
    val name: String,
    val description: String?,
    /** value == FULL_ACCESS_PRESET；UI 侧据此先走确认复选框（PermissionSelect.tsx:135-141）。 */
    val isFullAccess: Boolean,
    /** 审查修复 B3：FULL_ACCESS 或 AUTO_REVIEW 都必须先确认（PermissionSelect.tsx:133）。 */
    val needsConfirmation: Boolean,
)

/** 内置 preset 的中文标签（对标 displayPermissionPreset 的内置映射）。 */
fun presetDisplayName(option: PresetOptionUi): String = when (option.value) {
    "read-only", "readOnly" -> "仅可查看"
    "workspace-write", "acceptEdits" -> "工作区内修改"
    FULL_ACCESS_PRESET -> "完全权限"
    AUTO_REVIEW_PRESET -> "自动审查"
    else -> option.name
}

/** 解析 permissionPresets/catalog 的 options[]；缺 value 的坏条目跳过，缺失整体返回空表。 */
fun parsePermissionCatalog(v: JsonObject): List<PresetOptionUi> =
    (v["options"] as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .mapNotNull { o ->
            val value = o.str("value") ?: return@mapNotNull null
            PresetOptionUi(
                value = value,
                name = o.str("name") ?: value,
                description = o.str("description"),
                isFullAccess = value == FULL_ACCESS_PRESET,
                needsConfirmation = value == FULL_ACCESS_PRESET || value == AUTO_REVIEW_PRESET,
            )
        }

/**
 * 解析会话当前权限值：先读 `permissions.currentValue`（投影包裹形态），
 * 缺失再读裸 `currentValue`；两者皆缺返回 null（UI 据此隐藏入口）。
 */
fun parsePermissionSelection(v: JsonObject): String? =
    v["permissions"].obj()?.str("currentValue") ?: v.str("currentValue")
