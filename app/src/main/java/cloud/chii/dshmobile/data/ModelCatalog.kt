package cloud.chii.dshmobile.data

import cloud.chii.dshmobile.domain.ModelSel
import kotlinx.serialization.json.JsonObject

/** session/modelCatalog 数据模型与解析（线格式已用 spike/06-commands.mjs 验证）。 */

data class CatalogEffort(val id: String, val name: String)

data class CatalogModel(
    val id: String,
    val name: String,
    val efforts: List<CatalogEffort>,
    val defaultEffort: String?,
)

data class CatalogGroup(val id: String, val name: String, val models: List<CatalogModel>)

data class CatalogUi(
    val default: ModelSel?,
    val groups: List<CatalogGroup>,
)

fun parseCatalog(value: JsonObject): CatalogUi {
    val def = value["default"].obj()
    val groups = (value["groups"] as? kotlinx.serialization.json.JsonArray).orEmpty()
        .filterIsInstance<JsonObject>()
        .mapNotNull { g ->
            val gid = g.str("id") ?: return@mapNotNull null
            val models = (g["models"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                .filterIsInstance<JsonObject>()
                .mapNotNull { m ->
                    val mid = m.str("id") ?: return@mapNotNull null
                    val efforts = m["reasoning"].obj()?.get("efforts")
                        .let { it as? kotlinx.serialization.json.JsonArray }.orEmpty()
                        .filterIsInstance<JsonObject>()
                        .mapNotNull { e ->
                            val eid = e.str("id") ?: return@mapNotNull null
                            CatalogEffort(eid, e.str("name") ?: eid)
                        }
                    CatalogModel(mid, m.str("name") ?: mid, efforts, m["reasoning"].obj()?.str("defaultEffort"))
                }
            CatalogGroup(gid, g.str("name") ?: gid, models)
        }
    return CatalogUi(
        default = def?.str("model")?.let {
            ModelSel(def.str("provider").orEmpty(), it, def.str("reasoningEffort"))
        },
        groups = groups,
    )
}
