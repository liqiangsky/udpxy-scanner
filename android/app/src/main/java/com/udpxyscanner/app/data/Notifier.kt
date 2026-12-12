package com.udpxyscanner.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.udpxyscanner.app.MainActivity
import com.udpxyscanner.app.R
import com.udpxyscanner.app.ScanService

/**
 * 扫描 / 订阅拉取进度的常驻通知，同时作为前台服务的通知：
 * 有任务在跑时启动 [com.udpxyscanner.app.ScanService] 抬升进程优先级，避免锁屏后台被冻结 / 回收；
 * 全部空闲后停止服务并移除通知。
 */
object Notifier {
    internal const val NOTIF_ID = 1001
    private const val RESULT_NOTIF_ID = 1002
    private const val CHANNEL = "scan_status"
    private lateinit var app: Context

    @Volatile private var pipelineRunning = false
    @Volatile private var pipelinePhase = ""
    @Volatile private var pipelineDetail = ""

    fun init(context: Context) {
        app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL,
                "扫描与拉取进度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "显示直播源扫描、订阅拉取的实时进度"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun post(
        scan: ScanEngine.ScanState,
        subRunning: Boolean,
        subs: Map<Long, ScanEngine.SubRun>,
        queuedSubs: Int,
    ) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = buildNotification(scan, subRunning, subs, queuedSubs)
        if (notification == null) {
            nm.cancel(NOTIF_ID)
            app.stopService(Intent(app, ScanService::class.java))
            return
        }
        // 活动期间以前台服务运行：锁屏 / 后台仍可联网，且降低进程被回收的概率
        app.startForegroundService(Intent(app, ScanService::class.java))
        nm.notify(NOTIF_ID, notification)
    }

    /** 供前台服务启动时取当前最新通知；引擎与流水线都空闲返回 null。 */
    fun latestNotification(): Notification? = buildNotification(
        ScanEngine.scanState.value,
        ScanEngine.subsRunning.value,
        ScanEngine.subRuns.value,
        ScanEngine.subQueuedIds.value.size,
    ) ?: if (pipelineRunning) pipelineNotification() else null

    /**
     * 流水线常驻阶段通知：引擎空闲的阶段（如等待复测 / 上报）也保持前台优先级。
     * @param startService 为 true 时拉起本应用的前台服务；定时任务由 WorkManager 把 Worker
     *   自身提升为前台服务，传 false 避免再启动第二个前台服务。
     */
    fun postPipeline(phase: String, detail: String, startService: Boolean = true) {
        pipelineRunning = true
        pipelinePhase = phase
        pipelineDetail = detail
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (startService) app.startForegroundService(Intent(app, ScanService::class.java))
        nm.notify(NOTIF_ID, pipelineNotification())
    }

    /** 供定时任务把 Worker 提升为前台服务时使用的初始通知（同通知 ID，后续由阶段通知更新）。 */
    fun placeholderPipelineNotification(): Notification = pipelineNotification()

    /** 流水线结束：解除常驻通知；若引擎也空闲则停掉前台服务。 */
    fun clearPipeline() {
        pipelineRunning = false
        if (!ScanEngine.scanState.value.running && !ScanEngine.subsRunning.value) {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
            app.stopService(Intent(app, ScanService::class.java))
        }
    }

    /** 一轮流水线结束后的一次性结果通知（不常驻，点击进入 App）。 */
    fun postResult(ok: Boolean, message: String) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val intent = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (message.isBlank()) if (ok) "完成" else "有失败" else message
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(if (ok) "后台任务完成" else "后台任务结束：有失败")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(intent)
            .build()
        nm.notify(RESULT_NOTIF_ID, n)
    }

    private fun pipelineNotification(): Notification {
        val text = listOf(pipelinePhase, pipelineDetail).filter { it.isNotBlank() }.joinToString(" · ")
        val intent = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("后台任务运行中")
            .setContentText(text.ifBlank { "处理中" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.ifBlank { "处理中" }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(intent)
            .setProgress(0, 0, true)
            .build()
    }

    private fun buildNotification(
        scan: ScanEngine.ScanState,
        subRunning: Boolean,
        subs: Map<Long, ScanEngine.SubRun>,
        queuedSubs: Int,
    ): Notification? {
        if (!scan.running && !subRunning) return null

        // 扫描进度分两个阶段：取数阶段按「配置序号 / 配置总数」；验证 / 复测阶段按「已验主机数 / 候选主机数」。
        // 候选主机总数在 candidates 字段，total 只是配置条数，不能拿来算主机进度，否则验一条就顶满。
        val scanMax: Int
        val scanDone: Int
        if (scan.running) {
            if (scan.candidates > 0) {
                scanMax = scan.candidates
                scanDone = scan.done
            } else {
                scanMax = scan.total
                scanDone = scan.index
            }
        } else {
            scanMax = 0
            scanDone = 0
        }

        val scanPart = if (scan.running) {
            val count = if (scanMax > 0) " $scanDone/$scanMax" else ""
            "扫描 ${scan.name} · ${scan.phase}$count"
        } else null

        val sub = subs.values.firstOrNull()
        val subPart = if (subRunning) {
            val current = if (sub != null) {
                if (sub.total > 0) "拉取 ${sub.name} · ${sub.phase} ${sub.checked}/${sub.total}"
                else "拉取 ${sub.name} · ${sub.phase}"
            } else {
                "订阅拉取中"
            }
            if (queuedSubs > 0) "$current · 排队 $queuedSubs" else current
        } else null

        val title = when {
            scan.running && subRunning -> "扫描与拉取进行中"
            scan.running -> "扫描进行中"
            else -> "订阅拉取进行中"
        }
        val text = listOfNotNull(scanPart, subPart).joinToString("；")

        val (progress, progressMax, indeterminate) = when {
            scanMax > 0 -> Triple(scanDone, scanMax, false)
            subRunning && sub != null && sub.total > 0 -> Triple(sub.checked, sub.total, false)
            else -> Triple(0, 0, true)
        }

        val intent = PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(intent)
            .setProgress(progressMax, progress, indeterminate)
            .build()
    }
}
