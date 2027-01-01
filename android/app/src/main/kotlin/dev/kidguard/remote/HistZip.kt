package dev.kidguard

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

/**
 * A .zip without compression (photos, videos and voice notes are compressed already), so its exact size is known before the first byte:
 * the LAN answer then carries a Content-Length and a download cut half way is seen as an error, never saved as a broken zip. Pure, unit-tested.
 */
object ZipStore {
    class Item(val name: String, val size: Long, val crc: Long, val at: Long, val open: () -> InputStream?)
    private fun nameOf(i: Item) = i.name.toByteArray(Charsets.UTF_8)

    fun size(l: List<Item>): Long = l.sumOf { 30L + 46L + 2L * nameOf(it).size + it.size } + 22L

    /** (bytes, CRC) of a stream, read to its end and closed. */
    fun measure(ins: InputStream): Pair<Long, Long> = ins.use {
        val c = CRC32(); val b = ByteArray(64 * 1024); var n = 0L
        while (true) { val r = it.read(b); if (r < 0) break; c.update(b, 0, r); n += r }
        n to c.value
    }

    private class Le(val o: OutputStream) {
        var n = 0L
        fun raw(b: ByteArray, len: Int = b.size) { o.write(b, 0, len); n += len }
        fun s(v: Int) = raw(byteArrayOf(v.toByte(), (v shr 8).toByte()))
        fun i(v: Long) = raw(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
    }
    private fun dos(at: Long): Pair<Int, Int> {
        val c = Calendar.getInstance().apply { timeInMillis = at }; val y = c.get(Calendar.YEAR)
        if (y !in 1980..2107) return 0 to 33
        return ((c.get(Calendar.HOUR_OF_DAY) shl 11) or (c.get(Calendar.MINUTE) shl 5) or (c.get(Calendar.SECOND) / 2)) to
            (((y - 1980) shl 9) or ((c.get(Calendar.MONTH) + 1) shl 5) or c.get(Calendar.DAY_OF_MONTH))
    }
    /** version needed, flags (UTF-8 names), method 0, time, date, crc, both sizes, name length, extra length. */
    private fun Le.common(i: Item, name: ByteArray) {
        val (t, d) = dos(i.at)
        s(20); s(0x0800); s(0); s(t); s(d); i(i.crc); i(i.size); i(i.size); s(name.size); s(0)
    }

    /** Throws when an item is gone or changed since it was measured: the download must fail then, not hold a bad file. */
    fun write(l: List<Item>, out: OutputStream) {
        require(l.size < 65_535 && size(l) < 0xFFFF_FFFFL)
        val o = Le(out); val at = LongArray(l.size); val b = ByteArray(64 * 1024)
        l.forEachIndexed { k, i ->
            at[k] = o.n
            o.i(0x04034b50); o.common(i, nameOf(i)); o.raw(nameOf(i))
            (i.open() ?: throw IOException("gone ${i.name}")).use { ins ->
                val c = CRC32(); var left = i.size
                while (left > 0) { val r = ins.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (r < 0) throw IOException("short ${i.name}"); c.update(b, 0, r); o.raw(b, r); left -= r }
                if (c.value != i.crc) throw IOException("changed ${i.name}")
            }
        }
        val dir = o.n
        l.forEachIndexed { k, i -> o.i(0x02014b50); o.s(20); o.common(i, nameOf(i)); o.s(0); o.s(0); o.s(0); o.i(0); o.i(at[k]); o.raw(nameOf(i)) }
        val len = o.n - dir
        o.i(0x06054b50); o.s(0); o.s(0); o.s(l.size); o.s(l.size); o.i(len); o.i(dir); o.s(0)
        out.flush()
    }

    /** Sizes in order -> index ranges of at most [max] bytes and [count] items each; an item over [max] gets a part of its own. */
    fun parts(sizes: List<Long>, max: Long, count: Int = 5000): List<IntRange> {
        val r = ArrayList<IntRange>(); var from = 0; var sum = 0L
        sizes.forEachIndexed { k, s ->
            if (k > from && (sum + s > max || k - from >= count)) { r += from until k; from = k; sum = 0 }
            sum += s
        }
        if (from < sizes.size) r += from until sizes.size
        return r
    }
}

/** The photos and files themselves as .zip parts (docs/protocol.md "Photos and files as .zip"): LAN `/api/files/zip`, relay `histExport {fmt: "zip"}`. */
object HistZip {
    val KINDS = listOf("file", "shot")
    private const val LAN_PART = 180L shl 20      // the parent app's download bridge takes 260 MB a file
    private const val RELAY_PART = 45L shl 20     // relay: 50 MB a file
    private const val RELAY_ONE = 49L shl 20      // one file over this can't go over the relay at all
    private const val RELAY_PARTS = 5             // relay: 300 MB a day for everything
    private class Src(val name: String, val size: Long, val at: Long, val open: () -> InputStream?)
    private class Plan(val key: String, val l: List<Src>, val parts: List<IntRange>, val big: List<String>) { val made = System.currentTimeMillis() }
    private var last: Plan? = null

