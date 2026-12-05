package cloud.chii.dshmobile

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap

/**
 * T3.2：图片内存缓存（原 ui/ChatScreen.kt 的 object LruImages 实例化）：
 *  - LRU（按访问序淘汰最旧），上限 [maxEntries] 张（默认 32，原 CAP 不变）；
 *  - 新增总字节容量上限 [maxBytes]（默认 32MB），超限按访问序淘汰最旧直到满足；
 *  - [registerTrimCallbacks] 接入 onTrimMemory：级别达到 RUNNING_LOW（"LOW"）及更严重
 *    （RUNNING_CRITICAL / RUNNING_COMPLETE / UI_HIDDEN）时整体清空。
 * 非单例：实例挂在 AppViewModel 组装处（ChatScreen 经 vm 转发读写）。
 */
class ImageCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {

    private val map = LinkedHashMap<String, Bitmap>()
    private var bytes = 0L

    fun get(attachmentId: String): Bitmap? = synchronized(map) {
        val bmp = map[attachmentId] ?: return null
        map.remove(attachmentId) // 访问即移到 MRU 端（LinkedHashMap access-order 语义）
        map[attachmentId] = bmp
        bmp
    }

    fun put(attachmentId: String, bitmap: Bitmap): Unit = synchronized(map) {
        map[attachmentId]?.let { prev -> bytes -= prev.byteCount }
        map[attachmentId] = bitmap
        bytes += bitmap.byteCount
        // LRU 淘汰：先按字节上限（新增），再按张数上限（原口径）
        val it = map.entries.iterator()
        while ((bytes > maxBytes || map.size > maxEntries) && it.hasNext()) {
            val e = it.next()
            bytes -= e.value.byteCount
            it.remove()
        }
    }

    /** 内存吃紧（onTrimMemory）时整体清空。 */
    fun clear() = synchronized(map) { map.clear(); bytes = 0L }

    /**
     * 接入系统内存回调：level 达到 TRIM_MEMORY_RUNNING_LOW（=LOW）或更严重级别时清空。
     * Application 级 registerComponentCallbacks，随 VM 存活；注册多次也只是多一次空 clear。
     */
    fun registerTrimCallbacks(context: Context) {
        context.applicationContext.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) clear()
            }

            override fun onLowMemory() { clear() }

            override fun onConfigurationChanged(newConfig: Configuration) { /* 不处理 */ }
        })
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 32
        const val DEFAULT_MAX_BYTES = 32L * 1024L * 1024L // 32MB
    }
}
