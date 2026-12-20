package dev.kidguard

import org.json.JSONArray
import org.json.JSONObject

/**
 * Network history (owner 2026-12-20: "lịch sử kết nối wifi/3g, chi tiết từng wifi, thời gian, sóng"). One stretch = the
 * phone stayed on the same link (type + Wi-Fi name / carrier) from [Seg.t] to [Seg.e]; signal = lowest / average dBm and
 * average bars (0-4) over the Guard tick samples. Pure (unit-tested: NetLogTest); Guard.netCheck feeds it, HistDb table `net` stores it.
 */
object NetLog {
    /** No sample for longer = no data (phone off, app stopped): the next sample starts a new stretch. Same as BatLog.GAP_MS (Doze can hold the tick off for a long time). */
    const val GAP_MS = 90 * 60_000L
    /** The open stretch is written at most this often (and at once on every change): no disk write every 10 s tick. */
    const val FLUSH_MS = 5 * 60_000L
    const val DAY_MAX = 1500

    /** One look at the link: [type] = state.net type, [name] = Wi-Fi name or carrier ("" = unknown), [band] = "2.4" / "5" / "6" GHz or "2G".."5G". */
    data class Sample(val type: String, val name: String = "", val bssid: String = "", val band: String = "", val dbm: Int? = null, val lvl: Int? = null)

    /** [n] samples had a signal: [lo] lowest dBm, [sum] dBm sum, [q] bars sum. */
    data class Seg(val t: Long, val e: Long, val type: String, val name: String, val bssid: String, val band: String,
                   val lo: Int? = null, val sum: Long = 0, val q: Int = 0, val n: Int = 0)

    data class Step(val open: Seg, val write: List<Seg>)

    fun same(s: Seg, x: Sample) = s.type == x.type && s.name == x.name

    private fun start(now: Long, x: Sample): Seg {
        val ok = x.dbm != null && x.lvl != null
        return Seg(now, now, x.type, x.name, x.bssid, x.band, if (ok) x.dbm else null, if (ok) x.dbm!!.toLong() else 0, if (ok) x.lvl!! else 0, if (ok) 1 else 0)
    }

    /**
     * [x] seen at [now]. Returns the open stretch and what to write: the closed one (end = now when the switch came within
     * [GAP_MS], else its last sample) and the open one when it is new or [wroteAt] is older than [FLUSH_MS].
     * A clock that went back (now < open.e) starts a new stretch.
     */
    fun step(open: Seg?, now: Long, x: Sample, wroteAt: Long): Step {
        if (open == null) return start(now, x).let { Step(it, listOf(it)) }
        val gap = now - open.e
        if (gap in 0..GAP_MS && same(open, x)) {
            val ok = x.dbm != null && x.lvl != null
            val s = open.copy(e = now, bssid = open.bssid.ifEmpty { x.bssid }, band = x.band.ifEmpty { open.band },
                lo = if (ok) minOf(open.lo ?: x.dbm!!, x.dbm!!) else open.lo, sum = open.sum + (if (ok) x.dbm!! else 0),
                q = open.q + (if (ok) x.lvl!! else 0), n = open.n + (if (ok) 1 else 0))
            return Step(s, if (now - wroteAt >= FLUSH_MS || now < wroteAt) listOf(s) else emptyList())
        }
        val closed = if (gap in 0..GAP_MS) open.copy(e = now) else open
        val s = start(now, x)
        return Step(s, listOf(closed, s))
    }

    /** `[t, e, type, name, bssid, band, lowest dBm | null, average dBm | null, average bars (1 decimal) | null]` (protocol "Network history"). */
    fun json(s: Seg): JSONArray = JSONArray().put(s.t).put(s.e).put(s.type).put(s.name).put(s.bssid).put(s.band)
        .put(if (s.n > 0) s.lo else JSONObject.NULL)
        .put(if (s.n > 0) Math.round(s.sum.toDouble() / s.n) else JSONObject.NULL)
        .put(if (s.n > 0) Math.round(s.q * 10.0 / s.n) / 10.0 else JSONObject.NULL)

    /** The day's stretches oldest first, with the live open one replacing its stored (older) copy; at most [DAY_MAX] (the newest kept). */
    fun merge(rows: List<Seg>, open: Seg?, from: Long, to: Long): List<Seg> {
        val m = LinkedHashMap<Long, Seg>(); rows.forEach { m[it.t] = it }
        if (open != null && open.e >= from && open.t < to) m[open.t] = open
        return m.values.sortedBy { it.t }.takeLast(DAY_MAX)
    }

    /** Wi-Fi band of a frequency in MHz ("" = unknown). */
    fun band(mhz: Int): String = when { mhz <= 0 -> ""; mhz >= 5925 -> "6"; mhz >= 4900 -> "5"; else -> "2.4" }
}
