package top.apricityx.wsd

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量日志：同时写 logcat（便于 adb logcat -s WSD）和 app 内部文件
 * （/data/data/top.apricityx.wsd/files/wsd-log.txt，root 下可直接读取）。
 */
object WsdLog {
    const val TAG = "WSD"
    private var file: File? = null
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    fun init(dir: File) {
        val target = File(dir, "wsd-log.txt")
        file = target
        runCatching { target.writeText("") }
        d("=== 工坊下载器启动 ${stamp.format(Date())} ===")
    }

    fun path(): String = file?.absolutePath ?: "(未初始化)"

    fun d(msg: String) {
        Log.i(TAG, msg)
        append(msg, null)
    }

    fun e(msg: String, error: Throwable? = null) {
        Log.e(TAG, msg, error)
        append(msg, error)
    }

    private fun append(msg: String, error: Throwable?) {
        val head = stamp.format(Date()) + " " + msg
        val body = if (error == null) head else head + "\n" + error.stackTraceToString().take(2000)
        runCatching { file?.appendText(body + "\n") }
    }
}
