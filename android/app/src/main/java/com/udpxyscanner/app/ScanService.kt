package com.udpxyscanner.app

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.udpxyscanner.app.data.Notifier

/**
 * 扫描 / 订阅拉取期间的前台服务：用进度通知把进程抬到前台优先级，
 * 锁屏后台继续联网、降低被系统冻结或回收的概率。任务全部空闲后由 Notifier 停止本服务。
 */
class ScanService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = Notifier.latestNotification()
        if (notification == null) {
            // 启动瞬间任务已空闲：不再挂前台，直接结束，避免空前台服务
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(Notifier.NOTIF_ID, notification)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
