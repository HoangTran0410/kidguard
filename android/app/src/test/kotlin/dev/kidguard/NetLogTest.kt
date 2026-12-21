package dev.kidguard

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NetLogTest {
    private val M = 60_000L
    private val home = NetLog.Sample("wifi", "Home", "aa:bb", "5", -60, 3)

    @Test fun sameLinkExtendsAndFlushesEveryFiveMinutes() {   // owner 2026-12-20: network history
        var r = NetLog.step(null, 0, home, 0)
        assertEquals(1, r.write.size); var wrote = 0L
        r = NetLog.step(r.open, 10_000, home.copy(dbm = -70, lvl = 2), wrote)
        assertTrue(r.write.isEmpty())                              // < 5 min since the last write: memory only
        assertEquals(10_000L, r.open.e); assertEquals(-70, r.open.lo); assertEquals(2, r.open.n)
        r = NetLog.step(r.open, 5 * M, home.copy(band = "2.4"), wrote)
        assertEquals(listOf(r.open), r.write); wrote = 5 * M
        assertEquals("2.4", r.open.band)                           // band steering: the latest band, same stretch
        val j = NetLog.json(r.open)
        assertEquals(-70, j.get(6)); assertEquals(-63L, j.get(7)); assertEquals(2.7, j.getDouble(8), 0.001)
    }

    @Test fun switchClosesAtTheSwitchTime() {
        var r = NetLog.step(null, 0, home, 0)
        r = NetLog.step(r.open, 2 * M, NetLog.Sample("cell", "Viettel", "", "4G", -95, 2), 0)
        assertEquals(2, r.write.size)
        assertEquals(2 * M, r.write[0].e); assertEquals("wifi", r.write[0].type)
        assertEquals(2 * M, r.open.t); assertEquals("cell", r.open.type)
    }

    @Test fun longGapKeepsTheOldEndAndStartsAgain() {
        var r = NetLog.step(null, 0, home, 0)
        r = NetLog.step(r.open, 10 * M, home, 0)
        r = NetLog.step(r.open, 10 * M + NetLog.GAP_MS + 1, home, 10 * M)   // phone off in between, same Wi-Fi after
        assertEquals(10 * M, r.write[0].e)
        assertEquals(10 * M + NetLog.GAP_MS + 1, r.open.t)
    }

    @Test fun noSignalAndClockBack() {
        var r = NetLog.step(null, 10 * M, NetLog.Sample("none"), 0)
        assertEquals(JSONObject.NULL, NetLog.json(r.open).get(7))
        r = NetLog.step(r.open, 5 * M, NetLog.Sample("none"), 10 * M)     // clock went back: new stretch
        assertEquals(5 * M, r.open.t)
    }

    @Test fun calendarDaysAndPerNetworkSplitAtMidnight() {   // owner 2026-12-21: calendar numbers + one network's own stats
        val tz = java.util.TimeZone.getTimeZone("UTC"); val H = 60 * M; val D = 24 * H
        val rows = listOf(
            NetLog.Seg(22 * H, D + 2 * H, "wifi", "Home", "aa", "5", -70, -120, 6, 2),         // 22:00 -> 02:00 next day
            NetLog.Seg(D + 2 * H, D + 3 * H, "cell", "Viettel", "", "4G", -100, -100, 2, 1),
            NetLog.Seg(D + 3 * H, D + 4 * H, "none", "", "", ""),
            NetLog.Seg(D + 4 * H, D + 5 * H, "wifi", "Home", "bb", "2.4", -80, -80, 2, 1),
            NetLog.Seg(D + 5 * H, D + 6 * H, "wifi", "School", "", "", null, 0, 0, 0))
        val d = NetLog.days(rows, tz, 10 * D)
        assertEquals("[7200000,0,0,1,0]", d.getJSONArray("1970-01-01").toString())
        assertEquals("[14400000,3600000,3600000,2,1]", d.getJSONArray("1970-01-02").toString())   // Home + School, Viettel
        val n = NetLog.nets(rows, tz, 10 * D)
        assertEquals(3, n.length())                                                   // "none" left out
        val home = n.getJSONObject(0)
        assertEquals("Home", home.getString("m")); assertEquals(5 * H, home.getLong("ms")); assertEquals(2, home.getInt("n")); assertEquals(2, home.getInt("d"))
        assertEquals(-80, home.getInt("lo")); assertEquals(-67L, home.getLong("avg")); assertEquals(2.7, home.getDouble("bars"), 0.001)
        assertEquals("[\"aa\",\"bb\"]", home.getJSONArray("b").toString()); assertEquals("[\"5\",\"2.4\"]", home.getJSONArray("g").toString())
        assertEquals(3 * H, home.getJSONObject("h").getLong("1970-01-02"))
        assertEquals(JSONObject.NULL, n.getJSONObject(2).get("avg"))                  // School: no signal samples
    }

    @Test fun mergeReplacesTheStoredOpenCopy() {
        val a = NetLog.Seg(0, 5 * M, "wifi", "Home", "", "5")
        val b = NetLog.Seg(5 * M, 6 * M, "cell", "", "", "")
        val m = NetLog.merge(listOf(b, a), b.copy(e = 9 * M), 0, 24 * 60 * M)
        assertEquals(listOf(0L, 5 * M), m.map { it.t }); assertEquals(9 * M, m[1].e)
        assertEquals("6", NetLog.band(6000)); assertEquals("2.4", NetLog.band(2412)); assertEquals("", NetLog.band(-1))
    }
}
