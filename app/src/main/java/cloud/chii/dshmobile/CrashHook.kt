package cloud.chii.dshmobile

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃落盘（修改计划-v2 §7 可靠性 / 交接文档 S2 延伸）：
 * [install] 替换默认 UncaughtExceptionHandler，崩溃时把线程名 + 完整 stacktrace
 * 写入 `context.filesDir/crash/<时间戳>.txt`，再转交原 handler（保持系统原有崩溃流程）。
 * 落盘全程 runCatching：写文件失败也不阻断原有崩溃链路。
 */
object CrashHook {

    private const val CRASH_DIR = "crash"

    /** 文件名时间戳（避免冒号等非法字符） */
    private val fileNameFmt = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", Locale.US)

    /** 文件头时间戳（人类可读） */
    private val headerFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** 在 Application.onCreate 里调用一次即可（见 [DshMobileApp]）。 */
    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeCrash(appContext, thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** 写入 filesDir/crash/<时间戳>.txt：线程名 + 完整 stacktrace。 */
    private fun writeCrash(context: Context, thread: Thread, throwable: Throwable) {
        val dir = File(context.filesDir, CRASH_DIR).apply { mkdirs() }
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val content = buildString {
            appendLine("time: ${headerFmt.format(Date())}")
            appendLine("thread: ${thread.name}")
            appendLine()
            append(sw.toString())
        }
        File(dir, "${fileNameFmt.format(Date())}.txt").writeText(content)
    }
}

/**
 * Application 入口：仅用于安装 [CrashHook]（AndroidManifest application android:name 指向本类）。
 */
class DshMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashHook.install(this)
    }
}
