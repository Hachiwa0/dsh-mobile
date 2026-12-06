package cloud.chii.dshmobile.domain

/**
 * 任务 4.6「子智能体从只读改活」纯逻辑（无 Android 依赖，可直接单测）：
 *  - 可续聊判定：external 子智能体不可续聊（保持只读 + 「外部子智能体」标记）；
 *    非 external 中只有 mode=="continuable" 拿到活 composer（one-shot/unknown 沿用原生
 *    dsh-client-ui-subagent SubagentReadOnlyComposer 的只读理由口径）；
 *  - Stop 两次点击防误触状态机（参考方案 4.4 jobs 的两次点击口径）：
 *    Idle → 首次点按进入 Armed（UI 显示"再点一次确认停止"）→ 窗口期内再次点按才真正发送
 *    session/cancel；超窗或已发送则回落。时间经 [nowMs] 注入保证可测。
 */

/**
 * 可续聊判定：external=false 是必要条件，且 mode 必须是 continuable。
 * one-shot（一次性任务）与 unknown（未知模式）不可续聊，保留只读。
 */
fun canContinueSubagent(external: Boolean, mode: String?): Boolean =
    !external && mode == "continuable"

/**
 * Stop 防误触门（纯状态机）：
 *  - [tap] 返回 true = 第二次确认点按，调用方发送 session/cancel；false = 仅进入/维持 Armed；
 *  - Armed 超过 [armWindowMs] 未确认 → 自动回落 Idle（下次点按重新武装）；
 *  - 确认发送后立即回落 Idle。
 */
class StopConfirmGate(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val armWindowMs: Long = DEFAULT_ARM_WINDOW_MS,
) {
    private var armedAt: Long? = null

    /** 当前是否处于"待确认"武装态（UI 据此把按钮文案换成"再点一次确认停止"）。 */
    val armed: Boolean
        get() = armedAt != null && (nowMs() - armedAt!!) <= armWindowMs

    /** 点按一次；@return true = 应发送停止。 */
    fun tap(): Boolean {
        val now = nowMs()
        val at = armedAt
        return if (at != null && (now - at) <= armWindowMs) {
            reset() // 窗口期内二次点按：确认发送并解除武装
            true
        } else {
            armedAt = now // 首次点按（或武装已超窗回落）→ 重新武装
            false
        }
    }

    /** 外部复位（视图关闭 / 回合已结束等场合强制回 Idle）。 */
    fun reset() {
        armedAt = null
    }

    companion object {
        /** 武装窗口默认 3s（与 jobs 两次点击口径一致）。 */
        const val DEFAULT_ARM_WINDOW_MS = 3_000L
    }
}
