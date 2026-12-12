package com.udpxyscanner.app.data

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.ListenableWorker.Result
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.Calendar
import kotlinx.coroutines.withContext

/**
 * 定时自动流水线调度：用 WorkManager 周期任务在满足「充电 + Wi‑Fi + 夜间时段」时后台跑一轮流水线。
 *
 * - 总开关关闭时取消周期任务；打开时按当前充电 / Wi‑Fi 勾选构造约束并注册（设置变更后重调 [sync] 即可对齐）；
 * - WorkManager 约束表达不了夜间时段，时段判断在 Worker 内做；窗口外静默跳过，不写记录；
 * - 周期取最小 15 分钟而不是 24 小时：任务只在约束满足后才被唤醒，进入夜间窗口的下一个检查点就会开跑，
 *   避免 24 小时单次触发落在白天、被时段判断跳过后要再等一天；
 * - 不需要闹钟权限、也不需要开机广播接收器：WorkManager 重启后会自动恢复周期任务。
 */
object AutoScheduler {

    private const val WORK_NAME = "udpxy_pipeline_auto"

    /** 按当前设置对齐周期任务：总开关开 → 注册 / 更新；关 → 取消。建议在启动和设置保存后调用。 */
    fun sync(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        val settings = LocalDb.get(app).autoSettings()
        if (!settings.enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiresCharging(settings.requireCharging)
            .setRequiredNetworkType(if (settings.requireWifi) NetworkType.UNMETERED else NetworkType.NOT_REQUIRED)
            .build()
        val request = PeriodicWorkRequestBuilder<PipelineWorker>(15, java.util.concurrent.TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}

/** 周期任务：到点后复核时段与约束，满足则把流水线在 Worker 协程内跑到结束。 */
class PipelineWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        ScanEngine.init(app)
        Notifier.init(app)
        val db = LocalDb.get(app)
        val s = db.autoSettings()
        if (!s.enabled) return Result.success()

        // 上一轮（手动或自动）还在跑：防重入，本轮直接跳过。
        if (PipelineRunner.running.value) return Result.success()

        // 夜间窗口由 Worker 判断；窗口外静默等待下一个检查点，不污染运行记录。
        if (s.nightWindowEnabled && !inNightWindow(nowHour(), s.nightStartHour, s.nightEndHour)) {
            return Result.success()
        }

        // 运行时二次复核充电 / Wi‑Fi（约束在任务注册时固化，设置中途变更时以本次为准）。
        val skipReason = when {
            s.requireCharging && !isCharging(app) -> "未充电"
            s.requireWifi && !isUnmetered(app) -> "网络非 Wi‑Fi"
            else -> null
        }
        if (skipReason != null) {
            withContext(LocalDb.DbIo) {
                val id = db.startRunRecord("auto")
                db.finishRunRecord(id, "skipped", skipReason, 0, 0, 0, 0, 1)
            }
            AppLog.i("定时任务跳过：$skipReason")
            return Result.success()
        }

        // 长时间任务提升为前台服务，绕开后台长跑限制；极少数机型拒绝时兜底继续，尽量跑完。
        try {
            setForeground(foregroundInfo(app))
        } catch (e: Exception) {
            AppLog.w("定时任务提升前台失败：${e.message}")
        }

        PipelineRunner.execute(app, "auto")
        return Result.success()
    }

    private fun foregroundInfo(app: Context): ForegroundInfo {
        val notification = Notifier.placeholderPipelineNotification()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(Notifier.NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(Notifier.NOTIF_ID, notification)
        }
    }

    private fun isCharging(app: Context): Boolean {
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.isCharging
    }

    private fun isUnmetered(app: Context): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun nowHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    /** 夜间窗口支持跨零点（如 22:00–次日 06:00）；起止相同时视为全天。 */
    internal fun inNightWindow(hour: Int, start: Int, end: Int): Boolean {
        if (start == end) return true
        return if (start < end) hour in start until end else hour >= start || hour < end
    }
}
