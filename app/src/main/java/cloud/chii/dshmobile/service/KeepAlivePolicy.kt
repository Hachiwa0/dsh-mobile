package cloud.chii.dshmobile.service

/**
 * A1 保活启停判定（纯 Kotlin，无 Android 依赖，可进 JVM 单测）：
 * 「有活跃工作才保活，无工作正常休眠」——绝不无条件常驻。
 *
 * 输入语义：
 *  - running            当前会话 chatMeta.running（回合运行中）
 *  - queued             QueueStore 真队列条数（宿主队列里还有待消费 prompt）
 *  - pendingInteractions InteractionStore.pending 条数（有审批/追问等待用户）
 *  - userDismissed      用户已划掉保活通知（本会话后台暂停，回前台清除）
 */
object KeepAlivePolicy {

    // targetSdk=35 ≥ 34：dataSync 类型前台服务单次运行上限 6 小时（Android 14 硬限制）。
    // 简化处理：运行到 5h50m 时发一条「仍在运行」提醒通知（见 SessionKeepAliveService），
    // 提醒用户回合仍未结束、6 小时后系统可能摘掉前台状态（届时连接退化为尽力而为）。
    const val DATA_SYNC_LIMIT_MS: Long = 6L * 60 * 60 * 1000
    const val DATA_SYNC_REMIND_MS: Long = 5L * 60 * 60 * 1000 + 50L * 60 * 1000

    /**
     * 保活判定：用户未主动放弃，且「回合运行中 / 队列非空 / 有待交互」任一成立即保活。
     * 停止条件（指导书）：running 变 false 且队列为空且无 pending —— 即三者全 false。
     */
    fun shouldRun(running: Boolean, queued: Int, pendingInteractions: Int, userDismissed: Boolean): Boolean {
        if (userDismissed) return false
        return running || queued > 0 || pendingInteractions > 0
    }

    /** dataSync 6 小时上限：运行超过 5h50m 应发提醒（targetSdk < 34 时本函数不会被调用——无此限制）。 */
    fun dataSyncRemindDue(elapsedMs: Long): Boolean = elapsedMs >= DATA_SYNC_REMIND_MS
}
