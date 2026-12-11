package id.seedcut.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineTest {
    private fun clip(dur: Long) = Clip("u", "c", false, dur)
    @Test fun trimClamps() {
        val c = Timeline.trim(clip(10_000), -5_000, 99_000)
        assertEquals(0, c.trimStartMs); assertEquals(10_000, c.trimEndMs)
    }
    @Test fun trimKeepsMinimum() {
        val c = Timeline.trim(clip(10_000), 9_900, 9_950)
        assertEquals(500, c.durationMs)
    }
    @Test fun moveReorders() {
        val a = clip(1_000).copy(name = "a"); val b = clip(1_000).copy(name = "b")
        assertEquals(listOf("b", "a"), Timeline.move(listOf(a, b), 0, 1).map { it.name })
        assertEquals(listOf("a", "b"), Timeline.move(listOf(a, b), 0, 5).map { it.name })
    }
    @Test fun totalAndFormat() {
        assertEquals(3_000, Timeline.totalMs(listOf(clip(1_000), clip(2_000))))
        assertEquals("1:05", Timeline.format(65_000))
    }
}
