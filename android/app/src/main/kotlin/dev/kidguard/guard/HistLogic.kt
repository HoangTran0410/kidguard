package dev.kidguard

import java.util.Calendar
import java.util.TimeZone

/** Pure part of the log / event history ([HistDb]): day keys in the phone's time zone, retention, per-day counts. Unit-tested. */
object HistLogic {
    // no age / row cap any more (owner 2026-12-07): only the storage guard below deletes old rows
    const val DAY_ROWS = 500             // rows in one day answer (newest kept)
    const val DAY_BYTES = 80_000         // ev + lg are trimmed to this; + app sessions (`use`, <= ~12 KB): relay stores <= 100 KB per day
    const val TRIM_EVERY_MS = 3_600_000L
    private val DAY = Regex("^\\d{4}-\\d\\d-\\d\\d$")

    fun validDay(d: String?): Boolean = d != null && DAY.matches(d)

    /** `yyyy-MM-dd` of [t] in [tz]. */
    fun dayKey(t: Long, tz: TimeZone): String {
        val c = Calendar.getInstance(tz).apply { timeInMillis = t }
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /** [start, end) in ms of the local day [day] (23 / 25 h on a DST change); null when [day] is not a date. */
    fun dayRange(day: String, tz: TimeZone): Pair<Long, Long>? {
        if (!validDay(day)) return null
        val c = Calendar.getInstance(tz).apply {
            isLenient = false; clear()
            runCatching { set(day.substring(0, 4).toInt(), day.substring(5, 7).toInt() - 1, day.substring(8, 10).toInt()); timeInMillis }.getOrNull() ?: return null
        }
        val s = c.timeInMillis; c.add(Calendar.DAY_OF_MONTH, 1)
        return s to c.timeInMillis
    }

    /** Rows per local day for the times [ts] (nothing in the future); days without rows are absent. */
    fun counts(ts: LongArray, tz: TimeZone, now: Long): Map<String, Int> {
        val out = java.util.TreeMap<String, Int>(); val min = 0L
        var lastS = 0L; var lastE = -1L; var lastK = ""   // consecutive rows are mostly the same day: one Calendar per day, not per row
        for (t in ts) {
            if (t < min || t > now + 86_400_000L) continue
            if (t < lastS || t >= lastE) { lastK = dayKey(t, tz); dayRange(lastK, tz)?.let { lastS = it.first; lastE = it.second } }
            out[lastK] = (out[lastK] ?: 0) + 1
        }
        return out
    }

    // ---- storage guard (pure) ----
    const val DAY_MS = 86_400_000L
    const val GB = 1L shl 30
    const val MARGIN = 100L shl 20
    const val FLOOR_DAYS = 7
    const val GUARD_EVERY_MS = 3_600_000L
    const val WRITES_CHECK = 500
    const val TRIM_NOTE_MS = DAY_MS
    const val TRACK_ANSWER = 20_000
    const val DAY_TRK = 1500
    const val DAY_BAT = 400
    const val MAX_EXPORT = 45L shl 20     // relay file channel: 50 MB per file
    /** Every kind that exists (stats, clear, storage guard). `shot` = the photo FILES (wrong-PIN `shots/`, remote `snaps/`): file-backed, no table. */
    val KINDS = listOf("log", "ev", "trk", "bat", "chat", "file", "shot")
    /** What a backup file can hold: rows only. Photo files are NOT in it (a backup of every JPEG would be hundreds of MB). */
    val EXPORT_KINDS = listOf("log", "ev", "trk", "bat", "chat", "file")
    const val KINDS_ALL = "log,ev,trk,bat,chat,file,shot"

    /** Free space under which the oldest rows go: max(1 GB, 5 % of the partition). */
    fun spaceLimit(total: Long) = maxOf(GB, total / 20)
    fun low(free: Long, total: Long) = free < spaceLimit(total)
    fun spaceTarget(total: Long) = spaceLimit(total) + MARGIN

    /**
     * [days] = (UTC day start ms, estimated bytes), oldest first. The time before which rows go so that about [need] bytes are freed,
     * whole days only, never a day newer than [floorDays] days ago. 0 = nothing to delete.
     */
    fun trimCut(days: List<Pair<Long, Long>>, need: Long, now: Long, floorDays: Int = FLOOR_DAYS): Long {
        if (need <= 0) return 0
        val floor = now - floorDays * DAY_MS
        var freed = 0L; var cut = 0L
        for ((d, b) in days) { val end = d + DAY_MS; if (end > floor) break; freed += b; cut = end; if (freed >= need) break }
        return cut
    }

    /** "log,trk" -> [log, trk] in a fixed order; unknown names dropped; null / blank = all of [from] (KINDS, or EXPORT_KINDS for a backup). */
    fun kinds(s: String?, from: List<String> = KINDS): List<String> {
        if (s.isNullOrBlank()) return from
        val w = s.split(',', '+', ' ').map { it.trim() }.toSet()
        return from.filter { it in w }
    }

    /**
     * Rows of the same UTC day merged: [a] and [b] are (day start ms, bytes) oldest first, the result too (what the guard feeds [trimCut]
     * when several tables / the photo folders each report their own days).
     */
    fun mergeDays(vararg lists: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val m = java.util.TreeMap<Long, Long>()
        for (l in lists) for ((d, b) in l) m[d] = (m[d] ?: 0L) + b
        return m.map { it.key to it.value }
    }

    /** Files (modified time, bytes) bucketed per UTC day start: (day start, bytes) oldest first. */
    fun fileDays(files: List<Pair<Long, Long>>): List<Pair<Long, Long>> =
        mergeDays(files.map { (t, b) -> (Math.floorDiv(t, DAY_MS) * DAY_MS) to b })

    // ---- row size estimates (bytes in the file, indexes included): measured with sqlite3 dbstat on 20k rows, 2026-12-07; fixed part per row ----
    const val ROW_LOG = 32; const val ROW_TRK = 32; const val ROW_BAT = 24
    const val ROW_CHAT = 76      // + length(text) + length(att json): 20k rows of 33-char text = 108 B/row (table + 2 indexes)
    const val ROW_FILE = 92      // + length(name + mime + loc): 20k rows = 164 B/row with a 73-char name + mime + content URI

    /** Evenly thinned to at most [max] points, the last one always kept. */
    fun <T> thin(a: List<T>, max: Int): List<T> {
        if (a.size <= max || max < 2) return a
        val out = ArrayList<T>(max); val step = (a.size - 1).toDouble() / (max - 1)
        for (i in 0 until max) out += a[Math.round(i * step).toInt().coerceAtMost(a.size - 1)]
        return out
    }

    /** `yyyy-MM-ddTHH:mm:ssZ` (UTC). */
    fun isoUtc(t: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(java.util.Date(t))

    /** Points per local day and km (hops faster than 5 km/min are GPS jumps and skipped; a hop across midnight counts for neither day). */
    class DayKm(private val tz: TimeZone) {
        val n = java.util.TreeMap<String, Int>(); val km = java.util.TreeMap<String, Double>()
        private var s = 0L; private var e = -1L; private var key = ""
        private var lt = 0L; private var la = 0.0; private var lo = 0.0; private var lk = ""; private var has = false
        fun add(t: Long, lat: Double, lon: Double) {
            if (t < s || t >= e) { key = dayKey(t, tz); dayRange(key, tz)?.let { s = it.first; e = it.second } }
            n[key] = (n[key] ?: 0) + 1
            if (has && lk == key && t > lt) {
                val m = Track.meters(la, lo, lat, lon)
                if (m / ((t - lt) / 60_000.0) <= 5000.0) km[key] = (km[key] ?: 0.0) + m / 1000.0
            }
            has = true; lt = t; la = lat; lo = lon; lk = key
        }
    }
}

/** Backup file ("one versioned JSON", docs/protocol.md "History storage"): header checks and row validation, pure (unit-tested). */
object HistImport {
    const val V = 1
    const val APP = "kidguard-hist"
    const val NAME = "kidguard-history"
    private val NAME_RE = Regex("^kidguard-history(?:\\.([a-z+]+))?\\.json$")

    /** Relay file name -> the kinds to merge (null = not a history file; empty string = all). */
    fun relayName(name: String): String? = NAME_RE.matchEntire(name)?.groupValues?.get(1)
    fun relayFile(kinds: List<String>) = if (kinds.size == HistLogic.EXPORT_KINDS.size) "$NAME.json" else "$NAME.${kinds.joinToString("+")}.json"

    /** Null = ok, else the error word. */
    fun headerError(app: String?, v: Int): String? = when {
        app != APP -> "bad file"
        v != V -> "bad version"
        else -> null
    }
    private fun okT(t: Long, now: Long) = t in 1..(now + HistLogic.DAY_MS)
    private fun cut(s: String?, n: Int) = (s ?: "").take(n)

    class Log(val t: Long, val k: String, val m: String)
    class Ev(val t: Long, val id: String, val kind: String, val text: String, val zone: String)
    class Trk(val t: Long, val lat: Double, val lon: Double, val acc: Int)
    class Bat(val t: Long, val pct: Int, val chg: Int)

    /** A chat entry `{id, t, from, who, text, att?}` (the thread row, the same shape as the state's `chat`) re-validated; null = not usable. */
    fun chat(o: org.json.JSONObject, now: Long): org.json.JSONObject? {
        val id = cut(o.optString("id"), 40); val t = o.optLong("t")
        return if (okT(t, now)) ChatLogic.entry(o.optString("from"), o.optString("who"), o.optString("text"), t, id, o.optJSONObject("att")) else null
    }
    /** A files-index row. [restore] (a backup): the file itself is not here, so it is "gone" and has no location; else (migration) as stored. */
    fun file(o: org.json.JSONObject, now: Long, restore: Boolean): FilesLogic.Entry? {
        val e = FilesLogic.Entry.fromJson(o) ?: return null
        if (!okT(e.at, now) || e.size < 0) return null
        val c = e.copy(name = cut(e.name, FilesLogic.MAX_NAME), mime = cut(e.mime, 80), st = cut(e.st, 12), dur = e.dur.coerceIn(0, 86_400))
        return if (restore) c.copy(st = FilesLogic.GONE, loc = "") else c.copy(loc = cut(c.loc, 400))
    }

    fun log(o: org.json.JSONObject, now: Long): Log? = if (okT(o.optLong("t"), now) && o.has("m")) Log(o.optLong("t"), cut(o.optString("k"), 40), cut(o.optString("m"), 2000)) else null
    fun ev(o: org.json.JSONObject, now: Long): Ev? =
        if (okT(o.optLong("t"), now) && o.optString("kind").isNotEmpty()) Ev(o.optLong("t"), cut(o.optString("id"), 40), cut(o.optString("kind"), 40), cut(o.optString("text"), 2000), cut(o.optString("zone"), 80)) else null
    fun trk(a: org.json.JSONArray, now: Long): Trk? {
        if (a.length() < 3) return null
        val t = a.optLong(0); val la = a.optDouble(1, 999.0); val lo = a.optDouble(2, 999.0)
        return if (okT(t, now) && la in -90.0..90.0 && lo in -180.0..180.0) Trk(t, la, lo, a.optInt(3, 0).coerceIn(0, 100_000)) else null
    }
    fun bat(a: org.json.JSONArray, now: Long): Bat? {
        if (a.length() < 2) return null
        val t = a.optLong(0); val p = a.optInt(1, -1)
        return if (okT(t, now) && p in 0..100) Bat(t, p, if (a.optInt(2) != 0) 1 else 0) else null
    }
}

/** The one-time move of the prefs thread (pure, unit-tested): entries oldest first, bad ones skipped, no cap. */
object HistMigrate {
    fun chat(a: org.json.JSONArray, now: Long): List<org.json.JSONObject> =
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { HistImport.chat(it, now) }
}
