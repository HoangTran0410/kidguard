package dev.kidguard

import org.junit.Assert.*
import org.junit.Test

/** INCIDENT 2026-12-31: the PIN / pattern screen was a black picture in the remote view, nobody could unlock from afar. */
class LockViewLogicTest {
    private val black = 0xFF000000.toInt(); private val white = 0xFFFFFFFF.toInt()

    @Test fun blackFrameIsRedrawnARealOneIsNot() {
        assertTrue(LockViewLogic.dark(List(100) { black }))
        assertTrue(LockViewLogic.dark(List(97) { black } + List(3) { white }))   // the nav bar still shows
        assertFalse(LockViewLogic.dark(List(90) { black } + List(10) { white }))
        assertFalse(LockViewLogic.dark(emptyList()))
    }

    @Test fun keyLabel() {
        assertEquals("5", LockViewLogic.label("com.android.systemui:id/key5", null, null))
        assertEquals("2", LockViewLogic.label("x:id/key2", "2", "two"))
        assertEquals("Enter", LockViewLogic.label("x:id/key_enter", "", "Enter"))
        assertEquals("2", LockViewLogic.label(null, "2\nABC", null))
        assertEquals("", LockViewLogic.label("x:id/delete_button", null, null))
    }

    @Test fun patternGrid() {
        assertTrue(LockViewLogic.isPattern("lockPatternView", 957, 957, 1080))
        assertFalse(LockViewLogic.isPattern("keyguard_pattern_view", 957, 1953, 1080))   // the container
        assertFalse(LockViewLogic.isPattern("lockPatternView", 100, 100, 1080))
        assertFalse(LockViewLogic.isPattern("key5", 957, 957, 1080))
        val d = LockViewLogic.dots(LockViewLogic.Item(0, 300, 600, 900, "", true, true))
        assertEquals(100f to 400f, d[0]); assertEquals(300f to 600f, d[4]); assertEquals(500f to 800f, d[8])
    }

    @Test fun pathPoints() {
        assertEquals(listOf(.1 to .2, .3 to .4), LockViewLogic.points(listOf(.1, .2, .3, .4)))
        assertNull(LockViewLogic.points(listOf(.1, .2)))
        assertNull(LockViewLogic.points(listOf(.1, .2, .3)))
        assertNull(LockViewLogic.points(listOf(.1, .2, .3, 1.4)))
        assertNull(LockViewLogic.points(listOf(.1, .2, .3, Double.NaN)))
        assertNull(LockViewLogic.points(List(122) { .5 }))
    }
}
