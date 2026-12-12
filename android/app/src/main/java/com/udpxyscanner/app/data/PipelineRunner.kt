package com.udpxyscanner.app.data

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 后台流水线编排器：把「拉订阅 → 扫描全部 → 主机复测 → 上报」串行跑完整条流程。
 *
 * - 防重入：已经在跑时再次调用直接返回 false；
 * - 持有 WakeLock 直到整轮结束，避免后台睡着中断；
 * - 每个阶段写运行记录与心跳；单个订阅 / 配置异常由引擎内部跳过，不中断整轮；
 * - 上报未配置 Token / 仓库时跳过上报并在记录注明；上报失败只记原因，已入库的扫描复测数据不回滚；
 * - 被系统取消（进程被杀）时保留 running 记录，供下次启动做中断残留检测。
 *
 * 两条触发路径：
 * - [start] 手动触发：在独立协程里跑，本应用前台服务保活；
 * - [execute] 定时任务触发：在 Worker 自己的协程里挂起跑完，前台身份由 WorkManager 持有，
 *   不再启动第二个前台服务。
 */
object PipelineRunner {

    private const val WAKE_TAG = "udpxy-scanner:pipeline"
    private const val WAKE_TIMEOUT_MS = 10 * 60 * 60 * 1000L // 10 小时兜底，防止 WakeLock 泄漏

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    @Volatile private var wakeLock: PowerManager.WakeLock? = null

    /** 手动触发一轮流水线；返回 false 表示已有一轮在跑。 */
    fun start(appContext: Context, trigger: String): Boolean {
        if (!_running.compareAndSet(false, true)) return false
        val app = appContext.applicationContext
        scope.launch {
            try {
                run(app, trigger, holdForegroundByCaller = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("流水线未捕获异常：${e.message}")
            } finally {
                _running.value = false
            }
        }
        return true
    }

    /**
     * 供定时任务在 Worker 协程内直接执行整轮流水线并挂起等待结束；返回 false 表示已有一轮在跑。
     * 前台服务身份由调用方（WorkManager）持有，本编排器不再自行拉起 [com.udpxyscanner.app.ScanService]。
     */
    suspend fun execute(appContext: Context, trigger: String): Boolean {
        if (!_running.compareAndSet(false, true)) return false
        val app = appContext.applicationContext
        try {
            run(app, trigger, holdForegroundByCaller = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e("流水线未捕获异常：${e.message}")
        } finally {
            _running.value = false
        }
        return true
    }

    private suspend fun run(app: Context, trigger: String, holdForegroundByCaller: Boolean) {
        // 服务单独拉起、进程内还没走 MainActivity 时兜底初始化引擎 / 通知 / 数据库
        ScanEngine.init(app)
        Notifier.init(app)
        val db = LocalDb.get(app)
        acquireWakeLock(app)

        // 定时路径的前台身份由 Worker 持有；手动路径由本应用 ScanService 保活。
        val startOwnService = !holdForegroundByCaller

        var recordId = 0L
        var interrupted = false
        var subs = 0
        var scanned = 0
        var rechecked = 0
        var reported = 0
        var skipped = 0
        var status = "success"
        var message = "完成"

        try {
            recordId = withContext(LocalDb.DbIo) { db.startRunRecord(trigger) }

            // 1) 拉取订阅
            val subIds = withContext(LocalDb.DbIo) {
                db.subscriptions().filter { it.enabled && it.url.isNotBlank() }.map { it.id }
            }
            subs = subIds.size
            Notifier.postPipeline("拉取订阅", if (subs > 0) "$subs 个订阅" else "无可拉取订阅", startOwnService)
            withContext(LocalDb.DbIo) {
                db.updateRunProgress(recordId, "拉取订阅", subs, scanned, rechecked, reported, skipped)
            }
            if (subIds.isNotEmpty()) {
                ScanEngine.fetchSubscriptions(subIds)
                ScanEngine.awaitSubscriptionsDone()
            } else {
                skipped++
            }

            // 2) 扫描全部启用配置
            val cfgIds = withContext(LocalDb.DbIo) { db.enabledConfigIds() }
            Notifier.postPipeline("扫描", if (cfgIds.isNotEmpty()) "${cfgIds.size} 个配置" else "无启用配置", startOwnService)
            withContext(LocalDb.DbIo) {
                db.updateRunProgress(recordId, "扫描", subs, scanned, rechecked, reported, skipped)
            }
            if (cfgIds.isNotEmpty()) {
                ScanEngine.runConfigs(cfgIds)
                ScanEngine.awaitScanDone()
            } else {
                skipped++
            }
            scanned = withContext(LocalDb.DbIo) { db.counts().hosts }

            // 3) 主机复测
            Notifier.postPipeline("主机复测", "校验主机池", startOwnService)
            withContext(LocalDb.DbIo) {
                db.updateRunProgress(recordId, "主机复测", subs, scanned, rechecked, reported, skipped)
            }
            ScanEngine.recheck()
            ScanEngine.awaitScanDone()
            rechecked = withContext(LocalDb.DbIo) { db.counts().hosts }

            // 4) 上报（未配置则跳过，不回滚已入库数据）
            val repo = withContext(LocalDb.DbIo) { db.setting(LocalDb.KEY_REPORT_REPO) }
            val token = withContext(LocalDb.DbIo) { db.setting(LocalDb.KEY_REPORT_TOKEN) }
            if (repo.isBlank() || token.isBlank()) {
                skipped++
                Notifier.postPipeline("上报", "未配置仓库或 Token，跳过上报", startOwnService)
                message = "完成（未配置上报，已跳过）"
                AppLog.w("未配置上报仓库 / Token，本次跳过上报")
            } else {
                Notifier.postPipeline("上报", "推送到 GitHub", startOwnService)
                reported = withContext(LocalDb.DbIo) { db.counts().hosts }
                val res = Reporter.pushOnce(db, repo, token, persist = true)
                if (res.ok) {
                    message = "完成，上报 $reported 台主机"
                } else {
                    status = "failed"
                    message = "上报失败：${res.message}"
                }
            }
            withContext(LocalDb.DbIo) {
                db.updateRunProgress(recordId, "结束", subs, scanned, rechecked, reported, skipped)
            }
        } catch (e: CancellationException) {
            // 保留 running 记录与最后心跳，供下次启动识别“上次可能被中断”
            interrupted = true
            AppLog.w("流水线被取消，保留运行记录供中断检测")
            throw e
        } catch (e: Exception) {
            status = "failed"
            message = "流水线异常：${e.message ?: "未知错误"}"
            AppLog.e(message)
        } finally {
            if (!interrupted && recordId != 0L) {
                try {
                    withContext(LocalDb.DbIo) {
                        db.finishRunRecord(recordId, status, message, subs, scanned, rechecked, reported, skipped)
                    }
                } catch (e: Exception) {
                    AppLog.w("写运行记录失败：${e.message}")
                }
            }
            val notify = try {
                withContext(LocalDb.DbIo) { db.autoSettings().resultNotify }
            } catch (e: Exception) {
                true
            }
            Notifier.clearPipeline()
            if (!interrupted && notify) Notifier.postResult(status == "success", message)
            releaseWakeLock()
        }
    }

    private fun acquireWakeLock(app: Context) {
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG).apply {
            setReferenceCounted(false)
            acquire(WAKE_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        val wl = wakeLock
        wakeLock = null
        try {
            if (wl?.isHeld == true) wl.release()
        } catch (_: Exception) {
        }
    }
}
