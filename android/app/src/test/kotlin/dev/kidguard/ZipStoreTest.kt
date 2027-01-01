package dev.kidguard

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class ZipStoreTest {
    private fun item(name: String, b: ByteArray, read: ByteArray = b) = ZipStore.measure(b.inputStream()).let { (n, c) -> ZipStore.Item(name, n, c, 1_767_200_000_000L) { read.inputStream() } }

    @Test fun zipOpensAndHasTheSizeToldBefore() {
        val big = ByteArray(200_001) { (it * 31).toByte() }
        val l = listOf(item("photos/a.jpg", big), item("chat/\u1ea2nh c\u1ee7a m\u1eb9.png", "x".toByteArray()), item("files/empty.txt", ByteArray(0)))
        val out = ByteArrayOutputStream(); ZipStore.write(l, out)
        assertEquals(ZipStore.size(l), out.size().toLong())
        val names = ArrayList<String>()
        ZipInputStream(out.toByteArray().inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; names += e.name; if (names.size == 1) assertArrayEquals(big, z.readBytes()) } }
        assertEquals(l.map { it.name }, names)
        val f = File.createTempFile("kgzip", ".zip"); try { f.writeBytes(out.toByteArray()); ZipFile(f).use { z -> assertEquals(3, z.size()); assertEquals("x", String(z.getInputStream(z.getEntry(l[1].name)).readBytes())) } } finally { f.delete() }
    }

    @Test fun aFileThatChangedMeanwhileFailsTheDownload() {
        for (now in listOf("abX", "ab")) assertThrows(IOException::class.java) { ZipStore.write(listOf(item("a", "abc".toByteArray(), now.toByteArray())), ByteArrayOutputStream()) }
    }

    @Test fun partsKeepEveryItemOnce() {
        assertEquals(listOf(0..1, 2..2, 3..4), ZipStore.parts(listOf(40, 60, 500, 1, 2), 100))
        assertEquals(listOf(0..1, 2..2), ZipStore.parts(listOf(1, 1, 1), 100, 2))
        assertEquals(emptyList<IntRange>(), ZipStore.parts(emptyList(), 100))
    }
}
