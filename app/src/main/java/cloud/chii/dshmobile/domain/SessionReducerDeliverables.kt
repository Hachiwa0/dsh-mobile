package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import cloud.chii.dshmobile.model.toolItems
import cloud.chii.dshmobile.model.ToolStatus
import kotlinx.collections.immutable.mutate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull

/**
 * 任务 4.7「turn 尾变更文件卡」（审计方案 §5 阶段 4.7）：
 * reducer 在 turn/end 时聚合本回合成功 write / edit / apply_patch 调用的目标路径集合，
 * 产出 ChatItem.DeliverablesCard（原生参照 dsh-client-ui-deliverables/src/client/
 * turn-deliverables.ts 的 deliverables 节点；原生以 turn-tail 挂载点挂回合尾，安卓无该
 * 挂载点 → reducer 直接落卡，差异已登记在 ChatItem.DeliverablesCard 注释）。
 *
 * 聚合口径（对齐原生 mutationPath/producedForClosing）：
 *  - 只认本回合（tool/call data.turn 相同值）、已成功结算（status != Error）的工具行；
 *  - write 要求 arguments.content 为字符串（原生同款校验）；edit 要求 old_string/new_string
 *    为非空字符串且不等；apply_patch 取 arguments.file_path / arguments.path / meta.path；
 *  - meta.path（dsh-tool-fs 记录的绝对路径）优先于入参路径（原生 mutationResultPath 同序）；
 *  - 路径按 first-seen 顺序去重：同回合先写后改同一文件只算一条；
 *  - 失败结果、read/bash 等非变更工具、畸形 JSON 一律不贡献路径。
 * 全部为纯函数（无 Android / Compose 依赖），可直接 JVM 单测。
 */

// 参与聚合的变更类工具名（对齐安卓 ToolViewDispatcher 的 FileMutation 专名表）。
private val mutationToolNames = setOf("write", "edit", "apply_patch")

// 严格字符串读取：只接受 JSON string（对齐 ToolViewData.strictString 的防 JsonNull 口径）。
private fun JsonElement?.strictString(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

// 防御式把原样 JSON 字符串解析成 JsonObject；null / 空串 / 畸形 JSON 一律 null，绝不抛。
private fun parseObj(raw: String?): JsonObject? {
    if (raw.isNullOrBlank()) return null
    return runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(raw) as? JsonObject
    }.getOrNull()
}

/**
 * 单次变更调用的目标路径（原生 turn-deliverables.ts mutationPath 同口径 + meta.path 回退）。
 * @param name 工具名；@param arguments tool/call 的入参原样 JSON；@param meta tool/result 的 meta 原样 JSON。
 * @return 提取到的路径；不满足变更条件 / 字段缺失 / 畸形输入 → null。
 */
fun deliverablePath(name: String, argumentsJson: String?, metaJson: String?): String? {
    if (name !in mutationToolNames) return null
    val args = parseObj(argumentsJson)
    // write：必须有字符串 content（原生防止把空壳调用当变更）；edit：old/new 非空且不等；
    // apply_patch 只要求带路径（补丁文本本身即变更意图）。
    val argPath = when (name) {
        "write" -> args?.get("content")?.strictString()?.let { args.str("file_path") }
        "edit" -> {
            val oldStr = args?.get("old_string")?.strictString()
            val newStr = args?.get("new_string")?.strictString()
            if (!oldStr.isNullOrEmpty() && newStr != null && oldStr != newStr) args.str("file_path") else null
        }
        else -> args?.str("file_path") ?: args?.str("path")
    }
    // meta.path（宿主记录的绝对路径）优先；无 meta.path 时回退入参路径（原生 mutationResultPath）。
    return parseObj(metaJson)?.str("path") ?: argPath
}

/**
 * 回合 → 变更路径集合（first-seen 去重保序）。折叠组内的 ToolResult 同样参与
 * （foldTurn 只是把行收进 ProcessGroup.items，字段链路不变）。
 */
fun turnMutationPaths(items: List<ChatItem>, turn: Long): List<String> {
    val paths = ArrayList<String>()
    val seen = HashSet<String>()
    for (item in items) {
        // 直接工具行与已折叠进回合组的工具行都算本回合产出
        val candidates = when (item) {
            is ChatItem.ToolResult -> listOf(item)
            is ChatItem.ProcessGroup -> item.toolItems()
            else -> emptyList()
        }
        for (tr in candidates) {
            if (tr.turn != turn || tr.status == ToolStatus.Error) continue
            val p = deliverablePath(tr.name, tr.arguments, tr.meta) ?: continue
            if (seen.add(p)) paths.add(p)
        }
    }
    return paths
}

/** 折叠口径（方案：四行后折叠计数）：超过 [LIMIT] 行收起，尾行显示「还有 N 个文件」。 */
object DeliverablesFold {
    /** 折叠阈值：默认展示前 4 行，其余折叠为计数行。 */
    const val LIMIT = 4

    /** 可见行 + 折叠计数。@return Pair(前 N 条路径, 折叠的剩余条数)。 */
    fun fold(paths: List<String>): Pair<List<String>, Int> =
        if (paths.size <= LIMIT) paths to 0 else paths.take(LIMIT) to (paths.size - LIMIT)
}

/**
 * reducer 扩展：turn/end 时落「本轮变更文件」卡（无可落路径时不落卡、不占位）。
 * 卡固定插在消息流末尾（turn 尾语义）；同回合重放 / 重复 turn/end 先摘旧卡防 LazyColumn
 * 重复 key（与 foldTurn 的 D-m14 防御同款）。
 */
internal fun SessionReducer.emitTurnDeliverables(turnNo: Long) {
    // A5：权威卡已落地（或坐标已登记、等 summary 覆盖）→ 兜底聚合让位，不覆盖权威清单。
    // 但若权威 summary 最终拉不到（旧 Host / 拉取失败），turn/end 时无权威卡 → 仍落兜底。
    if (turnNo in authoritativeTurns) return
    val hasAuthoritative = _items.any { it is ChatItem.DeliverablesCard && it.turn == turnNo && it.source == ChatItem.DeliverableSource.WorkspaceChanges }
    if (hasAuthoritative) return
    val paths = turnMutationPaths(_items, turnNo)
    if (paths.isEmpty()) return
    val key = "tt$turnNo"
    _items = _items.mutate { list ->
        val oldIdx = list.indexOfFirst { it is ChatItem.DeliverablesCard && it.key == key }
        if (oldIdx >= 0) list.removeAt(oldIdx)
        // 兜底卡：source=ToolAggregate（renderer 加「仅工具调用」角标，防误当全集）
        list.add(ChatItem.DeliverablesCard(
            key = key,
            turn = turnNo,
            paths = paths,
            source = ChatItem.DeliverableSource.ToolAggregate,
        ))
    }
}
