package com.udpxyscanner.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 内存日志缓冲区（最多 500 条），供「日志」页面查看。 */
object AppLog {

    data class Line(val time: Long, val level: String, val message: String) {
        val clock: String get() = TIME_FORMAT.format(Date(time))
        val text: String get() = "$clock [$level] $message"
    }

    private const val MAX_LINES = 500
    private val TIME_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    val lines = MutableStateFlow<List<Line>>(emptyList())

    @Synchronized
    private fun add(level: String, message: String) {
        val current = lines.value
        val next = if (current.size >= MAX_LINES) current.drop(current.size - MAX_LINES + 1) + Line(System.currentTimeMillis(), level, message)
        else current + Line(System.currentTimeMillis(), level, message)
        lines.value = next
        val tag = "UDPXY/$level"
        when (level) {
            "E" -> android.util.Log.e(tag, message)
            "W" -> android.util.Log.w(tag, message)
            "D" -> android.util.Log.d(tag, message)
            else -> android.util.Log.i(tag, message)
        }
    }

    fun i(message: String) = add("I", message)
    fun w(message: String) = add("W", message)
    fun e(message: String) = add("E", message)
    fun d(message: String) = add("D", message)

    /** 成功结果（完成 / 入库 / 通过），界面用绿色区分于常规灰色信息。 */
    fun success(message: String) = add("S", message)

    fun clear() {
        lines.value = emptyList()
    }
}
