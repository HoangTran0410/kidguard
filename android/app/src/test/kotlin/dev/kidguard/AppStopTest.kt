package dev.kidguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStopTest {
    private val me = "dev.kidguard"; private val yt = "com.google.android.youtube"

    @Test fun refusals() {
        assertNull(AppStopLogic.refusal(yt, me, emptySet(), true))
        assertEquals("not installed", AppStopLogic.refusal(yt, me, emptySet(), false))
        assertEquals("bad pkg", AppStopLogic.refusal("x; reboot", me, emptySet(), true))
        for (p in listOf(me, "com.android.systemui", "com.android.phone", "dev.kidguard.home")) assertEquals(p, "protected", AppStopLogic.refusal(p, me, emptySet(), true))
        assertEquals("protected", AppStopLogic.refusal("com.my.keyboard", me, setOf("com.my.keyboard"), true))
        assertNull(AppStopLogic.forceCmd("x; reboot"))
    }

    /** INCIDENT 2027-01-02: time up -> Home -> YouTube goes on in its small window: it is in the blocked set, so it is closed. */
    @Test fun timeUpThenSmallWindow() {
        val blocked = enforced(Rules(), mapOf(yt to "appLimit")).keys
        assertEquals(setOf(yt), AppStopLogic.left(listOf(yt, "com.google.android.apps.maps"), blocked, emptySet(), me))   // maps is not blocked: stays
        assertTrue(AppStopLogic.left(listOf(yt), enforced(Rules(monitor = true), mapOf(yt to "appLimit")).keys, emptySet(), me).isEmpty())   // monitor only: nothing closed
        assertTrue(AppStopLogic.left(listOf(yt), blocked, setOf(yt), me).isEmpty())
    }

    @Test fun forceStopAtMostOncePerMinute() {
        assertTrue(AppStopLogic.mayForce(0, 1_000_000)); assertFalse(AppStopLogic.mayForce(1_000_000, 1_030_000)); assertTrue(AppStopLogic.mayForce(1_000_000, 1_060_000))
        assertTrue(AppStopLogic.mayForce(2_000_000, 1_000_000))   // the clock was set back
    }

    /** Relay loop: a shot every 340 ms, each one new (before: the cache handed out every picture twice, 1.5 fps). */
    @Test fun everyShotIsNew() {
        assertEquals(0, LiveLogic.shotWait(0, 5_000)); assertEquals(240, LiveLogic.shotWait(5_000, 5_100))
        assertEquals(0, LiveLogic.shotWait(5_000, 5_340)); assertEquals(0, LiveLogic.shotWait(9_000, 100))
        assertEquals(400 to 25, LiveLogic.size(true)); assertEquals(720 to 50, LiveLogic.size(false))
    }
}
