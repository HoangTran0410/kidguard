package dev.kidguard

import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Storage guard selection, kinds, day km summary, backup header + row validation (merge / dedupe keys are SQLite unique keys, see HistDb). */
class HistStoreTest {
    private val d = HistLogic.DAY_MS
    private val now = 100 * d + 5 * 3_600_000L

    @Test fun lowSpaceIsMaxOfOneGbAndFivePercent() {
        val gb = HistLogic.GB
        assertTrue(HistLogic.low(gb - 1, 16 * gb)); assertFalse(HistLogic.low(gb, 16 * gb))
        assertTrue(HistLogic.low(3 * gb, 128 * gb)); assertFalse(HistLogic.low(7 * gb, 128 * gb))   // 5 % of 128 GB = 6.4 GB
        assertEquals(HistLogic.spaceLimit(16 * gb) + HistLogic.MARGIN, HistLogic.spaceTarget(16 * gb))
    }

    @Test fun trimCutTakesOldestDaysUntilEnoughButKeepsTheFloor() {
        val days = (0 until 100).map { it * d to 1000L }
        val cut = HistLogic.trimCut(days, 2500, now)
        assertEquals(3 * d, cut)                                  // 3 days = 3000 >= 2500
        assertEquals(0L, HistLogic.trimCut(days, 0, now))
        // wants far more than exists: stops at the 7 day floor (now is inside day 100)
        val all = HistLogic.trimCut(days, Long.MAX_VALUE, now)
        assertTrue(all <= now - 7 * d); assertTrue(all > now - 9 * d)
        assertEquals(0L, HistLogic.trimCut(listOf((now / d) * d to 5000L), 100, now))   // only today: nothing
    }

    @Test fun kindsParseInFixedOrder() {
        assertEquals(listOf("log", "trk"), HistLogic.kinds("trk,log,zzz"))
        assertEquals(listOf("ev", "bat"), HistLogic.kinds("ev+bat"))
        assertEquals(HistLogic.KINDS, HistLogic.kinds(null)); assertEquals(HistLogic.KINDS, HistLogic.kinds(""))
        assertEquals(emptyList<String>(), HistLogic.kinds("zzz"))
    }

    @Test fun thinKeepsEndsAndSize() {
        val a = (0 until 1000).toList(); val t = HistLogic.thin(a, 100)
        assertEquals(100, t.size); assertEquals(0, t.first()); assertEquals(999, t.last())
        assertEquals(a, HistLogic.thin(a, 1000))
    }

    @Test fun dayKmSplitsDaysAndSkipsJumps() {
        val utc = TimeZone.getTimeZone("UTC"); val k = HistLogic.DayKm(utc)
        val t0 = 50 * d + 3_600_000L
        k.add(t0, 10.0, 106.0); k.add(t0 + 600_000, 10.01, 106.0)          // ~1.11 km in 10 min
        k.add(t0 + 660_000, 20.0, 106.0)                                   // 1100 km in a minute: jump, no km
        k.add(t0 + d, 20.0, 106.0)                                         // next day: a hop across midnight counts for neither
        assertEquals(mapOf("1970-02-20" to 3, "1970-02-21" to 1), k.n)
        assertEquals(1.1, k.km["1970-02-20"]!!, 0.05); assertNull(k.km["1970-02-21"])
    }

    @Test fun relayNameCarriesTheKinds() {
        assertEquals("", HistImport.relayName("kidguard-history.json"))
        assertEquals("trk+ev", HistImport.relayName("kidguard-history.trk+ev.json"))
        assertNull(HistImport.relayName("photo.json")); assertNull(HistImport.relayName("kidguard-history.gpx"))
        assertEquals("kidguard-history.json", HistImport.relayFile(HistLogic.KINDS))
        assertEquals("kidguard-history.log+trk.json", HistImport.relayFile(listOf("log", "trk")))
    }

    @Test fun headerChecksAppAndVersion() {
        assertNull(HistImport.headerError(HistImport.APP, 1))
        assertEquals("bad version", HistImport.headerError(HistImport.APP, 2))
        assertEquals("bad file", HistImport.headerError("other", 1)); assertEquals("bad file", HistImport.headerError(null, 1))
    }

    @Test fun rowsAreValidated() {
        assertNotNull(HistImport.trk(JSONArray("[1700000000000, 10.5, 106.7, 20]"), now = 1_700_000_100_000L))
        assertNull(HistImport.trk(JSONArray("[1700000000000, 91, 106.7, 20]"), 1_700_000_100_000L))      // latitude
        assertNull(HistImport.trk(JSONArray("[1700000000000, 10, 181]"), 1_700_000_100_000L))              // longitude
        assertNull(HistImport.trk(JSONArray("[9999999999999, 10, 100, 5]"), 1_700_000_100_000L))           // far future
        assertNull(HistImport.trk(JSONArray("[0, 10, 100, 5]"), 1_700_000_100_000L))
        assertNull(HistImport.bat(JSONArray("[1700000000000, 101, 0]"), 1_700_000_100_000L))
        assertEquals(1, HistImport.bat(JSONArray("[1700000000000, 50, 7]"), 1_700_000_100_000L)!!.chg)
        assertNull(HistImport.log(JSONObject("""{"t":1700000000000}"""), 1_700_000_100_000L))               // no text
        assertEquals(2000, HistImport.log(JSONObject("""{"t":1700000000000,"m":"${"x".repeat(5000)}"}"""), 1_700_000_100_000L)!!.m.length)
        assertNull(HistImport.ev(JSONObject("""{"t":1700000000000,"text":"hi"}"""), 1_700_000_100_000L))   // no kind
        val e = HistImport.ev(JSONObject("""{"t":1700000000000,"id":"a1","kind":"zoneIn","text":"Home","zone":"z"}"""), 1_700_000_100_000L)!!
        assertEquals("a1", e.id); assertEquals("z", e.zone)
    }
}
