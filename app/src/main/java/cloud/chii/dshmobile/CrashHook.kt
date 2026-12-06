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
 * T3.2 追加：
 *  - 写盘前脱敏：正则把 token/cookie/Authorization 相关键值替换为 ***（不明文落盘）；
 *  - 目录最多保留 [MAX_FILES] 个崩溃文件，超出删最旧（按文件名时间戳排序）。
 *  - 设置页暂无导出入口（T3.2 时点无），仅做落盘治理，导出留待后续卡片。
 */
object CrashHook {

    private const val CRASH_DIR = "crash"

    /** 崩溃文件保留上限（T3.2）：超出删最旧。 */
    private const val MAX_FILES = 20

    /**
     * 脱敏正则（T3.2）：token | cookie | Authorization 键（大小写不敏感）后跟
     * "键: 值" / "键=值" / JSON "键":"值" 形态的值 → 值替换为 ***。
     */
    private val sensitiveValue = Regex(
        "(?i)(\"?(?:token|cookie|authorization)[^\"]*\"?)\\s*[:=]\\s*(\"[^\"]*\"|[^\\s,;&}]+)",
    )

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
            append(redact(sw.toString()))
        }
        File(dir, "${fileNameFmt.format(Date())}.txt").writeText(content)
        pruneOldCrashFiles(dir)
    }

    /** T3.2：敏感键值脱敏（写盘前调用；键保留，值替换为 ***）。 */
    internal fun redact(text: String): String =
        text.replace(sensitiveValue) { m -> "${m.groupValues[1]}=***" }

    /** T3.2：崩溃目录最多保留 [MAX_FILES] 个文件，超出按文件名（时间戳）删最旧。 */
    private fun pruneOldCrashFiles(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedBy { it.name } ?: return
        for (i in 0 until (files.size - MAX_FILES).coerceAtLeast(0)) {
            runCatching { files[i].delete() }
        }
    }

    // ---- T3.2 导出（SessionDrawer"崩溃日志"行消费；只读/删除，不写）----

    /**
     * 列出崩溃文件（按文件名时间戳倒序 = 新→旧，最多 [MAX_FILES] 个）。
     * 目录不存在/为空返回空列表。
     */
    fun listCrashFiles(context: Context): List<File> =
        runCatching {
            File(context.filesDir, CRASH_DIR)
                .listFiles { f -> f.isFile && f.name.endsWith(".txt") }
                ?.sortedByDescending { it.name }
                ?.take(MAX_FILES)
                .orEmpty()
        }.getOrDefault(emptyList())

    /** 读取单个崩溃文件内容（读失败返回 null）。文件内容写盘前已脱敏（见 [redact]）。 */
    fun readCrashFile(file: File): String? = runCatching { file.readText() }.getOrNull()

    /** 删除全部崩溃文件；返回是否全部删除成功（目录不存在视为成功）。 */
    fun clearCrashFiles(context: Context): Boolean = runCatching {
        val dir = File(context.filesDir, CRASH_DIR)
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.all { it.delete() } ?: true
    }.getOrDefault(false)
}

/**
 * Application 入口：仅用于安装 [CrashHook]（AndroidManifest application android:name 指向本类）。
 */
class DshMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashHook.install(this)
        cloud.chii.dshmobile.store.UiPrefs.install(this) // §1 设置：外观 / 统计胶囊偏好的持久化
    }
}
