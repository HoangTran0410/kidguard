package dev.kidguard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchShowTest {
    @Test fun boxStaysOnScreenAndSmall() {
        assertArrayEquals(intArrayOf(440, 940, 560, 1060), TouchShowLogic.box(500f, 1000f, 500f, 1000f, 60, 1080, 2400))
        assertArrayEquals(intArrayOf(0, 0, 60, 60), TouchShowLogic.box(0f, 0f, 0f, 0f, 60, 1080, 2400))
        assertArrayEquals(intArrayOf(1019, 2339, 1080, 2400), TouchShowLogic.box(1079f, 2399f, 1079f, 2399f, 60, 1080, 2400))
        assertArrayEquals(intArrayOf(440, 440, 560, 2060), TouchShowLogic.box(500f, 2000f, 500f, 500f, 60, 1080, 2400))
    }
    @Test fun followsTheFingerThenFades() {
        assertEquals(1f, TouchShowLogic.at(0, 0), 0f)
        assertEquals(.5f, TouchShowLogic.at(150, 300), .001f)
        assertEquals(1f, TouchShowLogic.at(900, 300), 0f)
        assertEquals(1f, TouchShowLogic.alpha(300, 300), 0f)
        assertEquals(0f, TouchShowLogic.alpha(1200, 300), 0f)
        assertTrue(TouchShowLogic.STAY - TouchShowLogic.FADE >= 600)   // fully visible for two 333 ms frames
    }
}
