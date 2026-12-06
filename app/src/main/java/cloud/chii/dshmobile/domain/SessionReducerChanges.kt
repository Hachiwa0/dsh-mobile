package cloud.chii.dshmobile.domain

import cloud.chii.dshmobile.data.long
import cloud.chii.dshmobile.data.obj
import cloud.chii.dshmobile.data.str
import cloud.chii.dshmobile.model.ChatItem
import kotlinx.collections.immutable.mutate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull

/**
 * 指导书 A5：`workspace/changes` 接上——变更卡权威源分支。
 *
 * payload 结构（实抓样本 + 原生源码，见 spike/golden/workspace-changes-native-sample.jsonl
 * 与 docs/COVERAGE.md 登记行）：
 *  - 事件 `workspace/changes` 的 data 只有 { turn: number }（实抓自本机原生会话日志
 *    session-d5e98c22…，seq=1174/1483 两条），文件清单不在事件里——Host 把 summary 留在
 *    服务侧，由 GET api/changes.summary?sessionId=..&seq=.. 提供（dsh-client-ui-deliverables
 *    src/changes.ts CHANGED_FILES_PATH + src/client/changes-summary.ts）；
 *  - summary 形状（源码推导 ChangesSummary = Pick<WorkspaceChangesSummary,…>）：
 *      { turn, total, added, deleted,
 *        files: [{ path, display, added, deleted, binary?, oversized? }] }
 *    校验口径对齐 src/changes.ts 的 isChangesSummary / isChangedFile。
 *
 * 合并逻辑（权威 / 兜底）：
 *  - 事件到达 → reducer 记 pendingChangesAnnouncements（turn → seq），ChatStore 旁路
 *    发起 summary 拉取 → [applyChangesSummary] 以事件清单整卡覆盖（source=WorkspaceChanges）；
 *  - summary 未到 / 拉取失败（旧版 Host）→ turn/end 仍走工具聚合兜底
 *    （SessionReducerDeliverables.emitTurnDeliverables，source=ToolAggregate 带角标）；
 *  - 权威卡先于 turn/end 落地时，turn/end 的兜底聚合让位不覆盖。
 */

// 严格 int 读取（对齐 changes.ts Number.isSafeInteger 口径；JsonNull / 非数一律 null）。
private fun JsonObject?.strictInt(key: String): Int? =
    (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.toIntOrNull()
        ?: (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toIntOrNull()

// wire 布尔读取：binary/oversized 只接受 JSON 字面 true（对齐 isChangedFile 的 binary === true；
// JsonPrimitive.content 对 true 字面量即 "true"）。
private fun JsonObject?.strictBool(key: String): Boolean =
    (this?.get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content == "true"

/**
 * 纯函数：解析 api/changes.summary 的响应体。
 * @return 权威条目列表（保 wire 序，即原生 display 序）；任一条畸形 → 整体 null。
 */
internal fun parseChangesSummary(body: JsonObject?): List<ChatItem.ChangedFile>? {
    val files = (body?.get("files") as? JsonArray) ?: return null
    val out = ArrayList<ChatItem.ChangedFile>(files.size)
    for (f in files) {
        val o = f as? JsonObject ?: return null
        val path = o.str("path") ?: return null
        if (path.isEmpty()) return null
        // display 缺失回退 path（原生要求 display 必有，防御旧 Host 变体）
        val display = o.str("display")
        out.add(ChatItem.ChangedFile(
            path = path,
            display = if (display.isNullOrEmpty()) path else display,
            added = o.strictInt("added") ?: 0,
            deleted = o.strictInt("deleted") ?: 0,
            binary = o.strictBool("binary"),
            oversized = o.strictBool("oversized"),
        ))
    }
    return out
}

/**
 * 事件分支：`workspace/changes` data={turn}（实抓确认）。只登记待拉取坐标，
 * 不落卡（文件清单要等 api/changes.summary 读回）。
 */
internal fun SessionReducer.onWorkspaceChanges(seq: Long, d: JsonObject?): ApplyResult {
    val turn = d?.long("turn") ?: return ApplyResult.NONE
    if (turn < 1) return ApplyResult.NONE
    // 同 turn 最新事件覆盖旧坐标（原生 turn-deliverables.ts：latest announcement wins）
    pendingChangesAnnouncements[turn] = seq
    return ApplyResult.NONE
}

/** ChatStore 旁路取走并清空待拉取坐标（turn → 事件 seq）。 */
internal fun SessionReducer.drainPendingChanges(): Map<Long, Long> {
    if (pendingChangesAnnouncements.isEmpty()) return emptyMap()
    val out = pendingChangesAnnouncements.toMap()
    pendingChangesAnnouncements.clear()
    return out
}

/**
 * summary 读回后落权威卡：整卡覆盖同 turn 的卡（key 同为 tt$turn，原生「同 turn 最新
 * 事件替换旧卡」同语义）。files 空 / 畸形（旧 Host 或无变更）不动现有卡。
 */
internal fun SessionReducer.applyChangesSummary(turn: Long, body: JsonObject?) {
    val files = parseChangesSummary(body) ?: return
    if (files.isEmpty()) return
    val key = "tt$turn"
    authoritativeTurns.add(turn)
    _items = _items.mutate { list ->
        val oldIdx = list.indexOfFirst { it is ChatItem.DeliverablesCard && it.key == key }
        if (oldIdx >= 0) list.removeAt(oldIdx)
        list.add(ChatItem.DeliverablesCard(
            key = key,
            turn = turn,
            paths = files.map { it.display ?: it.path },
            files = files,
            source = ChatItem.DeliverableSource.WorkspaceChanges,
        ))
    }
}
