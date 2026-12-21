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
    fun merge(rows: List<Seg>, open: Seg?, from: Long, to: Long, max: Int = DAY_MAX): List<Seg> {
        val m = LinkedHashMap<Long, Seg>(); rows.forEach { m[it.t] = it }
        if (open != null && open.e >= from && open.t < to) m[open.t] = open
        return m.values.sortedBy { it.t }.takeLast(max)
    }

    /** Splits [a, b) at local midnights: (day key, ms) pieces. */
    private fun pieces(a: Long, b: Long, tz: java.util.TimeZone): List<Pair<String, Long>> {
        val out = ArrayList<Pair<String, Long>>(); var s = a; var guard = 0
        while (s < b && guard++ < 400) {
            val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = s; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0); add(java.util.Calendar.DAY_OF_MONTH, 1) }
            val e = minOf(b, c.timeInMillis); out += HistLogic.dayKey(s, tz) to (e - s); s = e
        }
        return out
    }

    /**
     * Calendar numbers (kid 0.9.107, logday `ndays`): `{"yyyy-MM-dd": [Wi-Fi ms, mobile ms, no-network ms, Wi-Fi networks, mobile networks]}`
     * for every day with a stretch. [rows] oldest first, the live open one already merged ([merge]); an open stretch counts up to [now].
     */
    fun days(rows: List<Seg>, tz: java.util.TimeZone, now: Long): JSONObject {
        val ms = HashMap<String, LongArray>(); val nets = HashMap<String, Pair<HashSet<String>, HashSet<String>>>()
        val last = rows.lastOrNull()
        for (r in rows) {
            val end = if (r === last && now - r.e in 0..GAP_MS) maxOf(r.e, now) else r.e
            for ((d, m) in pieces(r.t, end, tz)) {
                val a = ms.getOrPut(d) { LongArray(3) }
                when (r.type) { "wifi" -> a[0] += m; "cell" -> a[1] += m; "none" -> a[2] += m }
                val n = nets.getOrPut(d) { HashSet<String>() to HashSet() }
                if (r.type == "wifi") n.first += r.name else if (r.type == "cell") n.second += r.name
            }
            if (r.t == end) { val d = HistLogic.dayKey(r.t, tz); ms.getOrPut(d) { LongArray(3) }; nets.getOrPut(d) { HashSet<String>() to HashSet() }.let { if (r.type == "wifi") it.first += r.name else if (r.type == "cell") it.second += r.name } }
        }
        val o = JSONObject()
        for (d in ms.keys.sorted()) { val a = ms[d]!!; val n = nets[d]!!; o.put(d, JSONArray().put(a[0]).put(a[1]).put(a[2]).put(n.first.size).put(n.second.size)) }
        return o
    }

    /**
     * One entry per network over all stored stretches (kid 0.9.107, logday `nets`), most time first, at most [NETS_MAX]:
     * `{"k": type, "m": name, "ms", "n": stretches, "d": days seen, "f": first start, "l": last end, "lo", "avg", "bars" (null = no signal),
     * "b": [BSSIDs, <= 8], "g": [bands], "h": {"yyyy-MM-dd": ms} for the last [H_DAYS] days, only for the first [H_NETS]}`. "No network" stretches are left out.
     */
    fun nets(rows: List<Seg>, tz: java.util.TimeZone, now: Long): JSONArray {
        class A(val k: String, val m: String) { var ms = 0L; var n = 0; val d = HashSet<String>(); var f = Long.MAX_VALUE; var l = 0L; var lo: Int? = null; var sum = 0L; var q = 0L; var c = 0L
            val b = LinkedHashSet<String>(); val g = LinkedHashSet<String>(); val h = HashMap<String, Long>() }
        val from = now - H_DAYS * 86_400_000L; val by = LinkedHashMap<String, A>(); val last = rows.lastOrNull()
        for (r in rows) {
            if (r.type == "none") continue
            val a = by.getOrPut(r.type + "|" + r.name) { A(r.type, r.name) }
            val end = if (r === last && now - r.e in 0..GAP_MS) maxOf(r.e, now) else r.e
            a.n++; a.f = minOf(a.f, r.t); a.l = maxOf(a.l, end)
            if (r.n > 0) { a.lo = minOf(a.lo ?: r.lo ?: 0, r.lo ?: 0); a.sum += r.sum; a.q += r.q; a.c += r.n }
            if (r.bssid.isNotEmpty() && a.b.size < 8) a.b += r.bssid
            if (r.band.isNotEmpty()) a.g += r.band
            a.d += HistLogic.dayKey(r.t, tz)
            for ((d, m) in pieces(r.t, end, tz)) { a.ms += m; a.d += d; if (end > from) a.h[d] = (a.h[d] ?: 0L) + m }
        }
        val out = JSONArray()
        for ((i, a) in by.values.sortedByDescending { it.ms }.take(NETS_MAX).withIndex()) {
            val hk = if (i < H_NETS) a.h.keys.filter { it >= HistLogic.dayKey(from, tz) }.sorted() else emptyList()   // logday stays well under the worker's 160 KB
            out.put(JSONObject().put("k", a.k).put("m", a.m).put("ms", a.ms).put("n", a.n).put("d", a.d.size).put("f", a.f).put("l", a.l)
                .put("lo", if (a.c > 0) a.lo else JSONObject.NULL).put("avg", if (a.c > 0) Math.round(a.sum.toDouble() / a.c) else JSONObject.NULL)
                .put("bars", if (a.c > 0) Math.round(a.q * 10.0 / a.c) / 10.0 else JSONObject.NULL)
                .put("b", JSONArray(a.b.toList())).put("g", JSONArray(a.g.toList())).put("h", JSONObject().apply { hk.forEach { put(it, a.h[it]) } }))
        }
        return out
    }
    const val NETS_MAX = 40
    const val H_DAYS = 30
    const val H_NETS = 20

    /** Wi-Fi band of a frequency in MHz ("" = unknown). */
    fun band(mhz: Int): String = when { mhz <= 0 -> ""; mhz >= 5925 -> "6"; mhz >= 4900 -> "5"; else -> "2.4" }
}
