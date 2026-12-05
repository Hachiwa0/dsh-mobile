package cloud.chii.dshmobile.domain

/**
 * 发布分级（对齐 DSH Web assembly.ts 的 PUBLICATION_RANK）：
 *  - None      帧未改变任何状态，不发布
 *  - Immediate 结构事件（快照/提交/工具/回合边界），取消待发帧闸并立即 emit
 *  - Frame     文本增量 / usage chunk，进帧闸门：最多每渲染帧发布一次
 */
enum class Publication { None, Immediate, Frame }

/** reducer 单帧应用结果：UI 侧据此决定走帧闸还是立即发布。 */
data class ApplyResult(val changed: Boolean, val publication: Publication) {
    companion object {
        val NONE = ApplyResult(false, Publication.None)
        val IMMEDIATE = ApplyResult(true, Publication.Immediate)
        val FRAME = ApplyResult(true, Publication.Frame)
    }
}
