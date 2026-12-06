package cloud.chii.dshmobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import cloud.chii.dshmobile.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * A1 前台服务保活（指导书 A1.1）：有活跃回合时持有 dataSync 前台状态，
 * 防止系统在后台掐断三条 WebSocket（session/follow / $events / workspace/follow）。
 *
 * 职责极薄：启停判定全部在 [KeepAliveController]（策略在 [KeepAlivePolicy]），
 * 本服务只负责：startForeground、通知渲染与刷新、通知动作（停止 / 划掉）回传 controller。
 * 通知渠道 IMPORTANCE_LOW（无声、不弹横幅）。
 */
internal class SessionKeepAliveService : Service() {

    companion object {
        const val CHANNEL_ID = "session_keepalive"
        const val NOTI_ID = 40001
        const val REMIND_ID = 40002
        const val ACTION_STOP = "cloud.chii.dshmobile.ka.STOP"
        const val ACTION_DISMISSED = "cloud.chii.dshmobile.ka.DISMISSED"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var remindedDataSync = false // 5h50m 提醒只发一次

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "会话保活", NotificationManager.IMPORTANCE_LOW)
            )
        }
        // 订阅 controller 状态：标题/活动文案变化 → 刷新通知（null 安全：controller 尚未装配时静默）
        scope.launch {
            KeepAliveController.instance?.state?.collect { st ->
                notifyState(st)
                // targetSdk 35 ≥ 34：dataSync 前台单次上限 6 小时；运行超 5h50m 发一次性提醒
                // （targetSdk < 34 时 KeepAlivePolicy.dataSyncRemindDue 永不满足，注释占位无此限制）
                if (st.running && !remindedDataSync &&
                    KeepAlivePolicy.dataSyncRemindDue(st.elapsedMs)
                ) {
                    remindedDataSync = true
                    runCatching {
                        val nm2 = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                        nm2.notify(
                            REMIND_ID,
                            baseBuilder()
                                .setContentTitle("回合仍在运行")
                                .setContentText("长回合已运行近 6 小时，dataSync 前台即将到期；保活将降级为尽力而为")
                                .build(),
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // 通知栏「停止」：走现有 ChatStore.cancel 路径取消回合，并结束保活
            ACTION_STOP -> {
                KeepAliveController.instance?.stopFromNotification()
                stopSelf()
            }
            // 用户划掉通知 = 主动放弃本回合的实时性（记 userDismissed，回前台清除）
            ACTION_DISMISSED -> {
                KeepAliveController.instance?.onDismissed()
                stopSelf()
            }
            // 正常启动：必须立刻 startForeground（Android 12+ startForegroundService 硬要求）
            else -> startForegroundSafely()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 拒绝通知权限 / 通知构建异常时不得崩溃：降级为「无常驻通知 + 尽力保活」。 */
    private fun startForegroundSafely() {
        val st = KeepAliveController.instance?.state?.value
        val notif: Notification? = runCatching { buildNotification(st) }.getOrNull()
        if (notif == null) {
            stopSelf() // 通知都建不出来就别占前台
            return
        }
        runCatching {
            ServiceCompat.startForeground(
                this, NOTI_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        }.onFailure { stopSelf() } // ForegroundServiceStartNotAllowedException 等安全兜底
    }

    private fun notifyState(st: KeepAliveController.KeepAliveState) {
        if (st.sessionId.isBlank()) return
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTI_ID, buildNotification(st))
        }
    }

    private fun baseBuilder(): NotificationCompat.Builder =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

    private fun buildNotification(st: KeepAliveController.KeepAliveState?): Notification {
        val openMain = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, SessionKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = baseBuilder()
            .setContentTitle(st?.title?.takeIf { it.isNotBlank() } ?: "会话运行中")
            .setContentText(st?.activity?.takeIf { it.isNotBlank() } ?: "回合运行中")
            .setContentIntent(openMain) // 点按回主界面（MainActivity singleTask 落回当前会话）
            .addAction(0, "停止", stop)
        // 划掉通知：foreground 服务通知默认不可划，改用持续可见 + 停止动作；deleteIntent 仅供降级场景
        b.setDeleteIntent(
            PendingIntent.getService(
                this, 2,
                Intent(this, SessionKeepAliveService::class.java).setAction(ACTION_DISMISSED),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        )
        return b.build()
    }
}
