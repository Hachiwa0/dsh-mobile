package cloud.chii.dshmobile

import cloud.chii.dshmobile.store.DropOldestBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T3.4 背压单测：delta 缓冲（容量 256，DROP_OLDEST）。
 * 构造 300 条 delta：不崩、缓冲收敛到最新 256 条（丢最旧）；
 * 提交（commit）以最终文本覆盖草稿的收敛由 reducer 的 assistant/message 路径保证
 * （draft.clear + 正式项），此处验证缓冲丢弃语义与"尾部保留"不变式。
 */
class DeltaBackpressureTest {

    @Test
    fun `300条delta不崩且只保留最新256条`() {
        val buf = DropOldestBuffer<Int>(capacity = 256)
        for (i in 1..300) {
            assertTrue("第 $i 条 delta 应入队成功", buf.send(i))
        }
        // 收取全部：应恰为 45..300（前 44 条被丢最旧淘汰；300-256=44）
        val remaining = generateSequence { buf.tryReceive() }.takeWhile { it != null }.toList()
        assertEquals(256, remaining.size)
        assertEquals(45, remaining.first())
        assertEquals(300, remaining.last())
        assertEquals((45..300).toList(), remaining)
    }

    @Test
    fun `未满时不丢弃`() {
        val buf = DropOldestBuffer<Int>(capacity = 256)
        for (i in 1..10) buf.send(i)
        val remaining = generateSequence { buf.tryReceive() }.takeWhile { it != null }.toList()
        assertEquals((1..10).toList(), remaining)
    }

    @Test
    fun `溢出后再入队继续收敛到最新内容`() {
        val buf = DropOldestBuffer<String>(capacity = 256)
        for (i in 1..300) buf.send("delta-$i")
        buf.send("delta-final") // 提交前最后的增量
        val remaining = generateSequence { buf.tryReceive() }.takeWhile { it != null }.toList()
        assertFalse(remaining.contains("delta-1"))
        assertTrue(remaining.contains("delta-final"))
        assertEquals("delta-final", remaining.last())
    }
}