    /** Same question again (the next part) = the same plan for 1 h, so a photo taken or deleted meanwhile can't move files between parts. */
    @Synchronized private fun plan(c: Context, kinds: List<String>, from: Long, to: Long, relay: Boolean): Plan {
        val key = "$kinds $from $to $relay"
        last?.takeIf { it.key == key && System.currentTimeMillis() - it.made < 3600_000L }?.let { return it }
        val taken = HashSet<String>(); val f = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
        fun named(dir: String, at: Long, n: String) = dir + FilesLogic.unique(f.format(Date(at)) + "_" + (FilesLogic.cleanName(n) ?: "file")) { (dir + it).lowercase() in taken }.also { taken += (dir + it).lowercase() }
        val l = ArrayList<Src>()
        if ("shot" in kinds) for (p in HistRows.shotPhotos(c).sortedBy { it.lastModified() }) {
            val at = p.lastModified(); if (at in from until to) l += Src(named("photos/", at, if (p.parentFile?.name == "shots") "wrong-pin.jpg" else "camera.jpg"), p.length(), at) { p.inputStream() }
        }
        if ("file" in kinds) for (e in Files.all(c).filter { it.at in from until to && it.st != FilesLogic.GONE }.sortedBy { it.at })
            l += Src(named(if (e.chat) "chat/" else "files/", e.at, e.name), e.size, e.at) { Files.openIn(c, e) }
        val (ok, big) = if (relay) l.partition { it.size <= RELAY_ONE } else l to emptyList()
        return Plan(key, ok, ZipStore.parts(ok.map { it.size }, if (relay) RELAY_PART else LAN_PART), big.map { it.name }).also { last = it }
    }

    /** Part [n] (0-based), measured. What can't be opened any more, or is too big for the relay, is listed in `missing.txt` of its part. */
    private fun items(p: Plan, n: Int): List<ZipStore.Item> {
        val miss = ArrayList<String>(); if (n == 0) p.big.forEach { miss += "$it (too big for the relay, use the home Wi-Fi)" }
        val out = ArrayList<ZipStore.Item>()
        for (s in p.l.subList(p.parts[n].first, p.parts[n].last + 1)) {
            val m = runCatching { s.open()?.let { ZipStore.measure(it) } }.getOrNull()
            if (m == null) miss += "${s.name} (no longer on the phone)" else out += ZipStore.Item(s.name, m.first, m.second, s.at) { runCatching { s.open() }.getOrNull() }
        }
        if (miss.isNotEmpty()) {
            val b = miss.joinToString("\r\n", postfix = "\r\n").toByteArray(); val m = ZipStore.measure(b.inputStream())
            out += ZipStore.Item("missing-${n + 1}.txt", m.first, m.second, System.currentTimeMillis()) { b.inputStream() }
        }
        return out
    }

    private fun err(e: String, code: Int) = Res.json(JSONObject().put("error", e).toString(), code)

    /** `?kinds=file,shot&from=&to=` -> `{n, bytes, parts}`; with `&part=1..` the zip itself. */
    fun lan(c: Context, q: Map<String, String>): Res {
        val kinds = HistLogic.kinds(q["kinds"], KINDS); if (kinds.isEmpty()) return err("bad kinds", 400)
        val p = plan(c, kinds, q["from"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0L, q["to"]?.toLongOrNull()?.takeIf { it > 0 } ?: Long.MAX_VALUE, false)
        if (q["part"] == null) return Res.json(JSONObject().put("n", p.l.size).put("bytes", p.l.sumOf { it.size }).put("parts", p.parts.size).toString())
        val n = (q["part"]?.toIntOrNull() ?: 0) - 1
        if (n !in p.parts.indices) return err("bad part", 404)
        val l = items(p, n)
        return Res(200, FilesLogic.OCTET, ByteArray(0), mapOf("Content-Length" to ZipStore.size(l).toString(),
            "Content-Disposition" to FilesLogic.disposition("kidguard-files-${n + 1}of${p.parts.size}.zip")),
            stream = { out -> ZipStore.write(l, out) })   // an IOException closes the socket: the page sees a short download
    }

    /** Relay: one part per command, pushed as `kidguard-files-<part>of<parts>.zip`; a refusal is pushed as `kidguard-files.err` (commands answer "queued"). */
    fun relay(g: Context, c: JSONObject): String {
        val fid = c.optString("fid"); if (!FilesLogic.isId(fid)) return "bad fid"
        val a: JSONArray? = c.optJSONArray("kinds")
        val kinds = if (a == null) KINDS else KINDS.filter { k -> (0 until a.length()).any { a.optString(it) == k } }
        if (kinds.isEmpty()) return "bad kinds"
        val n = c.optInt("part", 1) - 1
        Thread({
            val f = File(g.cacheDir, "hist-$fid.tmp"); var name = "kidguard-files.zip"
            fun refuse(e: String) = Files.pushBytes(g, fid, "kidguard-files.err", JSONObject().put("error", e).toString().toByteArray())
            try {
                val p = plan(g, kinds, c.optLong("from", 0).coerceAtLeast(0), c.optLong("to", 0).let { if (it <= 0) Long.MAX_VALUE else it }, true)
                val why = when { p.parts.isEmpty() -> if (p.big.isEmpty()) "empty" else "zip big"; p.parts.size > RELAY_PARTS -> "zip big"; n !in p.parts.indices -> "bad part"; else -> "" }
                if (why.isNotEmpty()) refuse(why) else {
                    name = "kidguard-files-${n + 1}of${p.parts.size}.zip"
                    f.outputStream().buffered().use { ZipStore.write(items(p, n), it) }
                    Files.pushFile(g, fid, name, f)
                }
            } catch (x: Exception) {
                Log.w("KidGuard", "hist zip push", x)
                Files.pushFailed(g, name, (x as? Files.PushRefused)?.code ?: 0)
                if (x !is Files.PushRefused) runCatching { refuse("failed") }
            } finally { f.delete() }
        }, "hist-zip").start()
        return "ok"
    }
}
