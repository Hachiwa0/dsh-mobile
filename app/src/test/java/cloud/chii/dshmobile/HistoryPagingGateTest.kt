package cloud.chii.dshmobile

import cloud.chii.dshmobile.domain.OlderState
import cloud.chii.dshmobile.ui.shouldRequestOlder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPagingGateTest {
    @Test fun `reader reaching top requests first and successive pages by cursor`() {
        fun gate(top: Boolean, cursor: Long, last: Long, state: OlderState = OlderState.Done) =
            shouldRequestOlder(true, state, true, top, false, cursor, last)
        assertFalse(gate(top = false, cursor = 30L, last = -1L))
        assertTrue(gate(top = true, cursor = 30L, last = -1L, state = OlderState.Idle))
        assertFalse(gate(top = true, cursor = 30L, last = 30L))
        // Both pages may contain only non-renderable events: row count stays unchanged.
        assertTrue(gate(top = true, cursor = 20L, last = 30L))
        assertTrue(gate(top = true, cursor = 10L, last = 20L))
        assertFalse(gate(top = true, cursor = -1L, last = -1L))
    }

    @Test fun `loading anchor restoration and exhausted history block overlapping requests`() {
        assertFalse(shouldRequestOlder(true, OlderState.Loading, true, true, false, 20L, -1L))
        assertFalse(shouldRequestOlder(true, OlderState.Done, true, true, true, 25L, 20L))
        assertFalse(shouldRequestOlder(true, OlderState.Exhausted, true, true, false, 25L, 20L))
        assertFalse(shouldRequestOlder(false, OlderState.Done, true, true, false, 25L, 20L))
        assertFalse(shouldRequestOlder(true, OlderState.Idle, false, true, false, 25L, 20L))
    }
}
